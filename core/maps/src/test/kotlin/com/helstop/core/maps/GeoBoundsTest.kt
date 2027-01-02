package com.helstop.core.maps

import com.helstop.core.model.GeoBounds
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.MapViewport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GeoBoundsTest {
    @Test
    fun containsEveryPoint() {
        val bounds = listOf(GeoPoint(60.16, 24.74), GeoPoint(60.19, 25.01), GeoPoint(60.17, 24.94))
            .toBounds(MinSpan)

        assertEquals(GeoBounds(south = 60.16, west = 24.74, north = 60.19, east = 25.01), bounds)
        assertEquals(60.16, bounds!!.toBoundingBox().southwest.latitude, 0.0)
        assertEquals(25.01, bounds.toBoundingBox().northeast.longitude, 0.0)
    }

    @Test
    fun oneStopIsShownWithItsSurroundings() {
        val stop = GeoPoint(60.17, 24.94)
        val bounds = checkNotNull(listOf(stop).toBounds(MinSpan))

        assertEquals(MinSpan, bounds.north - bounds.south, 1e-9)
        assertEquals(MinSpan, bounds.east - bounds.west, 1e-9)
        assertEquals(stop.latitude, bounds.center.latitude, 1e-9)
        assertEquals(stop.longitude, bounds.center.longitude, 1e-9)
    }

    @Test
    fun nothingToShowHasNoBounds() {
        assertNull(emptyList<GeoPoint>().toBounds(MinSpan))
    }

    @Test
    fun visibleBoundsConversionClampsWorldSpanAndRejectsDegenerateBounds() {
        assertEquals(
            GeoBounds(south = 60.15, west = 24.90, north = 60.19, east = 24.98),
            visibleBoundsToGeoBounds(south = 60.15, west = 24.90, north = 60.19, east = 24.98),
        )
        assertEquals(
            GeoBounds(south = -90.0, west = -180.0, north = 90.0, east = 180.0),
            visibleBoundsToGeoBounds(south = -95.0, west = -200.0, north = 95.0, east = 200.0),
        )
        assertNull(visibleBoundsToGeoBounds(south = 60.17, west = 24.94, north = 60.17, east = 24.95))
        assertNull(visibleBoundsToGeoBounds(south = Double.NaN, west = 24.94, north = 60.18, east = 24.95))
    }

    @Test
    fun debounceViewportChangesEmitsOnlySettledDistinctViewports() = runTest {
        val raw = MutableSharedFlow<MapViewport>()
        val emitted = mutableListOf<MapViewport>()
        val job = backgroundScope.launch {
            raw.debounceViewportChanges(debounceMillis = 250L).collect(emitted::add)
        }
        runCurrent()

        val pan1 = MapViewport(GeoBounds(60.16, 24.92, 60.18, 24.95), zoom = 13.2)
        val pan2 = MapViewport(GeoBounds(60.17, 24.93, 60.19, 24.96), zoom = 13.5)
        val pan3 = MapViewport(GeoBounds(60.18, 24.94, 60.20, 24.97), zoom = 14.0)

        raw.emit(pan1)
        advanceTimeBy(100L)
        raw.emit(pan2)
        advanceTimeBy(100L)
        raw.emit(pan3)
        advanceTimeBy(249L)
        runCurrent()
        assertEquals(emptyList<MapViewport>(), emitted)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(pan3), emitted)

        // Duplicate settled emission is ignored.
        raw.emit(pan3)
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(listOf(pan3), emitted)

        job.cancel()
    }

    private companion object {
        const val MinSpan = 0.008
    }
}
