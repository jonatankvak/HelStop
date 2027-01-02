package com.helstop.core.data.routes

import android.database.SQLException
import com.helstop.core.common.coroutines.DefaultDispatcher
import com.helstop.core.common.diagnostics.DiagnosticEvent
import com.helstop.core.common.diagnostics.Diagnostics
import com.helstop.core.data.DeviceClock
import com.helstop.core.data.diagnosticKind
import com.helstop.core.database.cache.CachedRoutePattern
import com.helstop.core.database.cache.CachedRoutePatternsForRoute
import com.helstop.core.database.cache.RoutePatternApiCache
import com.helstop.core.model.RoutePattern
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.network.NetworkFailure
import com.helstop.core.network.routes.NetworkPatternStop
import com.helstop.core.network.routes.NetworkRoutePattern
import com.helstop.core.network.routes.RoutePatternRemoteSource
import java.util.logging.Level
import java.util.logging.Logger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

internal const val ROUTE_PATTERN_FRESH_TTL_MILLIS: Long = 24L * 60L * 60L * 1_000L
internal const val ROUTE_PATTERN_STALE_TTL_MILLIS: Long = 30L * 24L * 60L * 60L * 1_000L
internal const val ROUTE_PATTERN_MAX_CACHED: Int = 300

@Singleton
class DefaultRoutePatternRepository @Inject internal constructor(
    private val remoteSource: RoutePatternRemoteSource,
    private val apiCache: RoutePatternApiCache,
    private val clock: DeviceClock,
    private val diagnostics: Diagnostics,
    @param:DefaultDispatcher private val dispatcher: CoroutineDispatcher,
) : RoutePatternRepository {
    override suspend fun getRoutePatterns(
        routeIds: Set<String>,
        forceRefresh: Boolean,
    ): Result<Map<String, List<RoutePattern>>> {
        val cleanIds = routeIds.map(String::trim).filterTo(linkedSetOf(), String::isNotBlank)
        if (cleanIds.isEmpty()) return Result.success(emptyMap())
        return withContext(dispatcher) { loadForRoutes(cleanIds, forceRefresh) }
    }

    override suspend fun getRoutePattern(
        patternCode: String,
        forceRefresh: Boolean,
    ): Result<RoutePattern?> {
        val trimmed = patternCode.trim()
        if (trimmed.isBlank()) return Result.success(null)
        return withContext(dispatcher) { loadSinglePattern(trimmed, forceRefresh) }
    }

    private suspend fun loadForRoutes(
        routeIds: Set<String>,
        forceRefresh: Boolean,
    ): Result<Map<String, List<RoutePattern>>> {
        val now = clock.nowMillis()
        val cachedCompleteRoutes = readCompleteRoutesCache(
            routeIds = routeIds,
            minFetchedAtEpochMillis = now - ROUTE_PATTERN_STALE_TTL_MILLIS,
            accessedAtEpochMillis = now,
        )
        val freshByRoute = if (forceRefresh) {
            emptyMap()
        } else {
            cachedCompleteRoutes.filterValues { it.isFreshAt(now) }
        }
        val missingRouteIds = routeIds - freshByRoute.keys
        if (missingRouteIds.isEmpty()) {
            return Result.success(
                freshByRoute
                    .mapValues { (_, route) -> route.patterns.map(CachedRoutePattern::pattern) }
                    .filterValues(List<RoutePattern>::isNotEmpty),
            )
        }

        return try {
            val fetched = remoteSource.getRoutePatterns(missingRouteIds).map(NetworkRoutePattern::toDomain)
            val writeTime = clock.nowMillis()
            replaceRoutesCache(
                routeIds = missingRouteIds,
                patterns = fetched.map { CachedRoutePattern(it, fetchedAtEpochMillis = writeTime) },
                fetchedAtEpochMillis = writeTime,
                minFetchedAtEpochMillis = writeTime - ROUTE_PATTERN_STALE_TTL_MILLIS,
            )
            val merged = buildMap<String, List<RoutePattern>> {
                freshByRoute.forEach { (id, route) ->
                    val list = route.patterns.map(CachedRoutePattern::pattern)
                    if (list.isNotEmpty()) put(id, list)
                }
                fetched.groupBy { it.route.id }.forEach { (id, list) -> put(id, list) }
            }
            Result.success(merged)
        } catch (error: CancellationException) {
            throw error
        } catch (error: NetworkFailure) {
            resolveRoutesFailure(error, cachedCompleteRoutes)
        } catch (error: IllegalArgumentException) {
            logProblem("failed", "invalid_response")
            Result.failure(RoutePatternFailure.InvalidResponse(error))
        }
    }

    private suspend fun loadSinglePattern(
        patternCode: String,
        forceRefresh: Boolean,
    ): Result<RoutePattern?> {
        val now = clock.nowMillis()
        val cached = readPatternCache(
            patternCode = patternCode,
            minFetchedAtEpochMillis = now - ROUTE_PATTERN_STALE_TTL_MILLIS,
            accessedAtEpochMillis = now,
        )
        if (!forceRefresh && cached != null && cached.isFreshAt(now)) {
            return Result.success(cached.pattern)
        }

        return try {
            val fetched = remoteSource.getRoutePattern(patternCode)?.toDomain()
            if (fetched != null) {
                val writeTime = clock.nowMillis()
                writeSinglePatternCache(
                    patterns = listOf(CachedRoutePattern(fetched, fetchedAtEpochMillis = writeTime)),
                    minFetchedAtEpochMillis = writeTime - ROUTE_PATTERN_STALE_TTL_MILLIS,
                )
            }
            Result.success(fetched)
        } catch (error: CancellationException) {
            throw error
        } catch (error: NetworkFailure) {
            resolveSingleFailure(error, cached)
        } catch (error: IllegalArgumentException) {
            logProblem("failed", "invalid_response")
            Result.failure(RoutePatternFailure.InvalidResponse(error))
        }
    }

    private fun resolveRoutesFailure(
        error: NetworkFailure,
        cachedCompleteRoutes: Map<String, CachedRoutePatternsForRoute>,
    ): Result<Map<String, List<RoutePattern>>> {
        val allowsStale = error.allowsStaleCacheFallback()
        val cause = error.diagnosticKind()
        return if (allowsStale && cachedCompleteRoutes.isNotEmpty()) {
            logProblem("fallback_stale_cache", cause)
            Result.success(
                cachedCompleteRoutes.mapValues { (_, route) -> route.patterns.map(CachedRoutePattern::pattern) },
            )
        } else {
            logProblem("failed", cause)
            Result.failure(error.toRoutePatternFailure())
        }
    }

    private fun resolveSingleFailure(
        error: NetworkFailure,
        cached: CachedRoutePattern?,
    ): Result<RoutePattern?> {
        val allowsStale = error.allowsStaleCacheFallback()
        val cause = error.diagnosticKind()
        return if (allowsStale && cached != null) {
            logProblem("fallback_stale_cache", cause)
            Result.success(cached.pattern)
        } else {
            logProblem("failed", cause)
            Result.failure(error.toRoutePatternFailure())
        }
    }

    private suspend fun readPatternCache(
        patternCode: String,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): CachedRoutePattern? = try {
        apiCache.getPattern(
            patternCode = patternCode,
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            accessedAtEpochMillis = accessedAtEpochMillis,
        )
    } catch (error: SQLException) {
        logger.log(Level.WARNING, "Reading route pattern cache failed", error)
        null
    }

    private suspend fun readCompleteRoutesCache(
        routeIds: Set<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<String, CachedRoutePatternsForRoute> = try {
        apiCache.getCompleteRoutes(
            routeIds = routeIds,
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            accessedAtEpochMillis = accessedAtEpochMillis,
        )
    } catch (error: SQLException) {
        logger.log(Level.WARNING, "Reading route pattern cache failed", error)
        emptyMap()
    }

    private suspend fun writeSinglePatternCache(
        patterns: List<CachedRoutePattern>,
        minFetchedAtEpochMillis: Long,
    ) {
        try {
            apiCache.putPatterns(
                patterns = patterns,
                minFetchedAtEpochMillis = minFetchedAtEpochMillis,
                maxPatterns = ROUTE_PATTERN_MAX_CACHED,
            )
        } catch (error: SQLException) {
            logger.log(Level.WARNING, "Writing route pattern cache failed", error)
        }
    }

    private suspend fun replaceRoutesCache(
        routeIds: Set<String>,
        patterns: List<CachedRoutePattern>,
        fetchedAtEpochMillis: Long,
        minFetchedAtEpochMillis: Long,
    ) {
        try {
            apiCache.replaceRoutes(
                routeIds = routeIds,
                patterns = patterns,
                fetchedAtEpochMillis = fetchedAtEpochMillis,
                minFetchedAtEpochMillis = minFetchedAtEpochMillis,
                maxPatterns = ROUTE_PATTERN_MAX_CACHED,
            )
        } catch (error: SQLException) {
            logger.log(Level.WARNING, "Replacing route pattern cache failed", error)
        }
    }

    private fun logProblem(outcome: String, cause: String) =
        diagnostics.log(DiagnosticEvent.TransitDataProblem("route_patterns", outcome, cause))

    private companion object {
        val logger: Logger = Logger.getLogger("RoutePatternRepository")
    }
}

private fun CachedRoutePattern.isFreshAt(nowEpochMillis: Long): Boolean {
    val ageMillis = nowEpochMillis - fetchedAtEpochMillis
    return ageMillis in 0 until ROUTE_PATTERN_FRESH_TTL_MILLIS
}

private fun CachedRoutePatternsForRoute.isFreshAt(nowEpochMillis: Long): Boolean {
    val ageMillis = nowEpochMillis - fetchedAtEpochMillis
    return ageMillis in 0 until ROUTE_PATTERN_FRESH_TTL_MILLIS
}

private fun NetworkFailure.allowsStaleCacheFallback(): Boolean =
    this is NetworkFailure.Transport ||
        this is NetworkFailure.Configuration ||
        (
            this is NetworkFailure.Http &&
                (statusCode >= 500 || statusCode == 401 || statusCode == 403 || statusCode == 429)
            )

private fun NetworkFailure.toRoutePatternFailure(): RoutePatternFailure = when (this) {
    is NetworkFailure.Configuration -> RoutePatternFailure.Configuration(this)
    is NetworkFailure.Transport -> RoutePatternFailure.Connection(this)
    is NetworkFailure.Http -> when (statusCode) {
        401, 403 -> RoutePatternFailure.Authorization(statusCode, this)
        429 -> RoutePatternFailure.RateLimited(retryAfterSeconds, this)
        in 400..499 -> RoutePatternFailure.RequestRejected(statusCode, this)
        else -> RoutePatternFailure.ServiceUnavailable(statusCode, this)
    }
    is NetworkFailure.GraphQl,
    is NetworkFailure.InvalidPayload,
    -> RoutePatternFailure.InvalidResponse(this)
}

/**
 * Converts a [NetworkRoutePattern] into a domain [RoutePattern], applying **Station Grouping**
 * per stop while preserving the pattern's ordered stop sequence and collapsing adjacent stops that
 * belong to the same parent **Station**.
 */
internal fun NetworkRoutePattern.toDomain(): RoutePattern {
    val groupedStops = mutableListOf<TransitLocation>()
    stops.forEach { entry ->
        val canonical = entry.toCanonicalTransitLocation(route.mode)
        val previous = groupedStops.lastOrNull()
        if (previous != null && previous.id == canonical.id) {
            groupedStops[groupedStops.lastIndex] = previous.copy(
                modes = linkedSetOf<TransitMode>().apply {
                    addAll(previous.modes)
                    addAll(canonical.modes)
                },
            )
        } else {
            groupedStops.add(canonical)
        }
    }
    return RoutePattern(
        code = code,
        route = route,
        directionId = directionId,
        headsign = headsign,
        geometry = geometry,
        stops = groupedStops,
    )
}

private fun NetworkPatternStop.toCanonicalTransitLocation(routeMode: TransitMode): TransitLocation {
    val modes = linkedSetOf<TransitMode>().apply {
        parentStation?.modes?.let(::addAll)
        addAll(location.modes)
        add(routeMode)
    }
    val parent = parentStation
    return if (parent != null) {
        parent.copy(kind = TransitLocationKind.STATION, modes = modes)
    } else {
        location.copy(modes = modes)
    }
}
