package com.helstop.core.testing.fakes

import com.helstop.core.data.routes.RoutePatternRepository
import com.helstop.core.model.RoutePattern

class FakeRoutePatternRepository(
    initialPatterns: List<RoutePattern> = emptyList(),
) : RoutePatternRepository {
    private val lock = Any()
    private val patternsByCode = linkedMapOf<String, RoutePattern>().apply {
        initialPatterns.forEach { put(it.code, it) }
    }
    private var failure: Throwable? = null

    val requestedRouteIdBatches: MutableList<Set<String>> = mutableListOf()
    val requestedPatternCodes: MutableList<String> = mutableListOf()

    fun setPatterns(patterns: List<RoutePattern>) {
        synchronized(lock) {
            patternsByCode.clear()
            patterns.forEach { patternsByCode[it.code] = it }
        }
    }

    fun setFailure(error: Throwable?) {
        synchronized(lock) {
            failure = error
        }
    }

    override suspend fun getRoutePatterns(
        routeIds: Set<String>,
        forceRefresh: Boolean,
    ): Result<Map<String, List<RoutePattern>>> = synchronized(lock) {
        requestedRouteIdBatches += routeIds
        failure?.let { return Result.failure(it) }
        val result = patternsByCode.values
            .filter { it.route.id in routeIds }
            .groupBy { it.route.id }
        Result.success(result)
    }

    override suspend fun getRoutePattern(
        patternCode: String,
        forceRefresh: Boolean,
    ): Result<RoutePattern?> = synchronized(lock) {
        requestedPatternCodes += patternCode
        failure?.let { return Result.failure(it) }
        Result.success(patternsByCode[patternCode])
    }
}
