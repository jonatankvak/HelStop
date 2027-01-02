package com.helstop.core.model

/** GTFS extended route type used by HSL for trunk bus lines (runkolinjat, e.g. 20, 200, 500, 510). */
const val HSL_TRUNK_BUS_GTFS_TYPE = 702

/** Metadata for a transit route serving a **Transit Location** or backing a **Route Pattern**. */
data class RouteSummary(
    val id: String,
    val shortName: String,
    val longName: String? = null,
    val mode: TransitMode,
    val gtfsRouteType: Int? = null,
) {
    /** Whether this route is an HSL trunk bus line rendered in the **Transit Hierarchy** backbone. */
    val isTrunkBus: Boolean
        get() = mode == TransitMode.BUS && gtfsRouteType == HSL_TRUNK_BUS_GTFS_TYPE
}

/**
 * A route direction pattern serving a **Transit Location** (used for **Transit Hierarchy** and
 * **Station Launchpad**).
 */
data class ServingPatternSummary(
    val code: String,
    val route: RouteSummary,
    val directionId: Int? = null,
    val headsign: String? = null,
)

/**
 * Full geometry and ordered **Transit Locations** (after **Station Grouping** per stop) for one
 * Digitransit route pattern, cached in the disposable **API Cache** (`ADR-0003`, `ADR-0007`).
 */
data class RoutePattern(
    val code: String,
    val route: RouteSummary,
    val directionId: Int? = null,
    val headsign: String? = null,
    val geometry: List<GeoPoint>,
    val stops: List<TransitLocation>,
)
