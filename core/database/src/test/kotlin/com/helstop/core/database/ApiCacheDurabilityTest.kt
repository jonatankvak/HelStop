package com.helstop.core.database

import com.helstop.core.database.cache.CachedNearbyTransitBucket
import com.helstop.core.database.cache.CachedRoutePattern
import com.helstop.core.database.cache.CachedViewportTransitTile
import com.helstop.core.database.cache.NearbyTransitCacheKey
import com.helstop.core.database.cache.ViewportTransitTileKey
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.Journey
import com.helstop.core.model.JourneyPathPoint
import com.helstop.core.model.JourneySource
import com.helstop.core.model.JourneyVisitedStop
import com.helstop.core.model.ModeStopCatalog
import com.helstop.core.model.ModeStopCatalogSource
import com.helstop.core.model.NearbyTransitItem
import com.helstop.core.model.RoutePattern
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.TrackedMode
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.model.ViewportTransitItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** The two kinds of storage in ADR-0003 share one database, but not their fate. */
class ApiCacheDurabilityTest {
    @get:Rule
    val database = InMemoryDatabaseRule()

    private val kamppi = TransitLocation(
        id = "HSL:1000102",
        name = "Kamppi",
        position = GeoPoint(60.1689, 24.9317),
        kind = TransitLocationKind.STATION,
        modes = setOf(TransitMode.METRO),
    )
    private val catalog = ModeStopCatalog(TrackedMode.METRO, listOf(kamppi), 1_000L, ModeStopCatalogSource.REMOTE)
    private val bucket = CachedNearbyTransitBucket(
        key = NearbyTransitCacheKey(bucketLatE4 = 601_700, bucketLonE4 = 249_380, radiusMeters = 800),
        fetchedAtEpochMillis = 1_000L,
        items = listOf(NearbyTransitItem(kamppi, walkingDistanceMeters = 90)),
    )
    private val viewportTile = CachedViewportTransitTile(
        key = ViewportTransitTileKey(tileLat = 4011, tileLon = 831),
        fetchedAtEpochMillis = 1_000L,
        items = listOf(ViewportTransitItem(kamppi)),
    )
    private val routePattern = CachedRoutePattern(
        pattern = RoutePattern(
            code = "HSL:31M1:0:01",
            route = RouteSummary("HSL:31M1", "M1", mode = TransitMode.METRO, gtfsRouteType = 1),
            directionId = 0,
            headsign = "Vuosaari",
            geometry = listOf(kamppi.position),
            stops = listOf(kamppi),
        ),
        fetchedAtEpochMillis = 1_000L,
    )
    private val journey = Journey(
        id = "journey-1",
        title = "To Kamppi",
        source = JourneySource.LIVE_GPS,
        startedAtEpochMillis = 1_000L,
        finishedAtEpochMillis = 2_000L,
        visitedStops = listOf(
            JourneyVisitedStop(kamppi.id, kamppi.name, kamppi.position, kamppi.kind, kamppi.modes, 1_500L),
        ),
        path = listOf(JourneyPathPoint(kamppi.position, 1_000L)),
    )

    @Test
    fun emptyingTheApiCachesKeepsJourneys() = runTest {
        saveEverything()

        database.modeStopCatalogs.replaceModeStopCatalog(catalog.copy(locations = emptyList()))
        assertNull(database.nearbyTransit.getBucket(bucket.key, Long.MAX_VALUE, accessedAtEpochMillis = 2_000L))
        assertEquals(
            emptyMap<ViewportTransitTileKey, CachedViewportTransitTile>(),
            database.viewportTransit.getTiles(setOf(viewportTile.key), Long.MAX_VALUE, accessedAtEpochMillis = 2_000L),
        )
        assertNull(
            database.routePatterns.getPattern(
                routePattern.pattern.code,
                Long.MAX_VALUE,
                accessedAtEpochMillis = 2_000L,
            ),
        )

        assertEquals(0, database.rows("mode_stop_catalog_locations").size)
        assertEquals(0, database.rows("nearby_transit_cache_buckets").size)
        assertEquals(0, database.rows("nearby_transit_cache_items").size)
        assertEquals(0, database.rows("viewport_transit_cache_tiles").size)
        assertEquals(0, database.rows("viewport_transit_cache_items").size)
        assertEquals(0, database.rows("route_pattern_cache").size)
        assertEquals(0, database.rows("route_pattern_route_fetches").size)
        assertEquals(listOf(journey), database.journeys.getJourneys())
    }

    @Test
    fun resettingJourneysKeepsTheApiCaches() = runTest {
        saveEverything()

        database.journeys.resetAllJourneys()

        assertEquals(listOf(kamppi), database.modeStopCatalogs.getModeStopCatalog(TrackedMode.METRO)?.locations)
        assertEquals(bucket, database.nearbyTransit.getBucket(bucket.key, 0L, accessedAtEpochMillis = 2_000L))
        assertEquals(
            mapOf(viewportTile.key to viewportTile),
            database.viewportTransit.getTiles(setOf(viewportTile.key), 0L, accessedAtEpochMillis = 2_000L),
        )
        assertEquals(
            routePattern,
            database.routePatterns.getPattern(routePattern.pattern.code, 0L, accessedAtEpochMillis = 2_000L),
        )
    }

    private suspend fun saveEverything() {
        database.journeys.saveAcceptedJourney(journey)
        database.modeStopCatalogs.replaceModeStopCatalog(catalog)
        database.nearbyTransit.putBucket(bucket, minFetchedAtEpochMillis = 0L, maxBuckets = 25)
        database.viewportTransit.putTiles(listOf(viewportTile), minFetchedAtEpochMillis = 0L, maxTiles = 64)
        database.routePatterns.replaceRoutes(
            routeIds = setOf(routePattern.pattern.route.id),
            patterns = listOf(routePattern),
            fetchedAtEpochMillis = routePattern.fetchedAtEpochMillis,
            minFetchedAtEpochMillis = 0L,
            maxPatterns = 300,
        )
    }
}
