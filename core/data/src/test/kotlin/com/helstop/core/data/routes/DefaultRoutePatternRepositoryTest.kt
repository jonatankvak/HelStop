package com.helstop.core.data.routes

import com.helstop.core.database.InMemoryDatabaseRule
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.network.NetworkFailure
import com.helstop.core.network.routes.NetworkPatternStop
import com.helstop.core.network.routes.NetworkRoutePattern
import com.helstop.core.network.routes.RoutePatternRemoteSource
import com.helstop.core.testing.fakes.FakeClock
import com.helstop.core.testing.fakes.FakeDiagnostics
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DefaultRoutePatternRepositoryTest {
    @get:Rule
    val database = InMemoryDatabaseRule(queryDispatcher = Dispatchers.Unconfined)

    @Test
    fun batchesMissingRoutesAppliesStationGroupingAndServesFreshCache() = runTest {
        val clock = FakeClock(now = { 10_000_000L })
        val station = TransitLocation(
            id = "HSL:station",
            name = "Kamppi",
            position = GeoPoint(60.1689, 24.9317),
            kind = TransitLocationKind.STATION,
            modes = setOf(TransitMode.METRO),
        )
        val remote = RecordingRoutePatternRemoteSource(
            byRoute = mapOf(
                "HSL:1007" to listOf(
                    NetworkRoutePattern(
                        code = "HSL:1007:0:01",
                        route = RouteSummary("HSL:1007", "7", mode = TransitMode.TRAM, gtfsRouteType = 0),
                        directionId = 0,
                        headsign = "Meilahti",
                        geometry = listOf(GeoPoint(60.1689, 24.9317), GeoPoint(60.1712, 24.9414)),
                        stops = listOf(
                            // Two consecutive platforms under the same parent Station collapse into one Station.
                            NetworkPatternStop(
                                location = TransitLocation(
                                    "HSL:p1",
                                    "Kamppi 1",
                                    GeoPoint(60.1689, 24.9317),
                                    TransitLocationKind.STOP,
                                    setOf(TransitMode.TRAM),
                                ),
                                parentStation = station,
                            ),
                            NetworkPatternStop(
                                location = TransitLocation(
                                    "HSL:p2",
                                    "Kamppi 2",
                                    GeoPoint(60.1690, 24.9318),
                                    TransitLocationKind.STOP,
                                    setOf(TransitMode.BUS),
                                ),
                                parentStation = station,
                            ),
                            NetworkPatternStop(
                                location = TransitLocation(
                                    "HSL:lasipalatsi",
                                    "Lasipalatsi",
                                    GeoPoint(60.1704, 24.9369),
                                    TransitLocationKind.STOP,
                                    setOf(TransitMode.TRAM),
                                ),
                                parentStation = null,
                            ),
                        ),
                    ),
                ),
                "HSL:1004" to listOf(
                    NetworkRoutePattern(
                        code = "HSL:1004:0:01",
                        route = RouteSummary("HSL:1004", "4", mode = TransitMode.TRAM, gtfsRouteType = 0),
                        directionId = 0,
                        headsign = "Munkkiniemi",
                        geometry = listOf(GeoPoint(60.1704, 24.9369)),
                        stops = emptyList(),
                    ),
                ),
            ),
        )
        val repo = DefaultRoutePatternRepository(
            remoteSource = remote,
            apiCache = database.routePatterns,
            clock = clock,
            diagnostics = FakeDiagnostics(),
            dispatcher = Dispatchers.Unconfined,
        )

        val first = repo.getRoutePatterns(setOf("HSL:1007")).getOrThrow()
        assertEquals(listOf(setOf("HSL:1007")), remote.batchRequests)
        val tram7 = first.getValue("HSL:1007").single()
        assertEquals(listOf("HSL:station", "HSL:lasipalatsi"), tram7.stops.map { it.id })
        assertEquals(setOf(TransitMode.METRO, TransitMode.TRAM, TransitMode.BUS), tram7.stops.first().modes)

        // Requesting HSL:1007 + HSL:1004 only fetches missing HSL:1004 from remote.
        val second = repo.getRoutePatterns(setOf("HSL:1007", "HSL:1004")).getOrThrow()
        assertEquals(setOf("HSL:1007", "HSL:1004"), second.keys)
        assertEquals(listOf(setOf("HSL:1007"), setOf("HSL:1004")), remote.batchRequests)

        // Direct getRoutePattern hits the same Room cache with zero extra network calls.
        val cachedSingle = repo.getRoutePattern("HSL:1007:0:01").getOrThrow()
        assertEquals(tram7, cachedSingle)
        assertTrue(remote.singleRequests.isEmpty())
    }

    @Test
    fun stalePatternCacheServesFallbackOnTransportError() = runTest {
        var nowMillis = 10_000_000L
        val clock = FakeClock(now = { nowMillis })
        val remote = RecordingRoutePatternRemoteSource(
            byCode = mapOf(
                "HSL:31M1:0:01" to NetworkRoutePattern(
                    code = "HSL:31M1:0:01",
                    route = RouteSummary("HSL:31M1", "M1", mode = TransitMode.METRO, gtfsRouteType = 1),
                    directionId = 0,
                    headsign = "Vuosaari",
                    geometry = listOf(GeoPoint(60.17, 24.94)),
                    stops = emptyList(),
                ),
            ),
        )
        val repo = DefaultRoutePatternRepository(
            remoteSource = remote,
            apiCache = database.routePatterns,
            clock = clock,
            diagnostics = FakeDiagnostics(),
            dispatcher = Dispatchers.Unconfined,
        )

        val initial = repo.getRoutePattern("HSL:31M1:0:01").getOrThrow()
        assertEquals("HSL:31M1:0:01", initial?.code)

        // Advance past 24h fresh TTL (within 30d stale window) and fail network.
        nowMillis += ROUTE_PATTERN_FRESH_TTL_MILLIS + 60_000L
        remote.failure = NetworkFailure.Transport(IOException("offline"))

        val fallback = repo.getRoutePattern("HSL:31M1:0:01").getOrThrow()
        assertEquals(initial, fallback)
    }

    @Test
    fun mapsFailureWithoutCachedData() = runTest {
        val remote = RecordingRoutePatternRemoteSource().apply {
            failure = NetworkFailure.Transport(IOException("offline"))
        }
        val repo = DefaultRoutePatternRepository(
            remoteSource = remote,
            apiCache = database.routePatterns,
            clock = FakeClock(now = { 10_000_000L }),
            diagnostics = FakeDiagnostics(),
            dispatcher = Dispatchers.Unconfined,
        )

        val error = repo.getRoutePattern("HSL:missing").exceptionOrNull()
        assertTrue("Expected Connection failure, got $error", error is RoutePatternFailure.Connection)
    }
}

private class RecordingRoutePatternRemoteSource(
    private val byRoute: Map<String, List<NetworkRoutePattern>> = emptyMap(),
    private val byCode: Map<String, NetworkRoutePattern> = emptyMap(),
) : RoutePatternRemoteSource {
    val batchRequests = mutableListOf<Set<String>>()
    val singleRequests = mutableListOf<String>()
    var failure: Throwable? = null

    override suspend fun getRoutePatterns(routeIds: Set<String>): List<NetworkRoutePattern> {
        batchRequests += routeIds
        failure?.let { throw it }
        return routeIds.flatMap { byRoute[it].orEmpty() }
    }

    override suspend fun getRoutePattern(patternCode: String): NetworkRoutePattern? {
        singleRequests += patternCode
        failure?.let { throw it }
        return byCode[patternCode]
    }
}
