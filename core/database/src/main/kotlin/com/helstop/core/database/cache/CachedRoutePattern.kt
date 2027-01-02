package com.helstop.core.database.cache

import com.helstop.core.model.RoutePattern

/** One cached **Route Pattern** stored in the disposable **API Cache**. */
data class CachedRoutePattern(
    val pattern: RoutePattern,
    val fetchedAtEpochMillis: Long,
)

/** A complete set of cached **Route Patterns** for one route from a route-level fetch. */
data class CachedRoutePatternsForRoute(
    val routeId: String,
    val fetchedAtEpochMillis: Long,
    val patterns: List<CachedRoutePattern>,
)
