package com.helstop.core.network.routes

import com.apollographql.apollo.ApolloClient
import com.apollographql.apollo.api.Optional
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.network.NetworkFailure
import com.helstop.core.network.di.DigitransitApiKey
import com.helstop.core.network.digitransit.generated.RoutePatternByCodeQuery
import com.helstop.core.network.digitransit.generated.RoutePatternsByRouteIdsQuery
import com.helstop.core.network.queryData
import com.helstop.core.network.requireGeoPoint
import com.helstop.core.network.requireLocationKind
import com.helstop.core.network.requireNotBlank
import com.helstop.core.network.toTransitMode
import javax.inject.Inject

class ApolloRoutePatternRemoteSource @Inject constructor(
    private val apolloClient: ApolloClient,
    @DigitransitApiKey private val apiKey: String,
) : RoutePatternRemoteSource {
    override suspend fun getRoutePatterns(routeIds: Set<String>): List<NetworkRoutePattern> {
        if (apiKey.isBlank()) throw NetworkFailure.Configuration()
        val ids = routeIds.map(String::trim).filter(String::isNotBlank).sorted()
        if (ids.isEmpty()) return emptyList()

        val operation = RoutePatternsByRouteIdsQuery(routeIds = Optional.present(ids))
        return apolloClient.queryData(operation).toNetworkRoutePatterns()
    }

    override suspend fun getRoutePattern(patternCode: String): NetworkRoutePattern? {
        if (apiKey.isBlank()) throw NetworkFailure.Configuration()
        val trimmed = patternCode.trim()
        require(trimmed.isNotBlank()) { "Pattern code must not be blank." }

        val operation = RoutePatternByCodeQuery(patternCode = trimmed)
        return apolloClient.queryData(operation).toNetworkRoutePattern()
    }
}

internal fun RoutePatternsByRouteIdsQuery.Data.toNetworkRoutePatterns(): List<NetworkRoutePattern> {
    val routeList = routes ?: throw NetworkFailure.InvalidPayload("data.routes")
    return routeList.flatMapIndexed { routeIndex, route ->
        if (route == null) return@flatMapIndexed emptyList()
        val routeField = "routes[$routeIndex]"
        val summary = route.toRouteSummary(routeField)
        route.patterns.orEmpty().mapIndexedNotNull { patternIndex, pattern ->
            pattern?.toNetworkRoutePattern(
                route = summary,
                field = "$routeField.patterns[$patternIndex]",
            )
        }
    }
}

internal fun RoutePatternByCodeQuery.Data.toNetworkRoutePattern(): NetworkRoutePattern? {
    val p = pattern ?: return null
    val summary = RouteSummary(
        id = p.route.gtfsId.requireNotBlank("pattern.route.gtfsId"),
        shortName = p.route.shortName?.takeIf(String::isNotBlank)
            ?: p.route.longName?.takeIf(String::isNotBlank)
            ?: p.route.gtfsId,
        longName = p.route.longName?.takeIf(String::isNotBlank),
        mode = p.route.mode.toTransitMode(),
        gtfsRouteType = p.route.type,
    )
    return NetworkRoutePattern(
        code = p.code.requireNotBlank("pattern.code"),
        route = summary,
        directionId = p.directionId,
        headsign = p.headsign?.takeIf(String::isNotBlank),
        geometry = decodePatternGeometry(p.patternGeometry?.points, "pattern.patternGeometry.points"),
        stops = p.stops.orEmpty().mapIndexedNotNull { index, stop ->
            stop.toNetworkPatternStopOrNull("pattern.stops[$index]")
        },
    )
}

private fun RoutePatternsByRouteIdsQuery.Route.toRouteSummary(field: String): RouteSummary {
    val id = gtfsId.requireNotBlank("$field.gtfsId")
    return RouteSummary(
        id = id,
        shortName = shortName?.takeIf(String::isNotBlank)
            ?: longName?.takeIf(String::isNotBlank)
            ?: id,
        longName = longName?.takeIf(String::isNotBlank),
        mode = mode.toTransitMode(),
        gtfsRouteType = type,
    )
}

private fun RoutePatternsByRouteIdsQuery.Pattern.toNetworkRoutePattern(
    route: RouteSummary,
    field: String,
): NetworkRoutePattern? {
    val validCode = code.takeUnless(String::isBlank) ?: return null
    return NetworkRoutePattern(
        code = validCode,
        route = route,
        directionId = directionId,
        headsign = headsign?.takeIf(String::isNotBlank),
        geometry = decodePatternGeometry(patternGeometry?.points, "$field.patternGeometry.points"),
        stops = stops.orEmpty().mapIndexedNotNull { index, stop ->
            stop.toNetworkPatternStopOrNull("$field.stops[$index]")
        },
    )
}

private fun decodePatternGeometry(encoded: String?, field: String): List<GeoPoint> {
    if (encoded.isNullOrBlank()) return emptyList()
    return decodeEncodedPolyline(encoded) ?: throw NetworkFailure.InvalidPayload(field)
}

private fun RoutePatternsByRouteIdsQuery.Stop.toNetworkPatternStopOrNull(field: String): NetworkPatternStop? = try {
    NetworkPatternStop(
        location = TransitLocation(
            id = gtfsId.requireNotBlank("$field.gtfsId"),
            name = name.requireNotBlank("$field.name"),
            position = requireGeoPoint(lat, lon, "$field.lat/lon"),
            kind = locationType.requireLocationKind("$field.locationType"),
            modes = routes.orEmpty().mapTo(linkedSetOf()) { it.mode.toTransitMode() },
        ),
        parentStation = parentStation?.let { parent ->
            TransitLocation(
                id = parent.gtfsId.requireNotBlank("$field.parentStation.gtfsId"),
                name = parent.name.requireNotBlank("$field.parentStation.name"),
                position = requireGeoPoint(parent.lat, parent.lon, "$field.parentStation.lat/lon"),
                kind = TransitLocationKind.STATION,
                modes = parent.routes.orEmpty().mapTo(linkedSetOf()) { it.mode.toTransitMode() },
            )
        },
    )
} catch (_: NetworkFailure.InvalidPayload) {
    null
}

private fun RoutePatternByCodeQuery.Stop.toNetworkPatternStopOrNull(field: String): NetworkPatternStop? = try {
    NetworkPatternStop(
        location = TransitLocation(
            id = gtfsId.requireNotBlank("$field.gtfsId"),
            name = name.requireNotBlank("$field.name"),
            position = requireGeoPoint(lat, lon, "$field.lat/lon"),
            kind = locationType.requireLocationKind("$field.locationType"),
            modes = routes.orEmpty().mapTo(linkedSetOf()) { it.mode.toTransitMode() },
        ),
        parentStation = parentStation?.let { parent ->
            TransitLocation(
                id = parent.gtfsId.requireNotBlank("$field.parentStation.gtfsId"),
                name = parent.name.requireNotBlank("$field.parentStation.name"),
                position = requireGeoPoint(parent.lat, parent.lon, "$field.parentStation.lat/lon"),
                kind = TransitLocationKind.STATION,
                modes = parent.routes.orEmpty().mapTo(linkedSetOf()) { it.mode.toTransitMode() },
            )
        },
    )
} catch (_: NetworkFailure.InvalidPayload) {
    null
}
