package com.helstop.core.maps

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.MapViewport
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import org.maplibre.compose.camera.Viewport
import org.maplibre.compose.map.MapState
import org.maplibre.spatialk.geojson.BoundingBox

internal const val ViewportDebounceMillis = 250L

internal fun GeoBounds.toBoundingBox() = BoundingBox(
    southwest = GeoPoint(latitude = south, longitude = west).toPosition(),
    northeast = GeoPoint(latitude = north, longitude = east).toPosition(),
)

/** The area around these points, at least [minSpanDegrees] wide and high so one stop is not shown too close. */
internal fun List<GeoPoint>.toBounds(minSpanDegrees: Double): GeoBounds? {
    if (isEmpty()) return null
    val south = minOf(GeoPoint::latitude)
    val north = maxOf(GeoPoint::latitude)
    val west = minOf(GeoPoint::longitude)
    val east = maxOf(GeoPoint::longitude)
    val latitudeMargin = ((minSpanDegrees - (north - south)) / 2).coerceAtLeast(0.0)
    val longitudeMargin = ((minSpanDegrees - (east - west)) / 2).coerceAtLeast(0.0)
    return GeoBounds(
        south = (south - latitudeMargin).coerceIn(-90.0, 90.0),
        west = (west - longitudeMargin).coerceIn(-180.0, 180.0),
        north = (north + latitudeMargin).coerceIn(-90.0, 90.0),
        east = (east + longitudeMargin).coerceIn(-180.0, 180.0),
    )
}

/** Converts a rendered MapLibre [Viewport] into a domain [MapViewport], or null if its bounds are degenerate. */
internal fun Viewport.toMapViewportOrNull(): MapViewport? {
    val bounds = visibleBoundsToGeoBounds(
        south = visibleBounds.south,
        west = visibleBounds.west,
        north = visibleBounds.north,
        east = visibleBounds.east,
    )
    val zoom = cameraPosition.zoom
    val visualCenter = cameraPosition.center.let { pos ->
        if (pos.latitude in -90.0..90.0 && pos.longitude in -180.0..180.0) {
            GeoPoint(latitude = pos.latitude, longitude = pos.longitude)
        } else {
            null
        }
    }
    return if (bounds != null && zoom.isFinite()) {
        MapViewport(bounds = bounds, zoom = zoom, center = visualCenter ?: bounds.center)
    } else {
        null
    }
}

internal fun visibleBoundsToGeoBounds(
    south: Double,
    west: Double,
    north: Double,
    east: Double,
): GeoBounds? {
    if (!allFinite(south, west, north, east)) return null
    val clampedSouth = south.coerceIn(-90.0, 90.0)
    val clampedNorth = north.coerceIn(-90.0, 90.0)
    val (clampedWest, clampedEast) = if (east - west >= 360.0) {
        -180.0 to 180.0
    } else {
        west.coerceIn(-180.0, 180.0) to east.coerceIn(-180.0, 180.0)
    }
    return if (clampedNorth > clampedSouth && clampedEast > clampedWest) {
        GeoBounds(
            south = clampedSouth,
            west = clampedWest,
            north = clampedNorth,
            east = clampedEast,
        )
    } else {
        null
    }
}

private fun allFinite(vararg values: Double): Boolean = values.all(Double::isFinite)

/** Debounces rapid camera frames during pans and pinches while dropping duplicate settled viewports. */
@OptIn(FlowPreview::class)
internal fun Flow<MapViewport>.debounceViewportChanges(
    debounceMillis: Long = ViewportDebounceMillis,
): Flow<MapViewport> = distinctUntilChanged().debounce(debounceMillis).distinctUntilChanged()

@Composable
internal fun EmitDebouncedViewportChanges(
    mapState: MapState,
    onViewportChange: (MapViewport) -> Unit,
) {
    val currentOnViewportChange by rememberUpdatedState(onViewportChange)
    LaunchedEffect(mapState) {
        snapshotFlow { mapState.viewport }
            .mapNotNull { it?.toMapViewportOrNull() }
            .debounceViewportChanges()
            .collect { viewport ->
                currentOnViewportChange(viewport)
            }
    }
}
