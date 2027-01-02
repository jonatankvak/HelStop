package com.helstop.feature.explore

import com.helstop.core.model.GeoBounds
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.toBoundingBox
import com.helstop.core.testing.fakes.FakeLocationRepository
import com.helstop.core.testing.fakes.FakeOngoingJourneyRepository
import com.helstop.core.testing.fakes.FakeTerritoryRepository
import com.helstop.core.testing.fixtures.HelsinkiTestCoordinates
import com.helstop.core.testing.fixtures.sampleHelsinkiTerritories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Covers unlocked Explore viewport reloading, map-center Territory Pill, and the real-GPS Start guard. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExploreViewportViewModelTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun panningMapReloadsViewportBoundsAndUpdatesMapCenterTerritoryPill() = runTest(testDispatcher) {
        val repository = centralHelsinkiStopsRepository()
        val locationRepository = FakeLocationRepository(fixAt(HelsinkiTestCoordinates.OutsideHslServiceArea))
        val viewModel = createExploreViewModel(
            nearbyTransitRepository = repository,
            territoryRepository = FakeTerritoryRepository(sampleHelsinkiTerritories()),
            locationRepository = locationRepository,
        )
        collectUiStates(viewModel)
        advanceUntilIdle()

        // Initially outside HSL -> City Preview anchored on Central Helsinki.
        assertTrue(viewModel.uiState.value.isCityPreview)
        assertEquals("Central Helsinki", viewModel.uiState.value.currentTerritory.name)
        assertTrue(viewModel.uiState.value.stops.nearby.all { it.distanceMeters == null })

        // Pan the map to Kallio -> reloads bbox and Territory Pill tracks Kallio even in City Preview.
        val kallioBounds = HelsinkiTestCoordinates.Kallio.toBoundingBox(radiusMeters = 900.0)
        viewModel.onAction(ExploreEvent.ViewportChanged(kallioBounds, zoom = 13.5))
        advanceUntilIdle()

        assertEquals(kallioBounds, repository.viewportRequests.last().bounds)
        assertEquals("Kallio & Sörnäinen", viewModel.uiState.value.currentTerritory.name)
        assertEquals(20, viewModel.uiState.value.currentTerritory.claimCount)
        assertTrue(viewModel.uiState.value.isCityPreview)

        // Pan outside Territory polygons -> Territory Pill falls back to HSL Service Area with 0 counts.
        val westernEspoo = GeoPoint(60.12, 24.45).toBoundingBox(radiusMeters = 900.0)
        viewModel.onAction(ExploreEvent.ViewportChanged(westernEspoo, zoom = 13.0))
        advanceUntilIdle()

        assertEquals(ExploreUiState.HslServiceAreaFallbackName, viewModel.uiState.value.currentTerritory.name)
        assertEquals(0, viewModel.uiState.value.currentTerritory.claimCount)
    }

    @Test
    fun tinyViewportJitterSkipsRedundantReloadWhileOverlappingPanKeepsVisibleStops() = runTest(testDispatcher) {
        val repository = centralHelsinkiStopsRepository()
        val viewModel = createExploreViewModel(nearbyTransitRepository = repository)
        val states = collectUiStates(viewModel)
        advanceUntilIdle()

        val initialBounds = GeoBounds(south = 60.165, west = 24.930, north = 60.175, east = 24.950)
        viewModel.onAction(ExploreEvent.ViewportChanged(initialBounds, zoom = 13.2))
        advanceUntilIdle()
        val countAfterFirst = repository.viewportRequests.size

        // Tiny 10 m shift -> skipped.
        val jitter = GeoBounds(south = 60.1651, west = 24.930, north = 60.1751, east = 24.950)
        viewModel.onAction(ExploreEvent.ViewportChanged(jitter, zoom = 13.2))
        advanceUntilIdle()
        assertEquals(countAfterFirst, repository.viewportRequests.size)

        // Overlapping pan (500 m north) reloads without flashing Loading.
        states.clear()
        val overlappingPan = GeoBounds(south = 60.170, west = 24.930, north = 60.180, east = 24.950)
        viewModel.onAction(ExploreEvent.ViewportChanged(overlappingPan, zoom = 13.2))
        advanceUntilIdle()
        assertEquals(countAfterFirst + 1, repository.viewportRequests.size)
        assertTrue(states.all { it.nearbyTransitState is NearbyTransitUiState.Content })

        // Disjoint pan far away clears stale stops to Loading before new ones arrive.
        states.clear()
        val farPan = GeoBounds(south = 60.250, west = 24.800, north = 60.260, east = 24.820)
        viewModel.onAction(ExploreEvent.ViewportChanged(farPan, zoom = 13.2))
        advanceUntilIdle()
        assertTrue(states.any { it.nearbyTransitState is NearbyTransitUiState.Loading })
        assertTrue(states.last().nearbyTransitState is NearbyTransitUiState.Content)
    }

    @Test
    fun distancesAppearInsideHslServiceAreaAndAreOmittedInCityPreview() = runTest(testDispatcher) {
        val locationRepository = FakeLocationRepository(fixAt(HelsinkiTestCoordinates.Rautatientori))
        val viewModel = createExploreViewModel(locationRepository = locationRepository)
        collectUiStates(viewModel)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isCityPreview)
        assertTrue(viewModel.uiState.value.stops.nearby.all { it.distanceMeters != null })
        assertNotNull(viewModel.uiState.value.stops.nearby.first().distanceText)

        locationRepository.setState(fixAt(HelsinkiTestCoordinates.OutsideHslServiceArea))
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isCityPreview)
        assertTrue(viewModel.uiState.value.stops.nearby.all { it.distanceMeters == null })
        assertNull(viewModel.uiState.value.stops.nearby.first().distanceText)
    }

    @Test
    fun startJourneyStaysBlockedOutsideHslServiceAreaEvenAfterPanningToHelsinki() = runTest(testDispatcher) {
        val locationRepository = FakeLocationRepository(fixAt(HelsinkiTestCoordinates.OutsideHslServiceArea))
        val ongoingRepository = FakeOngoingJourneyRepository()
        val viewModel = createExploreViewModel(
            locationRepository = locationRepository,
            ongoingJourneyRepository = ongoingRepository,
        )
        collectUiStates(viewModel)
        advanceUntilIdle()

        val centralBounds = HelsinkiTestCoordinates.Rautatientori.toBoundingBox(radiusMeters = 800.0)
        viewModel.onAction(ExploreEvent.ViewportChanged(centralBounds, zoom = 14.0))
        advanceUntilIdle()

        viewModel.onStartJourney()
        advanceUntilIdle()

        assertEquals(0, ongoingRepository.startCount)
        assertFalse(viewModel.uiState.value.isOngoingJourneyActive)
        assertEquals(ExploreNotice.OUTSIDE_HSL_AREA, viewModel.uiState.value.notice)
    }
}
