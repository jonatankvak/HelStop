package com.helstop.feature.explore

import com.helstop.core.data.nearby.NearbyTransitFailure
import com.helstop.core.data.nearby.NearbyTransitRepository
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.NearbyTransitData
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.model.ViewportTransitData
import com.helstop.core.model.ViewportTransitItem
import com.helstop.core.model.distanceMetersTo
import com.helstop.core.model.toBoundingBox
import com.helstop.core.testing.fakes.FakeLocationRepository
import com.helstop.core.testing.fakes.FakeNearbyTransitRepository
import com.helstop.core.testing.fakes.FakeOngoingJourneyRepository
import com.helstop.core.testing.fakes.FakeTerritoryRepository
import com.helstop.core.testing.fixtures.HelsinkiTestCoordinates
import com.helstop.core.testing.fixtures.sampleCentralHelsinkiNearbyItems
import com.helstop.core.testing.fixtures.sampleHelsinkiTerritories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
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

    @Test
    fun pannedStopListSortsByMapCenterWhileKeepingDistancesFromPlayerGps() = runTest(testDispatcher) {
        val centralStop = TransitLocation(
            id = "HSL:central",
            name = "Central Stop",
            position = HelsinkiTestCoordinates.Rautatientori,
            kind = TransitLocationKind.STATION,
            modes = setOf(TransitMode.METRO),
        )
        val kallioStop = TransitLocation(
            id = "HSL:kallio",
            name = "Kallio Stop",
            position = HelsinkiTestCoordinates.Kallio,
            kind = TransitLocationKind.STOP,
            modes = setOf(TransitMode.TRAM),
        )
        val repository = FakeNearbyTransitRepository(
            defaultViewportResponse = Result.success(
                ViewportTransitData(listOf(ViewportTransitItem(centralStop), ViewportTransitItem(kallioStop))),
            ),
        )
        val locationRepository = FakeLocationRepository(fixAt(HelsinkiTestCoordinates.Rautatientori))
        val viewModel = createExploreViewModel(
            nearbyTransitRepository = repository,
            territoryRepository = FakeTerritoryRepository(sampleHelsinkiTerritories()),
            locationRepository = locationRepository,
        )
        collectUiStates(viewModel)
        advanceUntilIdle()

        // Pan the map north to Kallio while GPS stays at Rautatientori.
        val kallioBounds = HelsinkiTestCoordinates.Kallio.toBoundingBox(radiusMeters = 2_000.0)
        viewModel.onAction(ExploreEvent.ViewportChanged(kallioBounds, zoom = 13.5))
        advanceUntilIdle()

        val stops = viewModel.uiState.value.stops.nearby
        assertEquals(listOf("HSL:kallio", "HSL:central"), stops.map { it.item.location.id })
        assertEquals(
            HelsinkiTestCoordinates.Rautatientori.distanceMetersTo(HelsinkiTestCoordinates.Kallio),
            stops.first().distanceMeters,
        )
    }

    @Test
    fun panningOutsideHslServiceAreaSkipsRemoteQueryAndShowsOutsideLabel() = runTest(testDispatcher) {
        val repository = centralHelsinkiStopsRepository()
        val viewModel = createExploreViewModel(
            nearbyTransitRepository = repository,
            territoryRepository = FakeTerritoryRepository(sampleHelsinkiTerritories()),
        )
        collectUiStates(viewModel)
        advanceUntilIdle()
        val requestsBeforeOutsidePan = repository.viewportRequests.size

        val tampereBounds = HelsinkiTestCoordinates.OutsideHslServiceArea.toBoundingBox(radiusMeters = 1_000.0)
        viewModel.onAction(ExploreEvent.ViewportChanged(tampereBounds, zoom = 13.0))
        advanceUntilIdle()

        assertEquals(requestsBeforeOutsidePan, repository.viewportRequests.size)
        assertEquals(NearbyTransitUiState.Empty, viewModel.uiState.value.nearbyTransitState)
        assertEquals(ExploreUiState.OutsideHslAreaLabel, viewModel.uiState.value.currentTerritory.name)
        assertEquals(0, viewModel.uiState.value.currentTerritory.claimCount)

        // Panning back into Helsinki reloads stops immediately.
        val kallioBounds = HelsinkiTestCoordinates.Kallio.toBoundingBox(radiusMeters = 900.0)
        viewModel.onAction(ExploreEvent.ViewportChanged(kallioBounds, zoom = 13.5))
        advanceUntilIdle()
        assertEquals(requestsBeforeOutsidePan + 1, repository.viewportRequests.size)
        assertTrue(viewModel.uiState.value.nearbyTransitState is NearbyTransitUiState.Content)
    }

    @Test
    fun overlappingPanAfterErrorTransitionsThroughLoadingBeforeRecovering() = runTest(testDispatcher) {
        val repository = FakeNearbyTransitRepository(
            queuedViewportResponses = listOf(
                Result.failure(NearbyTransitFailure.Connection(RuntimeException("offline"))),
                Result.success(ViewportTransitData(emptyList())),
            ),
        )
        val viewModel = createExploreViewModel(nearbyTransitRepository = repository)
        val states = collectUiStates(viewModel)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.nearbyTransitState is NearbyTransitUiState.Error)
        states.clear()

        val shifted = GeoBounds(south = 60.167, west = 24.930, north = 60.177, east = 24.950)
        viewModel.onAction(ExploreEvent.ViewportChanged(shifted, zoom = 13.2))
        advanceUntilIdle()

        assertTrue(states.any { it.nearbyTransitState is NearbyTransitUiState.Loading })
        assertEquals(NearbyTransitUiState.Empty, viewModel.uiState.value.nearbyTransitState)
    }

    @Test
    fun panningOutsideHslWhileInFlightCancelsLoadAndIgnoresRetry() = runTest(testDispatcher) {
        val slowRepository = object : NearbyTransitRepository {
            var calls = 0

            override suspend fun getNearbyTransit(
                latitude: Double,
                longitude: Double,
                radiusMeters: Int,
                forceRefresh: Boolean,
            ): Result<NearbyTransitData> = Result.success(NearbyTransitData(emptyList()))

            override suspend fun getTransitInBounds(
                bounds: GeoBounds,
                forceRefresh: Boolean,
            ): Result<ViewportTransitData> {
                calls++
                delay(5_000L)
                return Result.success(
                    ViewportTransitData(sampleCentralHelsinkiNearbyItems().map { ViewportTransitItem(it.location) }),
                )
            }
        }
        val viewModel = createExploreViewModel(
            nearbyTransitRepository = slowRepository,
            territoryRepository = FakeTerritoryRepository(sampleHelsinkiTerritories()),
        )
        collectUiStates(viewModel)
        // Let the initial Helsinki load start, then pan outside HSL before it completes.
        advanceTimeBy(1_000L)
        assertEquals(1, slowRepository.calls)

        val tampereBounds = HelsinkiTestCoordinates.OutsideHslServiceArea.toBoundingBox(radiusMeters = 1_000.0)
        viewModel.onAction(ExploreEvent.ViewportChanged(tampereBounds, zoom = 13.0))
        advanceUntilIdle()

        assertEquals(NearbyTransitUiState.Empty, viewModel.uiState.value.nearbyTransitState)
        assertTrue(viewModel.uiState.value.stops.nearby.isEmpty())
        assertEquals(ExploreUiState.OutsideHslAreaLabel, viewModel.uiState.value.currentTerritory.name)

        // Tapping retry while panned outside the HSL Service Area does not query Digitransit.
        viewModel.onAction(ExploreEvent.Retry)
        advanceUntilIdle()
        assertEquals(1, slowRepository.calls)
        assertEquals(NearbyTransitUiState.Empty, viewModel.uiState.value.nearbyTransitState)
    }
}
