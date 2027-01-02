package com.helstop.core.data.nearby

import android.database.SQLException
import com.helstop.core.common.diagnostics.DiagnosticEvent
import com.helstop.core.common.diagnostics.Diagnostics
import com.helstop.core.data.DeviceClock
import com.helstop.core.data.diagnosticKind
import com.helstop.core.database.cache.CachedViewportTransitTile
import com.helstop.core.database.cache.ViewportTransitApiCache
import com.helstop.core.database.cache.ViewportTransitTileKey
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.ViewportTransitData
import com.helstop.core.model.ViewportTransitItem
import com.helstop.core.network.NetworkFailure
import com.helstop.core.network.nearby.NearbyTransitRemoteSource
import com.helstop.core.network.nearby.NetworkViewportTransitEntry
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.CancellationException

internal const val VIEWPORT_MAX_CACHED_TILES: Int = 64

/** Loads and caches viewport **Transit Locations** across spatial tiles with ADR-0003 fallback rules. */
internal class ViewportTransitLoader(
    private val remoteSource: NearbyTransitRemoteSource,
    private val viewportApiCache: ViewportTransitApiCache,
    private val bundledAssetSource: BundledNearbyTransitAssetSource,
    private val clock: DeviceClock,
    private val diagnostics: Diagnostics,
) {
    suspend fun loadInBounds(
        bounds: GeoBounds,
        forceRefresh: Boolean,
    ): Result<ViewportTransitData> {
        val clampedBounds = bounds.clampToViewportQueryLimit()
        val requiredTiles = tilesForBounds(clampedBounds)
        val now = clock.nowMillis()
        val cachedTiles = readViewportCache(
            keys = requiredTiles.toSet(),
            minFetchedAtEpochMillis = now - NEARBY_STALE_TTL_MILLIS,
            accessedAtEpochMillis = now,
        )
        val freshTiles = if (forceRefresh) {
            emptyMap()
        } else {
            cachedTiles.filterValues { it.isFreshAt(now) }
        }
        val missingOrStale = requiredTiles.filterNot { it in freshTiles }
        if (missingOrStale.isEmpty()) {
            return Result.success(
                ViewportTransitData(
                    items = assembleViewportItems(freshTiles.values, clampedBounds),
                    isOfflineFallback = false,
                ),
            )
        }

        return fetchFromRemoteOrFallback(
            clampedBounds = clampedBounds,
            requiredTiles = requiredTiles,
            tilesToFetch = missingOrStale,
            freshTiles = freshTiles,
            cachedTiles = cachedTiles,
        )
    }

    private suspend fun fetchFromRemoteOrFallback(
        clampedBounds: GeoBounds,
        requiredTiles: List<ViewportTransitTileKey>,
        tilesToFetch: List<ViewportTransitTileKey>,
        freshTiles: Map<ViewportTransitTileKey, CachedViewportTransitTile>,
        cachedTiles: Map<ViewportTransitTileKey, CachedViewportTransitTile>,
    ): Result<ViewportTransitData> = try {
        val fetchBounds = coveringBoundsForTiles(tilesToFetch)
        val response = remoteSource.getViewportTransit(fetchBounds)
        val writeTime = clock.nowMillis()
        val fetchedTiles = partitionEntriesIntoTiles(
            entries = response.entries,
            requestedTiles = tilesToFetch,
            fetchedAtEpochMillis = writeTime,
        )
        if (response.cacheable) {
            writeViewportCache(
                tiles = fetchedTiles,
                minFetchedAtEpochMillis = writeTime - NEARBY_STALE_TTL_MILLIS,
            )
        }
        val combined = buildList {
            addAll(freshTiles.values)
            addAll(fetchedTiles)
        }
        Result.success(
            ViewportTransitData(
                items = assembleViewportItems(combined, clampedBounds),
                isOfflineFallback = false,
            ),
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: NetworkFailure.Configuration) {
        val bundled = bundledAssetSource.getViewportTransit(clampedBounds)
        logProblem("fallback_bundled", error.diagnosticKind())
        Result.success(bundled)
    } catch (error: NetworkFailure) {
        resolveNetworkFailure(
            error = error,
            clampedBounds = clampedBounds,
            requiredTiles = requiredTiles,
            cachedTiles = cachedTiles,
        )
    } catch (error: IllegalArgumentException) {
        logProblem("failed", cause = "invalid_response")
        Result.failure(NearbyTransitFailure.InvalidResponse(error))
    }

    private suspend fun resolveNetworkFailure(
        error: NetworkFailure,
        clampedBounds: GeoBounds,
        requiredTiles: List<ViewportTransitTileKey>,
        cachedTiles: Map<ViewportTransitTileKey, CachedViewportTransitTile>,
    ): Result<ViewportTransitData> {
        val isTransientFailure = error is NetworkFailure.Transport ||
            (error is NetworkFailure.Http && error.statusCode >= 500)
        val allowsStaleCache = error is NetworkFailure.Http &&
            (error.statusCode == 401 || error.statusCode == 403 || error.statusCode == 429)
        val cause = error.diagnosticKind()
        val cachedItems = assembleViewportItems(cachedTiles.values, clampedBounds)
        val hasUsableCache = cachedTiles.size == requiredTiles.size || cachedItems.isNotEmpty()

        return when {
            isTransientFailure && hasUsableCache -> {
                logProblem("fallback_stale_cache", cause)
                Result.success(ViewportTransitData(items = cachedItems, isOfflineFallback = true))
            }
            isTransientFailure -> {
                val bundled = bundledAssetSource.getViewportTransit(clampedBounds)
                if (bundled.items.isNotEmpty()) {
                    logProblem("fallback_bundled", cause)
                    Result.success(bundled)
                } else {
                    logProblem("failed", cause)
                    Result.failure(error.toNearbyTransitFailure())
                }
            }
            allowsStaleCache && hasUsableCache -> {
                logProblem("fallback_stale_cache", cause)
                Result.success(ViewportTransitData(items = cachedItems, isOfflineFallback = true))
            }
            else -> {
                logProblem("failed", cause)
                Result.failure(error.toNearbyTransitFailure())
            }
        }
    }

    private fun logProblem(outcome: String, cause: String) =
        diagnostics.log(DiagnosticEvent.TransitDataProblem("viewport_transit", outcome, cause))

    private suspend fun readViewportCache(
        keys: Set<ViewportTransitTileKey>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<ViewportTransitTileKey, CachedViewportTransitTile> = try {
        viewportApiCache.getTiles(
            keys = keys,
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            accessedAtEpochMillis = accessedAtEpochMillis,
        )
    } catch (error: SQLException) {
        logger.log(Level.WARNING, "Reading viewport transit cache tiles failed", error)
        emptyMap()
    }

    private suspend fun writeViewportCache(
        tiles: List<CachedViewportTransitTile>,
        minFetchedAtEpochMillis: Long,
    ) {
        try {
            viewportApiCache.putTiles(
                tiles = tiles,
                minFetchedAtEpochMillis = minFetchedAtEpochMillis,
                maxTiles = VIEWPORT_MAX_CACHED_TILES,
            )
        } catch (error: SQLException) {
            logger.log(Level.WARNING, "Writing viewport transit cache tiles failed", error)
        }
    }

    private companion object {
        val logger: Logger = Logger.getLogger("ViewportTransitLoader")
    }
}

private fun CachedViewportTransitTile.isFreshAt(nowEpochMillis: Long): Boolean {
    val ageMillis = nowEpochMillis - fetchedAtEpochMillis
    return ageMillis in 0 until NEARBY_FRESH_TTL_MILLIS
}

private fun partitionEntriesIntoTiles(
    entries: List<NetworkViewportTransitEntry>,
    requestedTiles: List<ViewportTransitTileKey>,
    fetchedAtEpochMillis: Long,
): List<CachedViewportTransitTile> {
    val requestedSet = requestedTiles.toSet()
    val byTile = linkedMapOf<ViewportTransitTileKey, MutableList<NetworkViewportTransitEntry>>()
    requestedTiles.forEach { key -> byTile[key] = mutableListOf() }
    entries.forEach { entry ->
        val anchor = entry.parentStation?.position ?: entry.location.position
        val tileKey = tileForPoint(anchor)
        if (tileKey in requestedSet) {
            byTile.getValue(tileKey).add(entry)
        }
    }
    return requestedTiles.map { key ->
        CachedViewportTransitTile(
            key = key,
            fetchedAtEpochMillis = fetchedAtEpochMillis,
            items = byTile.getValue(key).toViewportTransitItems(),
        )
    }
}

private fun assembleViewportItems(
    tiles: Collection<CachedViewportTransitTile>,
    bounds: GeoBounds,
): List<ViewportTransitItem> = tiles
    .flatMap(CachedViewportTransitTile::items)
    .mergeViewportTransitItems()
    .filter { bounds.contains(it.location.position) }
