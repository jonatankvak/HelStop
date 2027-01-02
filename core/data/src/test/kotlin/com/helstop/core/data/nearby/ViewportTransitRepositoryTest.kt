package com.helstop.core.data.nearby

import com.helstop.core.database.InMemoryDatabaseRule
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.HSL_TRUNK_BUS_GTFS_TYPE
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.ServingPatternSummary
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.network.NetworkFailure
import com.helstop.core.network.nearby.NearbyTransitRemoteSource
import com.helstop.core.network.nearby.NetworkNearbyTransitData
import com.helstop.core.network.nearby.NetworkViewportTransitData
import com.helstop.core.network.nearby.NetworkViewportTransitEntry
import com.helstop.core.testing.fakes.FakeClock
import com.helstop.core.testing.fakes.FakeDiagnostics
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ViewportTransitRepositoryTest {
    @get:Rule
    val database = InMemoryDatabaseRule(queryDispatcher = Dispatchers.Unconfined)

    private val bundledAssetSource = BundledNearbyTransitAssetSource(Dispatchers.Unconfined)

    @Test
    fun groupsStationChildStopsMergingServingPatternsAndServesFreshTilesFromCache() = runTest {
        var nowMillis = 1_000_000L
        val clock = FakeClock(now = { nowMillis })
        val station = TransitLocation(
            id = "HSL:1000103",
            name = "Rautatientori",
            position = GeoPoint(60.1712, 24.9414),
            kind = TransitLocationKind.STATION,
            modes = setOf(TransitMode.METRO),
        )
        val metroPattern = ServingPatternSummary(
            code = "HSL:31M1:0:01",
            route = RouteSummary("HSL:31M1", "M1", mode = TransitMode.METRO, gtfsRouteType = 1),
            directionId = 0,
            headsign = "Vuosaari",
        )
        val trunkBusPattern = ServingPatternSummary(
            code = "HSL:1500:0:01",
            route = RouteSummary("HSL:1500", "500", mode = TransitMode.BUS, gtfsRouteType = HSL_TRUNK_BUS_GTFS_TYPE),
            directionId = 0,
            headsign = "Itäkeskus",
        )
        val remote = RecordingViewportRemoteSource { _ ->
            NetworkViewportTransitData(
                entries = listOf(
                    NetworkViewportTransitEntry(
                        location = TransitLocation(
                            "HSL:platform-1",
                            "Rautatientori 1",
                            GeoPoint(60.1712, 24.9414),
                            TransitLocationKind.STOP,
                            setOf(TransitMode.METRO),
                        ),
                        parentStation = station,
                        servingPatterns = listOf(metroPattern),
                    ),
                    NetworkViewportTransitEntry(
                        location = TransitLocation(
                            "HSL:bay-2",
                            "Rautatientori bay 2",
                            GeoPoint(60.1714, 24.9416),
                            TransitLocationKind.STOP,
                            setOf(TransitMode.BUS),
                        ),
                        parentStation = station,
                        servingPatterns = listOf(trunkBusPattern),
                    ),
                ),
            )
        }
        val repo = createRepository(remote, clock)
        val bounds = GeoBounds(south = 60.168, west = 24.935, north = 60.174, east = 24.946)

        val first = repo.getTransitInBounds(bounds).getOrThrow()
        assertFalse(first.isOfflineFallback)
        assertEquals(1, remote.requestedBounds.size)
        val grouped = first.items.single()
        assertEquals("HSL:1000103", grouped.location.id)
        assertEquals(setOf(TransitMode.METRO, TransitMode.BUS), grouped.location.modes)
        assertEquals(setOf("HSL:31M1:0:01", "HSL:1500:0:01"), grouped.servingPatterns.map { it.code }.toSet())

        // Within fresh TTL (15m), reading the same bbox hits Room cache with zero network calls.
        nowMillis += 5L * 60L * 1_000L
        val second = repo.getTransitInBounds(bounds).getOrThrow()
        assertEquals(first, second)
        assertEquals(1, remote.requestedBounds.size)
    }

    @Test
    fun partialPanFetchesOnlyUncachedTilesAndMergesWithFreshCachedTiles() = runTest {
        val clock = FakeClock(now = { 1_000_000L })
        val westStop = NetworkViewportTransitEntry(
            location = TransitLocation(
                "HSL:west",
                "West Stop",
                GeoPoint(60.170, 24.910),
                TransitLocationKind.STOP,
                setOf(TransitMode.TRAM),
            ),
        )
        val eastStop = NetworkViewportTransitEntry(
            location = TransitLocation(
                "HSL:east",
                "East Stop",
                GeoPoint(60.170, 24.945),
                TransitLocationKind.STOP,
                setOf(TransitMode.TRAM),
            ),
        )
        val remote = RecordingViewportRemoteSource { queried ->
            val entries = listOf(westStop, eastStop).filter { queried.contains(it.location.position) }
            NetworkViewportTransitData(entries)
        }
        val repo = createRepository(remote, clock)

        // Tile covering westStop (lon 24.90..24.93)
        val westBounds = GeoBounds(south = 60.168, west = 24.905, north = 60.174, east = 24.925)
        assertEquals(listOf("HSL:west"), repo.getTransitInBounds(westBounds).getOrThrow().items.map { it.location.id })
        assertEquals(1, remote.requestedBounds.size)

        // Pan east so viewport spans both the cached west tile and the uncached east tile (lon 24.93..24.96).
        val wideBounds = GeoBounds(south = 60.168, west = 24.905, north = 60.174, east = 24.955)
        val merged = repo.getTransitInBounds(wideBounds).getOrThrow()
        assertEquals(setOf("HSL:west", "HSL:east"), merged.items.map { it.location.id }.toSet())
        assertEquals(2, remote.requestedBounds.size)
        // Second remote query only covered the uncached east tile, not the already-fresh west tile.
        assertTrue(remote.requestedBounds[1].west >= 24.93 - 1e-6)
    }

    @Test
    fun staleTileServesOfflineFallbackOnTransportFailure() = runTest {
        var nowMillis = 1_000_000L
        val clock = FakeClock(now = { nowMillis })
        var failNext = false
        val remote = RecordingViewportRemoteSource { _ ->
            if (failNext) throw NetworkFailure.Transport(IOException("offline"))
            NetworkViewportTransitData(
                listOf(
                    NetworkViewportTransitEntry(
                        location = TransitLocation(
                            "HSL:cached",
                            "Cached Stop",
                            GeoPoint(60.171, 24.941),
                            TransitLocationKind.STOP,
                            setOf(TransitMode.TRAM),
                        ),
                    ),
                ),
            )
        }
        val repo = createRepository(remote, clock)
        val bounds = GeoBounds(south = 60.168, west = 24.935, north = 60.174, east = 24.946)
        repo.getTransitInBounds(bounds).getOrThrow()

        // Advance past 15-minute fresh TTL (still within 24-hour stale retention).
        nowMillis += 20L * 60L * 1_000L
        failNext = true

        val fallback = repo.getTransitInBounds(bounds).getOrThrow()
        assertTrue(fallback.isOfflineFallback)
        assertEquals(listOf("HSL:cached"), fallback.items.map { it.location.id })
    }

    @Test
    fun keylessConfigurationFailureFallsBackToBundledStopsInBounds() = runTest {
        val remote = RecordingViewportRemoteSource { _ -> throw NetworkFailure.Configuration() }
        val repo = createRepository(remote, FakeClock(now = { 1_000_000L }))
        val centralHelsinki = GeoBounds(south = 60.160, west = 24.925, north = 60.180, east = 24.955)

        val result = repo.getTransitInBounds(centralHelsinki).getOrThrow()

        assertTrue(result.isOfflineFallback)
        assertTrue(result.items.isNotEmpty())
        assertTrue(result.items.all { centralHelsinki.contains(it.location.position) })
    }

    @Test
    fun transportFailureOutsideBundledCoverageReturnsConnectionFailure() = runTest {
        val remote = RecordingViewportRemoteSource { _ -> throw NetworkFailure.Transport(IOException("offline")) }
        val repo = createRepository(remote, FakeClock(now = { 1_000_000L }))
        val distantEspoo = GeoBounds(south = 60.35, west = 24.40, north = 60.37, east = 24.44)

        val failure = repo.getTransitInBounds(distantEspoo).exceptionOrNull()

        assertTrue("Expected Connection failure, got $failure", failure is NearbyTransitFailure.Connection)
    }

    @Test
    fun oversizedZoomedOutViewportIsClampedBeforeQueryingRemote() = runTest {
        val remote = RecordingViewportRemoteSource { _ -> NetworkViewportTransitData(emptyList()) }
        val repo = createRepository(remote, FakeClock(now = { 1_000_000L }))
        val hugeBounds = GeoBounds(south = 59.5, west = 23.0, north = 61.0, east = 26.5)

        repo.getTransitInBounds(hugeBounds).getOrThrow()

        val queried = remote.requestedBounds.single()
        assertTrue(queried.latitudeSpan <= MAX_VIEWPORT_LAT_SPAN_DEGREES + VIEWPORT_TILE_LAT_DEGREES * 2 + 1e-6)
        assertTrue(queried.longitudeSpan <= MAX_VIEWPORT_LON_SPAN_DEGREES + VIEWPORT_TILE_LON_DEGREES * 2 + 1e-6)
    }

    private fun createRepository(
        remoteSource: NearbyTransitRemoteSource,
        clock: FakeClock,
    ) = DefaultNearbyTransitRepository(
        remoteSource = remoteSource,
        apiCache = database.nearbyTransit,
        viewportApiCache = database.viewportTransit,
        bundledAssetSource = bundledAssetSource,
        clock = clock,
        diagnostics = FakeDiagnostics(),
        dispatcher = Dispatchers.Unconfined,
    )
}

private class RecordingViewportRemoteSource(
    private val handler: suspend (GeoBounds) -> NetworkViewportTransitData,
) : NearbyTransitRemoteSource {
    val requestedBounds = mutableListOf<GeoBounds>()

    override suspend fun getNearbyTransit(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int,
    ): NetworkNearbyTransitData = NetworkNearbyTransitData(emptyList())

    override suspend fun getViewportTransit(bounds: GeoBounds): NetworkViewportTransitData {
        requestedBounds += bounds
        return handler(bounds)
    }
}
