package com.helstop.core.network.nearby

import com.helstop.core.model.ServingPatternSummary
import com.helstop.core.model.TransitLocation

/** One **Stop** or **Station** near the searched place, before **Station Grouping**. */
data class NetworkNearbyTransitEntry(
    val location: TransitLocation,
    val walkingDistanceMeters: Int,
    val parentStation: TransitLocation? = null,
)

/** @property cacheable false when unusable entries were left out, so the response is incomplete. */
data class NetworkNearbyTransitData(
    val entries: List<NetworkNearbyTransitEntry>,
    val cacheable: Boolean = true,
)

/** One **Stop** or **Station** inside a viewport bounding box, before **Station Grouping**. */
data class NetworkViewportTransitEntry(
    val location: TransitLocation,
    val parentStation: TransitLocation? = null,
    val servingPatterns: List<ServingPatternSummary> = emptyList(),
)

/** @property cacheable false when unusable entries were left out, so the response is incomplete. */
data class NetworkViewportTransitData(
    val entries: List<NetworkViewportTransitEntry>,
    val cacheable: Boolean = true,
)
