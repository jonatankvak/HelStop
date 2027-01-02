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

    @Test
    fun singlePatternLookupDoesNotPoisonSubsequentRouteBatchLookup() = runTest {
        val dir0 = NetworkRoutePattern(
            code = "HSL:1007:0:01",
            route = RouteSummary("HSL:1007", "7", mode = TransitMode.TRAM, gtfsRouteType = 0),
            directionId = 0,
            headsign = "Meilahti",
            geometry = listOf(GeoPoint(60.17, 24.94)),
            stops = emptyList(),
        )
        val dir1 = dir0.copy(code = "HSL:1007:1:01", directionId = 1, headsign = "Länsiterminaali")
        val remote = RecordingRoutePatternRemoteSource(
            byRoute = mapOf("HSL:1007" to listOf(dir0, dir1)),
            byCode = mapOf(dir0.code to dir0),
        )
        val repo = DefaultRoutePatternRepository(
            remoteSource = remote,
            apiCache = database.routePatterns,
            clock = FakeClock(now = { 10_000_000L }),
            diagnostics = FakeDiagnostics(),
            dispatcher = Dispatchers.Unconfined,
        )

        // Single pattern lookup caches only dir0.
        assertEquals(dir0.code, repo.getRoutePattern(dir0.code).getOrThrow()?.code)

        // Subsequent batch route lookup must NOT treat dir0 as a complete route hit; it must fetch both directions.
        val all = repo.getRoutePatterns(setOf("HSL:1007")).getOrThrow().getValue("HSL:1007")
        assertEquals(setOf(dir0.code, dir1.code), all.map { it.code }.toSet())
        assertEquals(listOf(setOf("HSL:1007")), remote.batchRequests)
    }

    @Test
    fun partialLruEvictionInvalidatesRouteCompletenessAndTriggersRefetch() = runTest {
        val dir0 = NetworkRoutePattern(
            code = "HSL:1007:0:01",
            route = RouteSummary("HSL:1007", "7", mode = TransitMode.TRAM, gtfsRouteType = 0),
            directionId = 0,
            headsign = "Meilahti",
            geometry = listOf(GeoPoint(60.17, 24.94)),
            stops = emptyList(),
        )
        val dir1 = dir0.copy(code = "HSL:1007:1:01", directionId = 1, headsign = "Länsiterminaali")
        val remote = RecordingRoutePatternRemoteSource(
            byRoute = mapOf("HSL:1007" to listOf(dir0, dir1)),
        )
        val repo = DefaultRoutePatternRepository(
            remoteSource = remote,
            apiCache = database.routePatterns,
            clock = FakeClock(now = { 10_000_000L }),
            diagnostics = FakeDiagnostics(),
            dispatcher = Dispatchers.Unconfined,
        )

        repo.getRoutePatterns(setOf("HSL:1007")).getOrThrow()
        assertEquals(1, remote.batchRequests.size)

        // Simulate LRU eviction of one direction row from route_pattern_cache.
        database.execute("DELETE FROM route_pattern_cache WHERE patternCode = 'HSL:1007:1:01'")

        val reloaded = repo.getRoutePatterns(setOf("HSL:1007")).getOrThrow().getValue("HSL:1007")
        assertEquals(2, remote.batchRequests.size)
        assertEquals(setOf(dir0.code, dir1.code), reloaded.map { it.code }.toSet())
    }

    @Test
    fun forceRefreshRemovesRetiredPatternsForRoute() = runTest {
        val oldDir = NetworkRoutePattern(
            code = "HSL:1007:0:OLD",
            route = RouteSummary("HSL:1007", "7", mode = TransitMode.TRAM, gtfsRouteType = 0),
            directionId = 0,
            headsign = "Old Terminus",
            geometry = listOf(GeoPoint(60.17, 24.94)),
            stops = emptyList(),
        )
        val newDir = oldDir.copy(code = "HSL:1007:0:NEW", headsign = "New Terminus")
        val byRoute = mutableMapOf("HSL:1007" to listOf(oldDir))
        val remote = RecordingRoutePatternRemoteSource(byRoute = byRoute)
        val repo = DefaultRoutePatternRepository(
            remoteSource = remote,
            apiCache = database.routePatterns,
            clock = FakeClock(now = { 10_000_000L }),
            diagnostics = FakeDiagnostics(),
            dispatcher = Dispatchers.Unconfined,
        )

        assertEquals(
            listOf("HSL:1007:0:OLD"),
            repo.getRoutePatterns(setOf("HSL:1007")).getOrThrow()["HSL:1007"]?.map {
                it.code
            },
        )

        // Digitransit retires OLD and serves only NEW; forceRefresh must delete OLD from Room.
        byRoute["HSL:1007"] = listOf(newDir)
        val refreshed = repo.getRoutePatterns(setOf("HSL:1007"), forceRefresh = true).getOrThrow()
        assertEquals(listOf("HSL:1007:0:NEW"), refreshed["HSL:1007"]?.map { it.code })
        assertEquals(1, database.rows("route_pattern_cache").size)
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
