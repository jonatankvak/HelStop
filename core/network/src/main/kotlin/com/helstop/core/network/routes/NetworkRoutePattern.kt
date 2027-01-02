package com.helstop.core.network.routes

import com.helstop.core.model.GeoPoint
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.TransitLocation

/** A stop along a fetched **Route Pattern** before **Station Grouping** collapses consecutive child stops. */
data class NetworkPatternStop(
    val location: TransitLocation,
    val parentStation: TransitLocation?,
)

/** Raw **Route Pattern** payload decoded from Digitransit. */
data class NetworkRoutePattern(
    val code: String,
    val route: RouteSummary,
    val directionId: Int?,
    val headsign: String?,
    val geometry: List<GeoPoint>,
    val stops: List<NetworkPatternStop>,
)
