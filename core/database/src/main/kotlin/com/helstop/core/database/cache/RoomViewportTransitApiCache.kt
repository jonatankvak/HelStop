package com.helstop.core.database.cache

import com.helstop.core.database.cache.internal.ExploreCacheJson
import com.helstop.core.database.cache.internal.ViewportTransitCacheDao
import com.helstop.core.database.cache.internal.ViewportTransitCacheItemEntity
import com.helstop.core.database.cache.internal.ViewportTransitCacheTileEntity
import com.helstop.core.database.cache.internal.ViewportTransitCacheTileWithItems
import com.helstop.core.database.internal.decodeModesCsv
import com.helstop.core.database.internal.encodeModesCsv
import com.helstop.core.database.internal.toTransitLocationKind
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitMode
import com.helstop.core.model.ViewportTransitItem
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomViewportTransitApiCache @Inject internal constructor(
    private val viewportTransitCacheDao: ViewportTransitCacheDao,
) : ViewportTransitApiCache {
    override suspend fun getTiles(
        keys: Set<ViewportTransitTileKey>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<ViewportTransitTileKey, CachedViewportTransitTile> {
        if (keys.isEmpty()) return emptyMap()
        val found = viewportTransitCacheDao.getOrEvictExpiredTiles(
            tileKeys = keys.map(ViewportTransitTileKey::storageKey),
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            accessedAtEpochMillis = accessedAtEpochMillis,
        )
        return found.associate { entry ->
            val tile = entry.toCachedTile()
            tile.key to tile
        }
    }

    override suspend fun putTiles(
        tiles: List<CachedViewportTransitTile>,
        minFetchedAtEpochMillis: Long,
        maxTiles: Int,
    ) {
        val tileEntities = tiles.map { cached ->
            ViewportTransitCacheTileEntity(
                tileKey = cached.key.storageKey,
                tileLat = cached.key.tileLat,
                tileLon = cached.key.tileLon,
                fetchedAtEpochMillis = cached.fetchedAtEpochMillis,
                lastAccessedAtEpochMillis = cached.fetchedAtEpochMillis,
            )
        }
        val itemEntities = tiles.flatMap { cached ->
            val tileKey = cached.key.storageKey
            cached.items.mapIndexed { index, item ->
                item.toEntity(tileKey = tileKey, sequenceIndex = index)
            }
        }
        viewportTransitCacheDao.replaceAndPrune(
            tiles = tileEntities,
            items = itemEntities,
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            maxTiles = maxTiles.coerceAtLeast(1),
        )
    }
}

private fun ViewportTransitItem.toEntity(
    tileKey: String,
    sequenceIndex: Int,
): ViewportTransitCacheItemEntity = ViewportTransitCacheItemEntity(
    tileKey = tileKey,
    sequenceIndex = sequenceIndex,
    locationId = location.id,
    name = location.name,
    latitude = location.position.latitude,
    longitude = location.position.longitude,
    kind = location.kind.name,
    modesCsv = location.modes.encodeModesCsv(),
    servingPatternsJson = ExploreCacheJson.encodeServingPatterns(servingPatterns),
)

private fun ViewportTransitCacheTileWithItems.toCachedTile() = CachedViewportTransitTile(
    key = ViewportTransitTileKey(
        tileLat = tile.tileLat,
        tileLon = tile.tileLon,
    ),
    fetchedAtEpochMillis = tile.fetchedAtEpochMillis,
    items = items
        .sortedBy(ViewportTransitCacheItemEntity::sequenceIndex)
        .map(ViewportTransitCacheItemEntity::toDomain),
)

private fun ViewportTransitCacheItemEntity.toDomain() = ViewportTransitItem(
    location = TransitLocation(
        id = locationId,
        name = name,
        position = GeoPoint(latitude, longitude),
        kind = kind.toTransitLocationKind(),
        modes = modesCsv.decodeModesCsv().ifEmpty { setOf(TransitMode.OTHER) },
    ),
    servingPatterns = ExploreCacheJson.decodeServingPatterns(servingPatternsJson),
)
