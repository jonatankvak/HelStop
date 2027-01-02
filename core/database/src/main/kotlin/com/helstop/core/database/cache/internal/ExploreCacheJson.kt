package com.helstop.core.database.cache.internal

import com.helstop.core.database.internal.toTransitLocationKind
import com.helstop.core.database.internal.toTransitModeOrNull
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.ServingPatternSummary
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitMode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal object ExploreCacheJson {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encodeServingPatterns(patterns: List<ServingPatternSummary>): String {
        if (patterns.isEmpty()) return "[]"
        val payload = patterns.map { pattern ->
            ServingPatternJson(
                code = pattern.code,
                routeId = pattern.route.id,
                shortName = pattern.route.shortName,
                longName = pattern.route.longName,
                mode = pattern.route.mode.name,
                gtfsRouteType = pattern.route.gtfsRouteType,
                directionId = pattern.directionId,
                headsign = pattern.headsign,
            )
        }
        return json.encodeToString(payload)
    }

    fun decodeServingPatterns(raw: String): List<ServingPatternSummary> {
        if (raw.isBlank() || raw == "[]") return emptyList()
        return json.decodeFromString<List<ServingPatternJson>>(raw).map { item ->
            ServingPatternSummary(
                code = item.code,
                route = RouteSummary(
                    id = item.routeId,
                    shortName = item.shortName,
                    longName = item.longName,
                    mode = item.mode.toTransitModeOrNull() ?: TransitMode.OTHER,
                    gtfsRouteType = item.gtfsRouteType,
                ),
                directionId = item.directionId,
                headsign = item.headsign,
            )
        }
    }

    fun encodeGeometry(points: List<GeoPoint>): String {
        if (points.isEmpty()) return "[]"
        val coords = DoubleArray(points.size * 2)
        points.forEachIndexed { index, point ->
            coords[index * 2] = point.latitude
            coords[index * 2 + 1] = point.longitude
        }
        return json.encodeToString(coords.toList())
    }

    fun decodeGeometry(raw: String): List<GeoPoint> {
        if (raw.isBlank() || raw == "[]") return emptyList()
        val coords = json.decodeFromString<List<Double>>(raw)
        val count = coords.size / 2
        return List(count) { index ->
            GeoPoint(latitude = coords[index * 2], longitude = coords[index * 2 + 1])
        }
    }

    fun encodeLocations(stops: List<TransitLocation>): String {
        if (stops.isEmpty()) return "[]"
        val payload = stops.map { stop ->
            TransitLocationJson(
                id = stop.id,
                name = stop.name,
                lat = stop.position.latitude,
                lon = stop.position.longitude,
                kind = stop.kind.name,
                modes = stop.modes.map(TransitMode::name),
            )
        }
        return json.encodeToString(payload)
    }

    fun decodeLocations(raw: String): List<TransitLocation> {
        if (raw.isBlank() || raw == "[]") return emptyList()
        return json.decodeFromString<List<TransitLocationJson>>(raw).map { item ->
            TransitLocation(
                id = item.id,
                name = item.name,
                position = GeoPoint(latitude = item.lat, longitude = item.lon),
                kind = item.kind.toTransitLocationKind(),
                modes = item.modes.mapNotNullTo(linkedSetOf(), String::toTransitModeOrNull)
                    .ifEmpty { linkedSetOf(TransitMode.OTHER) },
            )
        }
    }

    @Serializable
    private data class ServingPatternJson(
        val code: String,
        val routeId: String,
        val shortName: String,
        val longName: String? = null,
        val mode: String,
        val gtfsRouteType: Int? = null,
        val directionId: Int? = null,
        val headsign: String? = null,
    )

    @Serializable
    private data class TransitLocationJson(
        val id: String,
        val name: String,
        val lat: Double,
        val lon: Double,
        val kind: String,
        val modes: List<String>,
    )
}
