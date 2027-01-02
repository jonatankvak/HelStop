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
import com.helstop.core.network.digitransit.generated.fragment.PatternDetailFields
import com.helstop.core.network.digitransit.generated.fragment.PatternStopFields
import com.helstop.core.network.digitransit.generated.fragment.RouteSummaryFields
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
    var candidatePatterns = 0
    val parsed = buildList {
        routeList.forEachIndexed { routeIndex, route ->
            if (route == null) return@forEachIndexed
            val routeField = "routes[$routeIndex]"
            val summary = try {
                route.routeSummaryFields.toRouteSummary(routeField)
            } catch (_: NetworkFailure.InvalidPayload) {
                candidatePatterns += route.patterns.orEmpty().count { it != null }
                return@forEachIndexed
            }
            route.patterns.orEmpty().forEachIndexed { patternIndex, pattern ->
                if (pattern == null) return@forEachIndexed
                candidatePatterns++
                try {
                    add(
                        pattern.patternDetailFields.toNetworkRoutePattern(
                            route = summary,
                            field = "$routeField.patterns[$patternIndex]",
                        ),
                    )
                } catch (_: NetworkFailure.InvalidPayload) {
                    // Isolate one malformed pattern/polyline so the rest of the batch succeeds.
                }
            }
        }
    }
    if (candidatePatterns > 0 && parsed.isEmpty()) {
        throw NetworkFailure.InvalidPayload("data.routes")
    }
    return parsed
}

internal fun RoutePatternByCodeQuery.Data.toNetworkRoutePattern(): NetworkRoutePattern? {
    val p = pattern ?: return null
    val summary = p.route.routeSummaryFields.toRouteSummary("pattern.route")
    return p.patternDetailFields.toNetworkRoutePattern(route = summary, field = "pattern")
}

private fun RouteSummaryFields.toRouteSummary(field: String): RouteSummary {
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

private fun PatternDetailFields.toNetworkRoutePattern(
    route: RouteSummary,
    field: String,
): NetworkRoutePattern = NetworkRoutePattern(
    code = code.requireNotBlank("$field.code"),
    route = route,
    directionId = directionId,
    headsign = headsign?.takeIf(String::isNotBlank),
    geometry = decodePatternGeometry(patternGeometry?.points, "$field.patternGeometry.points"),
    stops = stops.orEmpty().mapIndexedNotNull { index, stop ->
        stop.patternStopFields.toNetworkPatternStopOrNull("$field.stops[$index]")
    },
)

private fun decodePatternGeometry(encoded: String?, field: String): List<GeoPoint> {
    if (encoded.isNullOrBlank()) return emptyList()
    return decodeEncodedPolyline(encoded) ?: throw NetworkFailure.InvalidPayload(field)
}

private fun PatternStopFields.toNetworkPatternStopOrNull(field: String): NetworkPatternStop? = try {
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
