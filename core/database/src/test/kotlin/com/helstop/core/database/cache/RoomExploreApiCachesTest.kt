package com.helstop.core.database.cache

import com.helstop.core.database.InMemoryDatabaseRule
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.HSL_TRUNK_BUS_GTFS_TYPE
import com.helstop.core.model.RoutePattern
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.ServingPatternSummary
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.model.ViewportTransitItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RoomExploreApiCachesTest {
    @get:Rule
    val database = InMemoryDatabaseRule()

    @Test
    fun viewportTileCacheRoundTripsItemsServingPatternsEvictsExpiredAndTrimsLru() = runTest {
        val key1 = ViewportTransitTileKey(tileLat = 4011, tileLon = 831)
        val key2 = ViewportTransitTileKey(tileLat = 4012, tileLon = 831)
        val key3 = ViewportTransitTileKey(tileLat = 4013, tileLon = 831)
        val item = ViewportTransitItem(
            location = TransitLocation(
                id = "HSL:1000103",
                name = "Rautatientori",
                position = GeoPoint(60.1712, 24.9414),
                kind = TransitLocationKind.STATION,
                modes = setOf(TransitMode.METRO, TransitMode.TRAM),
            ),
            servingPatterns = listOf(
                ServingPatternSummary(
                    code = "HSL:1500:0:01",
                    route = RouteSummary(
                        id = "HSL:1500",
                        shortName = "500",
                        longName = "Munkkivuori-Itäkeskus",
                        mode = TransitMode.BUS,
                        gtfsRouteType = HSL_TRUNK_BUS_GTFS_TYPE,
                    ),
                    directionId = 0,
                    headsign = "Itäkeskus",
                ),
            ),
        )
        val tile1 = CachedViewportTransitTile(key1, fetchedAtEpochMillis = 1_000L, items = listOf(item))
        val tile2 = CachedViewportTransitTile(key2, fetchedAtEpochMillis = 2_000L, items = emptyList())
        val tile3 = CachedViewportTransitTile(key3, fetchedAtEpochMillis = 3_000L, items = emptyList())

        database.viewportTransit.putTiles(listOf(tile1, tile2), minFetchedAtEpochMillis = 0L, maxTiles = 2)
        // Touch tile1 so tile2 becomes least recently used.
        val read = database.viewportTransit.getTiles(
            keys = setOf(key1),
            minFetchedAtEpochMillis = 0L,
            accessedAtEpochMillis = 5_000L,
        )
        assertEquals(mapOf(key1 to tile1), read)

        // Adding tile3 with maxTiles = 2 evicts tile2 and keeps tile1 + tile3.
        database.viewportTransit.putTiles(listOf(tile3), minFetchedAtEpochMillis = 0L, maxTiles = 2)
        val afterTrim = database.viewportTransit.getTiles(
            keys = setOf(key1, key2, key3),
            minFetchedAtEpochMillis = 0L,
            accessedAtEpochMillis = 6_000L,
        )
        assertEquals(setOf(key1, key3), afterTrim.keys)

        // Expired tiles are evicted on read.
        val afterExpiry = database.viewportTransit.getTiles(
            keys = setOf(key1, key3),
            minFetchedAtEpochMillis = 2_500L,
            accessedAtEpochMillis = 7_000L,
        )
        assertEquals(setOf(key3), afterExpiry.keys)
    }

    @Test
    fun routePatternCacheRoundTripsGeometryStopsAndTrimsLru() = runTest {
        val stop = TransitLocation(
            id = "HSL:1020444",
            name = "Lasipalatsi",
            position = GeoPoint(60.1704, 24.9369),
            kind = TransitLocationKind.STOP,
            modes = setOf(TransitMode.TRAM),
        )
        val pattern1 = CachedRoutePattern(
            pattern = RoutePattern(
                code = "HSL:1007:0:01",
                route = RouteSummary("HSL:1007", "7", "Länsiterminaali-Meilahti", TransitMode.TRAM, 0),
                directionId = 0,
                headsign = "Meilahti",
                geometry = listOf(GeoPoint(60.1704, 24.9369), GeoPoint(60.1800, 24.9200)),
                stops = listOf(stop),
            ),
            fetchedAtEpochMillis = 1_000L,
        )
        val pattern2 = CachedRoutePattern(
            pattern = RoutePattern(
                code = "HSL:1004:0:01",
                route = RouteSummary("HSL:1004", "4", null, TransitMode.TRAM, 0),
                directionId = 0,
                headsign = "Munkkiniemi",
                geometry = listOf(GeoPoint(60.17, 24.94)),
                stops = emptyList(),
            ),
            fetchedAtEpochMillis = 2_000L,
        )
        val pattern3 = CachedRoutePattern(
            pattern = RoutePattern(
                code = "HSL:31M1:0:01",
                route = RouteSummary("HSL:31M1", "M1", null, TransitMode.METRO, 1),
                directionId = 0,
                headsign = "Vuosaari",
                geometry = emptyList(),
                stops = emptyList(),
            ),
            fetchedAtEpochMillis = 3_000L,
        )

        database.routePatterns.replaceRoutes(
            routeIds = setOf("HSL:1007", "HSL:1004"),
            patterns = listOf(pattern1, pattern2),
            fetchedAtEpochMillis = 2_000L,
            minFetchedAtEpochMillis = 0L,
            maxPatterns = 2,
        )
        // Touch pattern1 via getPattern so pattern2 becomes LRU.
        assertEquals(
            pattern1,
            database.routePatterns.getPattern(
                "HSL:1007:0:01",
                minFetchedAtEpochMillis = 0L,
                accessedAtEpochMillis = 5_000L,
            ),
        )

        database.routePatterns.replaceRoutes(
            routeIds = setOf("HSL:31M1"),
            patterns = listOf(pattern3),
            fetchedAtEpochMillis = 3_000L,
            minFetchedAtEpochMillis = 0L,
            maxPatterns = 2,
        )
        val byRoute = database.routePatterns.getCompleteRoutes(
            routeIds = setOf("HSL:1007", "HSL:1004", "HSL:31M1"),
            minFetchedAtEpochMillis = 0L,
            accessedAtEpochMillis = 6_000L,
        )
        assertEquals(setOf("HSL:1007", "HSL:31M1"), byRoute.keys)
        assertEquals(listOf(pattern1), byRoute["HSL:1007"]?.patterns)

        // Single-pattern write does NOT mark its route as complete.
        database.routePatterns.putPatterns(listOf(pattern2), minFetchedAtEpochMillis = 0L, maxPatterns = 3)
        val partialCheck = database.routePatterns.getCompleteRoutes(
            routeIds = setOf("HSL:1004"),
            minFetchedAtEpochMillis = 0L,
            accessedAtEpochMillis = 6_500L,
        )
        assertTrue(partialCheck.isEmpty())

        // Expired entries (fetchedAt < 2_500L) are evicted on read, leaving only pattern3.
        assertNull(
            database.routePatterns.getPattern(
                patternCode = "HSL:1007:0:01",
                minFetchedAtEpochMillis = 2_500L,
                accessedAtEpochMillis = 7_000L,
            ),
        )
        assertEquals(1, database.rows("route_pattern_cache").size)
    }
}
