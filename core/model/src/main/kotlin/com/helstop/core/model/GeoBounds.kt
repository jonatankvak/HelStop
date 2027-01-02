package com.helstop.core.model

import kotlin.math.cos

private const val METERS_PER_DEGREE_LATITUDE = 111_195.0
private const val MIN_COSINE_LATITUDE = 0.01

/**
 * Axis-aligned geographic bounding box in WGS84 degrees.
 *
 * [north] is always greater than or equal to [south], and [east] is always greater than or equal
 * to [west].
 */
data class GeoBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
) {
    init {
        require(south.isFinite() && west.isFinite() && north.isFinite() && east.isFinite()) {
            "GeoBounds coordinates must be finite."
        }
        require(south in -90.0..90.0 && north in -90.0..90.0) {
            "GeoBounds latitudes must be between -90 and 90."
        }
        require(west in -180.0..180.0 && east in -180.0..180.0) {
            "GeoBounds longitudes must be between -180 and 180."
        }
        require(north >= south) { "GeoBounds north ($north) must be >= south ($south)." }
        require(east >= west) { "GeoBounds east ($east) must be >= west ($west)." }
    }

    val center: GeoPoint
        get() = GeoPoint(latitude = (south + north) / 2.0, longitude = (west + east) / 2.0)

    val latitudeSpan: Double
        get() = north - south

    val longitudeSpan: Double
        get() = east - west

    fun contains(point: GeoPoint): Boolean =
        point.latitude in south..north && point.longitude in west..east

    fun contains(other: GeoBounds): Boolean =
        other.south >= south && other.north <= north && other.west >= west && other.east <= east

    fun intersects(other: GeoBounds): Boolean =
        other.north >= south && other.south <= north && other.east >= west && other.west <= east
}

/** Visible map rectangle, visual center (respecting bottom panel insets), and zoom level emitted by Explore. */
data class MapViewport(
    val bounds: GeoBounds,
    val zoom: Double,
    val center: GeoPoint = bounds.center,
) {
    init {
        require(zoom.isFinite()) { "MapViewport zoom must be finite." }
    }
}

/** Builds a bounding box around this [GeoPoint] extending roughly [radiusMeters] in each cardinal direction. */
fun GeoPoint.toBoundingBox(radiusMeters: Double): GeoBounds {
    require(radiusMeters.isFinite() && radiusMeters >= 0.0) { "Radius must be finite and non-negative." }
    val latDelta = radiusMeters / METERS_PER_DEGREE_LATITUDE
    val cosLat = cos(Math.toRadians(latitude)).coerceAtLeast(MIN_COSINE_LATITUDE)
    val lonDelta = radiusMeters / (METERS_PER_DEGREE_LATITUDE * cosLat)
    return GeoBounds(
        south = (latitude - latDelta).coerceIn(-90.0, 90.0),
        west = (longitude - lonDelta).coerceIn(-180.0, 180.0),
        north = (latitude + latDelta).coerceIn(-90.0, 90.0),
        east = (longitude + lonDelta).coerceIn(-180.0, 180.0),
    )
}
