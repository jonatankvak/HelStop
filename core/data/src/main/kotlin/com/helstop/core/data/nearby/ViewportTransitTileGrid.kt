package com.helstop.core.data.nearby

import com.helstop.core.database.cache.ViewportTransitTileKey
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.GeoPoint
import kotlin.math.floor

/** Tile dimensions: ~1.67 km latitude × ~1.66 km longitude at Helsinki's 60.17°N. */
internal const val VIEWPORT_TILE_LAT_DEGREES = 0.015
internal const val VIEWPORT_TILE_LON_DEGREES = 0.030

/** Maximum bounding box span queried in one viewport load (~5.5 km × ~5.5 km around map center). */
internal const val MAX_VIEWPORT_LAT_SPAN_DEGREES = 0.050
internal const val MAX_VIEWPORT_LON_SPAN_DEGREES = 0.100

/** Clamps oversized zoomed-out viewports around their center so `stopsByBbox` stays fast and bounded. */
internal fun GeoBounds.clampToViewportQueryLimit(): GeoBounds {
    val halfLat = (latitudeSpan / 2.0).coerceAtMost(MAX_VIEWPORT_LAT_SPAN_DEGREES / 2.0)
    val halfLon = (longitudeSpan / 2.0).coerceAtMost(MAX_VIEWPORT_LON_SPAN_DEGREES / 2.0)
    val centerPoint = center
    return GeoBounds(
        south = (centerPoint.latitude - halfLat).coerceIn(-90.0, 90.0),
        west = (centerPoint.longitude - halfLon).coerceIn(-180.0, 180.0),
        north = (centerPoint.latitude + halfLat).coerceIn(-90.0, 90.0),
        east = (centerPoint.longitude + halfLon).coerceIn(-180.0, 180.0),
    )
}

internal fun tileForPoint(point: GeoPoint): ViewportTransitTileKey = ViewportTransitTileKey(
    tileLat = floor(point.latitude / VIEWPORT_TILE_LAT_DEGREES).toInt(),
    tileLon = floor(point.longitude / VIEWPORT_TILE_LON_DEGREES).toInt(),
)

/** Returns all spatial tile keys intersecting [bounds]. */
internal fun tilesForBounds(bounds: GeoBounds): List<ViewportTransitTileKey> {
    val minLat = floor(bounds.south / VIEWPORT_TILE_LAT_DEGREES).toInt()
    val maxLat = floor(bounds.north / VIEWPORT_TILE_LAT_DEGREES).toInt()
    val minLon = floor(bounds.west / VIEWPORT_TILE_LON_DEGREES).toInt()
    val maxLon = floor(bounds.east / VIEWPORT_TILE_LON_DEGREES).toInt()

    return buildList {
        for (lat in minLat..maxLat) {
            for (lon in minLon..maxLon) {
                add(ViewportTransitTileKey(tileLat = lat, tileLon = lon))
            }
        }
    }
}

/** Exact union bounding box covering all [tiles]. */
internal fun coveringBoundsForTiles(tiles: Collection<ViewportTransitTileKey>): GeoBounds {
    require(tiles.isNotEmpty()) { "At least one tile is required to compute covering bounds." }
    val minLat = tiles.minOf(ViewportTransitTileKey::tileLat) * VIEWPORT_TILE_LAT_DEGREES
    val maxLat = (tiles.maxOf(ViewportTransitTileKey::tileLat) + 1) * VIEWPORT_TILE_LAT_DEGREES
    val minLon = tiles.minOf(ViewportTransitTileKey::tileLon) * VIEWPORT_TILE_LON_DEGREES
    val maxLon = (tiles.maxOf(ViewportTransitTileKey::tileLon) + 1) * VIEWPORT_TILE_LON_DEGREES
    return GeoBounds(
        south = minLat.coerceIn(-90.0, 90.0),
        west = minLon.coerceIn(-180.0, 180.0),
        north = maxLat.coerceIn(-90.0, 90.0),
        east = maxLon.coerceIn(-180.0, 180.0),
    )
}
