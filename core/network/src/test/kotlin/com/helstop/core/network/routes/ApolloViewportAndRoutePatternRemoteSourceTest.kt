@file:OptIn(com.apollographql.apollo.annotations.ApolloExperimental::class)

package com.helstop.core.network.routes

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.apollographql.apollo.testing.QueueTestNetworkTransport
import com.apollographql.apollo.testing.enqueueTestResponse
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.network.NetworkFailure
import com.helstop.core.network.digitransit.generated.RoutePatternByCodeQuery
import com.helstop.core.network.digitransit.generated.RoutePatternsByRouteIdsQuery
import com.helstop.core.network.digitransit.generated.ViewportStopsQuery
import com.helstop.core.network.digitransit.generated.fragment.PatternDetailFields
import com.helstop.core.network.digitransit.generated.fragment.PatternStopFields
import com.helstop.core.network.digitransit.generated.fragment.RouteSummaryFields
import com.helstop.core.network.digitransit.generated.type.LocationType
import com.helstop.core.network.digitransit.generated.type.TransitMode as GraphQlTransitMode
import com.helstop.core.network.nearby.ApolloNearbyTransitRemoteSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApolloViewportAndRoutePatternRemoteSourceTest {
    @Test
    fun viewportStopsMapsRoutesPatternsParentStationAndSkipsEntrances() = runTest {
        val client = testClient()
        val bounds = GeoBounds(south = 60.16, west = 24.92, north = 60.18, east = 24.96)
        val operation = ViewportStopsQuery(
            minLat = bounds.south,
            minLon = bounds.west,
            maxLat = bounds.north,
            maxLon = bounds.east,
        )
        client.enqueueTestResponse(
            operation,
            ViewportStopsQuery.Data(
                stopsByBbox = listOf(
                    ViewportStopsQuery.StopsByBbox(
                        gtfsId = "HSL:1020601",
                        name = "Rautatientori",
                        lat = 60.1712,
                        lon = 24.9414,
                        locationType = LocationType.STOP,
                        routes = listOf(ViewportStopsQuery.Route(GraphQlTransitMode.SUBWAY)),
                        patterns = listOf(
                            ViewportStopsQuery.Pattern(
                                code = "HSL:31M1:0:01",
                                directionId = 0,
                                headsign = "Vuosaari",
                                route = ViewportStopsQuery.Route1(
                                    gtfsId = "HSL:31M1",
                                    shortName = "M1",
                                    longName = "Kivenlahti-Vuosaari",
                                    mode = GraphQlTransitMode.SUBWAY,
                                    type = 1,
                                ),
                            ),
                        ),
                        parentStation = ViewportStopsQuery.ParentStation(
                            gtfsId = "HSL:1000103",
                            name = "Rautatientori",
                            lat = 60.1712,
                            lon = 24.9414,
                            locationType = LocationType.STATION,
                            routes = listOf(ViewportStopsQuery.Route2(GraphQlTransitMode.SUBWAY)),
                        ),
                    ),
                    // Entrances are filtered out without marking the response uncacheable.
                    ViewportStopsQuery.StopsByBbox(
                        gtfsId = "HSL:entrance-1",
                        name = "Entrance A",
                        lat = 60.1710,
                        lon = 24.9410,
                        locationType = LocationType.ENTRANCE,
                        routes = emptyList(),
                        patterns = emptyList(),
                        parentStation = null,
                    ),
                ),
            ),
        )
        val remoteSource = ApolloNearbyTransitRemoteSource(client, "test-key")

        val result = remoteSource.getViewportTransit(bounds)

        assertTrue(result.cacheable)
        val entry = result.entries.single()
        assertEquals("HSL:1020601", entry.location.id)
        assertEquals("HSL:1000103", entry.parentStation?.id)
        assertEquals(TransitLocationKind.STATION, entry.parentStation?.kind)
        val pattern = entry.servingPatterns.single()
        assertEquals("HSL:31M1:0:01", pattern.code)
        assertEquals("M1", pattern.route.shortName)
        assertEquals(TransitMode.METRO, pattern.route.mode)
        assertEquals("Vuosaari", pattern.headsign)
        assertEquals(0, pattern.directionId)
    }

    @Test
    fun routePatternsByRouteIdsDecodesGeometryAndStops() = runTest {
        val client = testClient()
        val operation = RoutePatternsByRouteIdsQuery(routeIds = Optional.present(listOf("HSL:1007")))
        client.enqueueTestResponse(
            operation,
            RoutePatternsByRouteIdsQuery.Data(
                routes = listOf(
                    RoutePatternsByRouteIdsQuery.Route(
                        __typename = "Route",
                        routeSummaryFields = RouteSummaryFields(
                            gtfsId = "HSL:1007",
                            shortName = "7",
                            longName = "Länsiterminaali-Meilahti",
                            mode = GraphQlTransitMode.TRAM,
                            type = 0,
                        ),
                        patterns = listOf(
                            RoutePatternsByRouteIdsQuery.Pattern(
                                __typename = "Pattern",
                                patternDetailFields = PatternDetailFields(
                                    code = "HSL:1007:0:01",
                                    directionId = 0,
                                    headsign = "Meilahti",
                                    patternGeometry = PatternDetailFields.PatternGeometry(
                                        length = 3,
                                        points = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
                                    ),
                                    stops = listOf(
                                        PatternDetailFields.Stop(
                                            __typename = "Stop",
                                            patternStopFields = PatternStopFields(
                                                gtfsId = "HSL:1020444",
                                                name = "Lasipalatsi",
                                                lat = 60.1704,
                                                lon = 24.9369,
                                                locationType = LocationType.STOP,
                                                routes = listOf(PatternStopFields.Route(GraphQlTransitMode.TRAM)),
                                                parentStation = null,
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val remoteSource = ApolloRoutePatternRemoteSource(client, "test-key")

        val patterns = remoteSource.getRoutePatterns(setOf("HSL:1007"))

        val pattern = patterns.single()
        assertEquals("HSL:1007:0:01", pattern.code)
        assertEquals("7", pattern.route.shortName)
        assertEquals(TransitMode.TRAM, pattern.route.mode)
        assertEquals(3, pattern.geometry.size)
        assertEquals("HSL:1020444", pattern.stops.single().location.id)
    }

    @Test
    fun routePatternsBatchIsolatesMalformedPolylineAndReturnsValidPatterns() = runTest {
        val client = testClient()
        val operation = RoutePatternsByRouteIdsQuery(routeIds = Optional.present(listOf("HSL:1004", "HSL:1007")))
        client.enqueueTestResponse(
            operation,
            RoutePatternsByRouteIdsQuery.Data(
                routes = listOf(
                    RoutePatternsByRouteIdsQuery.Route(
                        __typename = "Route",
                        routeSummaryFields = RouteSummaryFields("HSL:1004", "4", null, GraphQlTransitMode.TRAM, 0),
                        patterns = listOf(
                            RoutePatternsByRouteIdsQuery.Pattern(
                                __typename = "Pattern",
                                patternDetailFields = PatternDetailFields(
                                    code = "HSL:1004:0:01",
                                    directionId = 0,
                                    headsign = "Munkkiniemi",
                                    // Truncated / malformed polyline.
                                    patternGeometry = PatternDetailFields.PatternGeometry(length = 1, points = "_p~iF"),
                                    stops = emptyList(),
                                ),
                            ),
                        ),
                    ),
                    RoutePatternsByRouteIdsQuery.Route(
                        __typename = "Route",
                        routeSummaryFields = RouteSummaryFields("HSL:1007", "7", null, GraphQlTransitMode.TRAM, 0),
                        patterns = listOf(
                            RoutePatternsByRouteIdsQuery.Pattern(
                                __typename = "Pattern",
                                patternDetailFields = PatternDetailFields(
                                    code = "HSL:1007:0:01",
                                    directionId = 0,
                                    headsign = "Meilahti",
                                    patternGeometry = PatternDetailFields.PatternGeometry(
                                        length = 3,
                                        points = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
                                    ),
                                    stops = emptyList(),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val remoteSource = ApolloRoutePatternRemoteSource(client, "test-key")

        val patterns = remoteSource.getRoutePatterns(setOf("HSL:1004", "HSL:1007"))

        assertEquals(listOf("HSL:1007:0:01"), patterns.map { it.code })
    }

    @Test
    fun routePatternByCodeMapsSinglePattern() = runTest {
        val client = testClient()
        val operation = RoutePatternByCodeQuery(patternCode = "HSL:1500:0:01")
        client.enqueueTestResponse(
            operation,
            RoutePatternByCodeQuery.Data(
                pattern = RoutePatternByCodeQuery.Pattern(
                    __typename = "Pattern",
                    patternDetailFields = PatternDetailFields(
                        code = "HSL:1500:0:01",
                        directionId = 0,
                        headsign = "Itäkeskus",
                        patternGeometry = PatternDetailFields.PatternGeometry(
                            length = 3,
                            points = "_p~iF~ps|U_ulLnnqC_mqNvxq`@",
                        ),
                        stops = emptyList(),
                    ),
                    route = RoutePatternByCodeQuery.Route(
                        __typename = "Route",
                        routeSummaryFields = RouteSummaryFields(
                            gtfsId = "HSL:1500",
                            shortName = "500",
                            longName = "Munkkivuori-Pasila-Itäkeskus",
                            mode = GraphQlTransitMode.BUS,
                            type = 702,
                        ),
                    ),
                ),
            ),
        )
        val remoteSource = ApolloRoutePatternRemoteSource(client, "test-key")

        val pattern = remoteSource.getRoutePattern("HSL:1500:0:01")

        assertNotNull(pattern)
        assertTrue(checkNotNull(pattern).route.isTrunkBus)
        assertEquals("Itäkeskus", pattern.headsign)
        assertEquals(3, pattern.geometry.size)
    }

    @Test(expected = NetworkFailure.Configuration::class)
    fun missingApiKeyFailsBeforeNetworkExecution() = runTest {
        ApolloRoutePatternRemoteSource(testClient(), "")
            .getRoutePattern("HSL:1007:0:01")
    }

    @Test
    fun invalidEntryInViewportResponseMarksNonCacheable() = runTest {
        val client = testClient()
        val bounds = GeoBounds(60.16, 24.92, 60.18, 24.96)
        client.enqueueTestResponse(
            ViewportStopsQuery(bounds.south, bounds.west, bounds.north, bounds.east),
            ViewportStopsQuery.Data(
                stopsByBbox = listOf(
                    ViewportStopsQuery.StopsByBbox(
                        gtfsId = "HSL:1",
                        name = "Valid",
                        lat = 60.17,
                        lon = 24.94,
                        locationType = LocationType.STOP,
                        routes = listOf(ViewportStopsQuery.Route(GraphQlTransitMode.TRAM)),
                        patterns = emptyList(),
                        parentStation = null,
                    ),
                    ViewportStopsQuery.StopsByBbox(
                        gtfsId = "",
                        name = "Broken",
                        lat = 60.17,
                        lon = 24.94,
                        locationType = LocationType.STOP,
                        routes = emptyList(),
                        patterns = emptyList(),
                        parentStation = null,
                    ),
                ),
            ),
        )
        val result = ApolloNearbyTransitRemoteSource(client, "test-key").getViewportTransit(bounds)

        assertEquals(1, result.entries.size)
        assertFalse(result.cacheable)
    }

    private fun testClient(): ApolloClient = ApolloClient.Builder()
        .networkTransport(QueueTestNetworkTransport())
        .build()
}
