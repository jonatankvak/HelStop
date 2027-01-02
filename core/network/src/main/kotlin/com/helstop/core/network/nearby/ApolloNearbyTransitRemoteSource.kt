package com.helstop.core.network.nearby

import com.apollographql.apollo.ApolloClient
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.ServingPatternSummary
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.network.NetworkFailure
import com.helstop.core.network.di.DigitransitApiKey
import com.helstop.core.network.digitransit.generated.NearbyTransitQuery
import com.helstop.core.network.digitransit.generated.ViewportStopsQuery
import com.helstop.core.network.digitransit.generated.type.LocationType
import com.helstop.core.network.queryData
import com.helstop.core.network.requireGeoPoint
import com.helstop.core.network.requireLocationKind
import com.helstop.core.network.requireNotBlank
import com.helstop.core.network.toTransitMode
import javax.inject.Inject

class ApolloNearbyTransitRemoteSource @Inject constructor(
    private val apolloClient: ApolloClient,
    @DigitransitApiKey private val apiKey: String,
) : NearbyTransitRemoteSource {
    override suspend fun getNearbyTransit(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int,
    ): NetworkNearbyTransitData {
        if (apiKey.isBlank()) throw NetworkFailure.Configuration()
        require(latitude.isFinite() && latitude in -90.0..90.0) { "Latitude must be between -90 and 90." }
        require(longitude.isFinite() && longitude in -180.0..180.0) { "Longitude must be between -180 and 180." }
        require(radiusMeters in 1..5_000) { "Radius must be between 1 and 5000 metres." }

        val operation = NearbyTransitQuery(latitude, longitude, radiusMeters)
        return apolloClient.queryData(operation).toNetworkNearbyTransitData()
    }

    override suspend fun getViewportTransit(bounds: GeoBounds): NetworkViewportTransitData {
        if (apiKey.isBlank()) throw NetworkFailure.Configuration()
        val operation = ViewportStopsQuery(
            minLat = bounds.south,
            minLon = bounds.west,
            maxLat = bounds.north,
            maxLon = bounds.east,
        )
        return apolloClient.queryData(operation).toNetworkViewportTransitData()
    }
}

internal fun ViewportStopsQuery.Data.toNetworkViewportTransitData(): NetworkViewportTransitData {
    val rawStops = stopsByBbox ?: throw NetworkFailure.InvalidPayload("data.stopsByBbox")
    val candidateStops = rawStops.filter { it?.locationType != LocationType.ENTRANCE }
    val entries = candidateStops.mapIndexedNotNull { index, stop ->
        try {
            stop.toViewportTransitEntry(index)
        } catch (_: NetworkFailure.InvalidPayload) {
            null
        }
    }
    if (candidateStops.isNotEmpty() && entries.isEmpty()) {
        throw NetworkFailure.InvalidPayload("data.stopsByBbox")
    }

    return NetworkViewportTransitData(
        entries = entries,
        cacheable = entries.size == candidateStops.size,
    )
}

private fun ViewportStopsQuery.StopsByBbox?.toViewportTransitEntry(index: Int): NetworkViewportTransitEntry {
    val stop = this ?: throw NetworkFailure.InvalidPayload("stopsByBbox[$index]")
    val field = "stopsByBbox[$index]"
    val patterns = stop.patterns.orEmpty().mapNotNull { it?.toServingPatternSummaryOrNull() }
    val modes = linkedSetOf<TransitMode>()
    stop.routes.orEmpty().forEach { modes.add(it.mode.toTransitMode()) }
    patterns.forEach { modes.add(it.route.mode) }

    return NetworkViewportTransitEntry(
        location = TransitLocation(
            id = stop.gtfsId.requireNotBlank("$field.gtfsId"),
            name = stop.name.requireNotBlank("$field.name"),
            position = requireGeoPoint(stop.lat, stop.lon, "$field.lat/lon"),
            kind = stop.locationType.requireLocationKind("$field.locationType"),
            modes = modes,
        ),
        parentStation = stop.parentStation?.let { parent ->
            TransitLocation(
                id = parent.gtfsId.requireNotBlank("$field.parentStation.gtfsId"),
                name = parent.name.requireNotBlank("$field.parentStation.name"),
                position = requireGeoPoint(parent.lat, parent.lon, "$field.parentStation.lat/lon"),
                kind = TransitLocationKind.STATION,
                modes = parent.routes.orEmpty().mapTo(linkedSetOf()) { it.mode.toTransitMode() },
            )
        },
        servingPatterns = patterns,
    )
}

private fun ViewportStopsQuery.Pattern.toServingPatternSummaryOrNull(): ServingPatternSummary? {
    val validCode = code.takeUnless(String::isBlank)
    val routeId = route.gtfsId.takeUnless(String::isBlank)
    return if (validCode != null && routeId != null) {
        val shortName = route.shortName?.takeIf(String::isNotBlank)
            ?: route.longName?.takeIf(String::isNotBlank)
            ?: routeId
        ServingPatternSummary(
            code = validCode,
            route = RouteSummary(
                id = routeId,
                shortName = shortName,
                longName = route.longName?.takeIf(String::isNotBlank),
                mode = route.mode.toTransitMode(),
                gtfsRouteType = route.type,
            ),
            directionId = directionId,
            headsign = headsign?.takeIf(String::isNotBlank),
        )
    } else {
        null
    }
}

internal fun NearbyTransitQuery.Data.toNetworkNearbyTransitData(): NetworkNearbyTransitData {
    val connection = stopsByRadius ?: throw NetworkFailure.InvalidPayload("data.stopsByRadius")
    val edges = connection.edges ?: throw NetworkFailure.InvalidPayload("data.stopsByRadius.edges")
    val entries = edges.mapIndexedNotNull { index, edge ->
        try {
            edge.toNearbyTransitEntry(index)
        } catch (_: NetworkFailure.InvalidPayload) {
            null
        }
    }
    if (edges.isNotEmpty() && entries.isEmpty()) {
        throw NetworkFailure.InvalidPayload("data.stopsByRadius.edges")
    }

    return NetworkNearbyTransitData(
        entries = entries,
        cacheable = entries.size == edges.size,
    )
}

private fun NearbyTransitQuery.Edge?.toNearbyTransitEntry(index: Int): NetworkNearbyTransitEntry {
    val field = "stopsByRadius.edges[$index].node"
    val stop = this?.node?.stop ?: throw NetworkFailure.InvalidPayload("$field.stop")
    val distance = node.distance?.takeIf { it >= 0 } ?: throw NetworkFailure.InvalidPayload("$field.distance")

    return NetworkNearbyTransitEntry(
        location = stop.toTransitLocation(index),
        walkingDistanceMeters = distance,
        parentStation = stop.parentStation?.toTransitLocation(index),
    )
}

private fun NearbyTransitQuery.Stop.toTransitLocation(index: Int): TransitLocation {
    val field = "stopsByRadius.edges[$index].node.stop"
    return TransitLocation(
        id = gtfsId.requireNotBlank("$field.gtfsId"),
        name = name.requireNotBlank("$field.name"),
        position = requireGeoPoint(lat, lon, "$field.lat/lon"),
        kind = locationType.requireLocationKind("$field.locationType"),
        modes = routes.orEmpty().mapTo(linkedSetOf()) { it.mode.toTransitMode() },
    )
}

private fun NearbyTransitQuery.ParentStation.toTransitLocation(index: Int): TransitLocation {
    val field = "stopsByRadius.edges[$index].node.stop.parentStation"
    return TransitLocation(
        id = gtfsId.requireNotBlank("$field.gtfsId"),
        name = name.requireNotBlank("$field.name"),
        position = requireGeoPoint(lat, lon, "$field.lat/lon"),
        kind = TransitLocationKind.STATION,
        modes = routes.orEmpty().mapTo(linkedSetOf()) { it.mode.toTransitMode() },
    )
}
