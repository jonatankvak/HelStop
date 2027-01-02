package com.helstop.core.database.cache

interface RoutePatternApiCache {
    suspend fun getPattern(
        patternCode: String,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): CachedRoutePattern?

    /**
     * Returns only routes that have a valid, non-expired route-level fetch record AND all expected
     * pattern rows still present in cache (i.e. neither single-pattern partial entries nor
     * partially LRU-evicted routes are returned as complete).
     */
    suspend fun getCompleteRoutes(
        routeIds: Set<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<String, CachedRoutePatternsForRoute>

    /**
     * Upserts individual [patterns] (for single-pattern lookups) without marking their parent
     * routes as completely fetched, then prunes expired/LRU entries.
     */
    suspend fun putPatterns(
        patterns: List<CachedRoutePattern>,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    )

    /**
     * Atomically replaces all cached patterns for [routeIds] (removing retired variants), records
     * route-level fetch completeness at [fetchedAtEpochMillis], and prunes expired/LRU entries.
     */
    suspend fun replaceRoutes(
        routeIds: Set<String>,
        patterns: List<CachedRoutePattern>,
        fetchedAtEpochMillis: Long,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    )
}
