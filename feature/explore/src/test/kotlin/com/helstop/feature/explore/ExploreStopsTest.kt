package com.helstop.feature.explore

import com.helstop.core.model.DiscoveredLocation
import com.helstop.core.model.HelsinkiCenter
import com.helstop.core.model.VehicleTripStop
import com.helstop.core.model.ViewportTransitItem
import com.helstop.core.testing.fixtures.kamppiStation
import com.helstop.core.testing.fixtures.lasipalatsiStop
import com.helstop.core.testing.fixtures.pasilaStation
import com.helstop.core.testing.fixtures.rautatientoriStation
import com.helstop.core.testing.fixtures.sampleCentralHelsinkiNearbyItems
import com.helstop.core.testing.fixtures.sampleNearbyTransitItem
import com.helstop.core.testing.fixtures.sampleTransitLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ExploreStopsTest {
    private val nearbyItems = sampleCentralHelsinkiNearbyItems()

    @Test
    fun listSelectionAndMap_agreeOnWhatIsDiscovered() {
        val stops = ExploreStops(nearbyItems, discoveryTimes = mapOf(rautatientoriStation().id to 1_000L))
        val expected = mapOf(rautatientoriStation().id to true, lasipalatsiStop().id to false)

        assertEquals(expected, stops.nearby.associate { it.item.location.id to it.discovered })
        assertEquals(expected, stops.mapItems.associate { it.id to it.discovered })
        expected.forEach { (id, discovered) ->
            assertEquals(discovered, ExploreUiState(stops = stops, selectedStopId = id).selectedStop?.discovered)
        }
        assertTrue(stops.mapItems.none { it.newlyDiscovered })
    }

    @Test
    fun visitedStopWithoutKnownStation_isDiscoveredSinceTheSameDay() {
        val platform = sampleTransitLocation(id = "HSL:1020601", name = "Kamppi platform 1")
        val progression = NewPlayerProgression.copy(
            discoveries = mapOf(
                kamppiStation().id to DiscoveredLocation(
                    location = kamppiStation(),
                    firstDiscoveredAtEpochMillis = 1_000L,
                    firstJourneyId = "j-1",
                    visitCount = 1,
                    exactStopIds = setOf(platform.id),
                    territoryId = null,
                ),
            ),
        )

        val stops = ExploreStops(
            visibleItems = listOf(sampleNearbyTransitItem(kamppiStation()), sampleNearbyTransitItem(platform)),
            discoveryTimes = progression.toDiscoveryTimes(),
        )

        assertEquals(listOf(1_000L, 1_000L), stops.nearby.map(ExploreStop::discoveredAtEpochMillis))
    }

    @Test
    fun passedStops_lightUpOnTheMapOnly() {
        val stops = ExploreStops(
            visibleItems = nearbyItems,
            passedStops = listOf(
                VehicleTripStop(sampleTransitLocation(id = "HSL:platform"), parentStation = rautatientoriStation()),
                VehicleTripStop(pasilaStation(), parentStation = null),
            ),
        )

        assertTrue(stops.nearby.none(ExploreStop::discovered))
        assertEquals(
            listOf(lasipalatsiStop().id, rautatientoriStation().id, pasilaStation().id),
            stops.mapItems.map { it.id },
        )
        assertEquals(listOf(false, true, true), stops.mapItems.map { it.discovered })
        assertEquals(listOf(false, true, true), stops.mapItems.map { it.newlyDiscovered })
    }

    @Test
    fun updatingWithEqualInputs_keepsTheSameInstance() {
        val discovered = mapOf(rautatientoriStation().id to 1_000L)
        val viewportItems = nearbyItems.map { ViewportTransitItem(it.location) }
        val stops = ExploreStops(nearbyItems, discovered)

        assertSame(
            stops,
            stops.updated(
                visibleItems = sampleCentralHelsinkiNearbyItems().map { ViewportTransitItem(it.location) },
                userPosition = null,
                sortOrigin = HelsinkiCenter,
                discoveryTimes = discovered.toMap(),
                passedStops = emptyList(),
            ),
        )
        assertNotEquals(
            stops,
            stops.updated(
                visibleItems = viewportItems,
                userPosition = null,
                sortOrigin = HelsinkiCenter,
                discoveryTimes = emptyMap(),
                passedStops = emptyList(),
            ),
        )
    }
}
