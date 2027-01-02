package com.helstop.feature.explore

import androidx.compose.runtime.Immutable
import com.helstop.core.designsystem.compactLabel
import com.helstop.core.maps.TransitMapItem
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.HelsinkiCenter
import com.helstop.core.model.NearbyTransitItem
import com.helstop.core.model.PlayerProgression
import com.helstop.core.model.TransitLocation
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.VehicleTripStop
import com.helstop.core.model.ViewportTransitItem
import com.helstop.core.model.distanceMetersTo

/** A visible **Transit Location** in Explore, its optional distance from the player, and its **Discovery** status. */
@Immutable
data class ExploreStop(
    val item: ViewportTransitItem,
    val distanceMeters: Int? = null,
    val discoveredAtEpochMillis: Long? = null,
) {
    val discovered: Boolean get() = discoveredAtEpochMillis != null

    val distanceText: String? get() = distanceMeters?.let { "$it m" }

    val modesText: String
        get() = item.location.modes.joinToString(" · ") { it.compactLabel }.ifEmpty {
            when (item.location.kind) {
                TransitLocationKind.STATION -> "Station"
                TransitLocationKind.STOP -> "Stop"
            }
        }
}

/**
 * The only place that decides the **Discovery** status Explore shows. The **Explore Panel** and the map both read
 * it.
 *
 * @param visibleItems the **Transit Locations** in the visible viewport after **Station Grouping** and mode filtering.
 * @param userPosition the player's position inside the **HSL Service Area**, or null in **City Preview**.
 * @param sortOrigin where visible stops are ordered from (active map center, or the player/Helsinki anchor before a
 *   viewport arrives).
 * @param discoveryTimes see [toDiscoveryTimes].
 * @param passedStops the stops of the **Ongoing Journey**. The map lights them up before they become **Discoveries**.
 */
@Immutable
data class ExploreStops(
    private val visibleItems: List<ViewportTransitItem> = emptyList(),
    private val userPosition: GeoPoint? = null,
    private val sortOrigin: GeoPoint = HelsinkiCenter,
    private val discoveryTimes: Map<String, Long> = emptyMap(),
    private val passedStops: List<VehicleTripStop> = emptyList(),
) {
    constructor(
        visibleItems: List<NearbyTransitItem>,
        discoveryTimes: Map<String, Long> = emptyMap(),
        passedStops: List<VehicleTripStop> = emptyList(),
        userPosition: GeoPoint? = null,
    ) : this(
        visibleItems = visibleItems.map { ViewportTransitItem(location = it.location) },
        userPosition = userPosition,
        sortOrigin = userPosition ?: HelsinkiCenter,
        discoveryTimes = discoveryTimes,
        passedStops = passedStops,
    )

    val nearby: List<ExploreStop> = visibleItems
        .sortedWith(
            compareBy<ViewportTransitItem>(
                { sortOrigin.distanceMetersTo(it.location.position) },
                { it.location.name },
                { it.location.id },
            ),
        )
        .map { item ->
            ExploreStop(
                item = item,
                distanceMeters = userPosition?.distanceMetersTo(item.location.position),
                discoveredAtEpochMillis = discoveryTimes[item.location.id],
            )
        }

    val mapItems: List<TransitMapItem> = buildMapItems()

    /** Returns this same instance when nothing changed, so Compose can skip the list and the map. */
    internal fun updated(
        visibleItems: List<ViewportTransitItem>,
        userPosition: GeoPoint?,
        sortOrigin: GeoPoint,
        discoveryTimes: Map<String, Long>,
        passedStops: List<VehicleTripStop>,
    ): ExploreStops {
        val isUnchanged = this.visibleItems == visibleItems &&
            this.userPosition == userPosition &&
            this.sortOrigin == sortOrigin &&
            this.discoveryTimes == discoveryTimes &&
            this.passedStops == passedStops
        return if (isUnchanged) {
            this
        } else {
            ExploreStops(
                visibleItems = visibleItems,
                userPosition = userPosition,
                sortOrigin = sortOrigin,
                discoveryTimes = discoveryTimes,
                passedStops = passedStops,
            )
        }
    }

    private fun buildMapItems(): List<TransitMapItem> {
        if (passedStops.isEmpty()) {
            return nearby.map { it.item.location.toMapItem(discovered = it.discovered, newlyDiscovered = false) }
        }
        val passedIds = passedStops.mapTo(hashSetOf(), VehicleTripStop::transitLocationId)
        val nearbyIds = nearby.mapTo(hashSetOf()) { it.item.location.id }
        val nearbyItems = nearby.map { stop ->
            val isPassed = stop.item.location.id in passedIds
            stop.item.location.toMapItem(discovered = stop.discovered || isPassed, newlyDiscovered = isPassed)
        }
        val passedElsewhere = passedStops
            .filterNot { it.transitLocationId in nearbyIds }
            .map { (it.parentStation ?: it.location).toMapItem(discovered = true, newlyDiscovered = true) }
        return nearbyItems + passedElsewhere
    }
}

/**
 * When each **Transit Location** was discovered, by its id. Includes the exact **Stops** visited, for nearby data that
 * does not know their parent **Station**.
 */
internal fun PlayerProgression.toDiscoveryTimes(): Map<String, Long> = buildMap {
    discoveries.forEach { (locationId, discovered) ->
        discovered.exactStopIds.forEach { stopId -> put(stopId, discovered.firstDiscoveredAtEpochMillis) }
        put(locationId, discovered.firstDiscoveredAtEpochMillis)
    }
}

private fun TransitLocation.toMapItem(discovered: Boolean, newlyDiscovered: Boolean) = TransitMapItem(
    id = id,
    name = name,
    position = position,
    kind = kind,
    modes = modes,
    discovered = discovered,
    newlyDiscovered = newlyDiscovered,
)
