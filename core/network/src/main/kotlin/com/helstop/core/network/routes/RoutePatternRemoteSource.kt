package com.helstop.core.network.routes

interface RoutePatternRemoteSource {
    /** Fetches all patterns for [routeIds] in a single Digitransit request. */
    suspend fun getRoutePatterns(routeIds: Set<String>): List<NetworkRoutePattern>

    /** Fetches a single pattern by its Digitransit [patternCode], or null when not found. */
    suspend fun getRoutePattern(patternCode: String): NetworkRoutePattern?
}
