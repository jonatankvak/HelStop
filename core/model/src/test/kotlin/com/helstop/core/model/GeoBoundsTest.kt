package com.helstop.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeoBoundsTest {
    @Test
    fun centerContainsAndIntersectsWorkAsExpected() {
        val central = GeoBounds(south = 60.16, west = 24.92, north = 60.18, east = 24.96)
        val inner = GeoBounds(south = 60.165, west = 24.93, north = 60.175, east = 24.95)
        val overlapping = GeoBounds(south = 60.17, west = 24.95, north = 60.19, east = 24.98)
        val disjoint = GeoBounds(south = 60.20, west = 25.00, north = 60.22, east = 25.04)

        assertEquals(GeoPoint(60.17, 24.94), central.center)
        assertTrue(central.contains(GeoPoint(60.17, 24.94)))
        assertFalse(central.contains(GeoPoint(60.19, 24.94)))
        assertTrue(central.contains(inner))
        assertFalse(central.contains(overlapping))
        assertTrue(central.intersects(overlapping))
        assertFalse(central.intersects(disjoint))
    }

    @Test
    fun toBoundingBoxProducesSymmetricBoxAroundPoint() {
        val box = HelsinkiCenter.toBoundingBox(radiusMeters = 800.0)

        assertEquals(HelsinkiCenter.latitude, box.center.latitude, 1e-6)
        assertEquals(HelsinkiCenter.longitude, box.center.longitude, 1e-6)
        assertTrue(box.contains(HelsinkiCenter))
        assertTrue(box.longitudeSpan > box.latitudeSpan)
    }

    @Test
    fun routeSummaryIdentifiesHslTrunkBuses() {
        val trunkBus = RouteSummary(
            id = "HSL:1500",
            shortName = "500",
            mode = TransitMode.BUS,
            gtfsRouteType = HSL_TRUNK_BUS_GTFS_TYPE,
        )
        val localBus = RouteSummary(
            id = "HSL:4611",
            shortName = "611",
            mode = TransitMode.BUS,
            gtfsRouteType = 701,
        )
        val tram = RouteSummary(
            id = "HSL:1007",
            shortName = "7",
            mode = TransitMode.TRAM,
            gtfsRouteType = 0,
        )

        assertTrue(trunkBus.isTrunkBus)
        assertFalse(localBus.isTrunkBus)
        assertFalse(tram.isTrunkBus)
    }
}
