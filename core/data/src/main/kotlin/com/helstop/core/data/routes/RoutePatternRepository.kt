package com.helstop.core.data.routes

import com.helstop.core.model.RoutePattern

sealed class RoutePatternFailure(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class Configuration(cause: Throwable? = null) :
        RoutePatternFailure("The Digitransit API key is missing.", cause)

    class Connection(cause: Throwable) :
        RoutePatternFailure("Could not reach Digitransit to load route patterns.", cause)

    class Authorization(val statusCode: Int, cause: Throwable) :
        RoutePatternFailure("Digitransit rejected the request with HTTP $statusCode.", cause)

    class RateLimited(val retryAfterSeconds: Long?, cause: Throwable) :
        RoutePatternFailure("Digitransit rate-limited the request.", cause)

    class RequestRejected(val statusCode: Int, cause: Throwable) :
        RoutePatternFailure("Digitransit rejected the route pattern query with HTTP $statusCode.", cause)

    class ServiceUnavailable(val statusCode: Int, cause: Throwable) :
        RoutePatternFailure("Digitransit is temporarily unavailable (HTTP $statusCode).", cause)

    class InvalidResponse(cause: Throwable) :
        RoutePatternFailure("Digitransit returned an unexpected route pattern response.", cause)
}

interface RoutePatternRepository {
    /**
     * Loads **Route Patterns** for [routeIds], serving fresh entries from Room **API Cache** and
     * fetching only missing or stale routes from Digitransit.
     */
    suspend fun getRoutePatterns(
        routeIds: Set<String>,
        forceRefresh: Boolean = false,
    ): Result<Map<String, List<RoutePattern>>>

    /** Loads a single **Route Pattern** by Digitransit [patternCode], or null when not found. */
    suspend fun getRoutePattern(
        patternCode: String,
        forceRefresh: Boolean = false,
    ): Result<RoutePattern?>
}
