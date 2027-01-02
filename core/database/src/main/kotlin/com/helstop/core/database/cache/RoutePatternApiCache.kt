package com.helstop.core.database.cache

interface RoutePatternApiCache {
    suspend fun getPattern(
        patternCode: String,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): CachedRoutePattern?

    /** Returns cached non-expired patterns grouped by `routeId`, updating their LRU timestamps. */
    suspend fun getPatternsForRoutes(
        routeIds: Set<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<String, List<CachedRoutePattern>>

    /** Upserts [patterns] and prunes expired entries and entries beyond [maxPatterns] by LRU order. */
    suspend fun putPatterns(
        patterns: List<CachedRoutePattern>,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    )
}
