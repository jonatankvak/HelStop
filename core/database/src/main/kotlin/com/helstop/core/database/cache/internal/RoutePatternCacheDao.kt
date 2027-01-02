package com.helstop.core.database.cache.internal

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

internal data class CompleteRoutePatternsSnapshot(
    val fetches: List<RoutePatternRouteFetchEntity>,
    val patterns: List<RoutePatternCacheEntity>,
)

// Single Room @Dao owns both route_pattern_cache and route_pattern_route_fetches so multi-table
// read/evict/replace operations run atomically inside @Transaction methods.
@Suppress("TooManyFunctions")
@Dao
internal interface RoutePatternCacheDao {
    @Query("SELECT * FROM route_pattern_cache WHERE patternCode = :patternCode")
    suspend fun getByCode(patternCode: String): RoutePatternCacheEntity?

    @Query("SELECT * FROM route_pattern_cache WHERE routeId IN (:routeIds)")
    suspend fun getByRouteIds(routeIds: List<String>): List<RoutePatternCacheEntity>

    @Query("SELECT * FROM route_pattern_route_fetches WHERE routeId IN (:routeIds)")
    suspend fun getRouteFetches(routeIds: List<String>): List<RoutePatternRouteFetchEntity>

    @Query(
        "UPDATE route_pattern_cache " +
            "SET lastAccessedAtEpochMillis = :accessedAtEpochMillis " +
            "WHERE patternCode IN (:patternCodes)",
    )
    suspend fun touchPatterns(
        patternCodes: List<String>,
        accessedAtEpochMillis: Long,
    )

    @Query("DELETE FROM route_pattern_cache WHERE routeId IN (:routeIds)")
    suspend fun deletePatternsForRoutes(routeIds: List<String>)

    @Query(
        "DELETE FROM route_pattern_cache " +
            "WHERE fetchedAtEpochMillis < :minFetchedAtEpochMillis " +
            "OR patternCode NOT IN (" +
            "SELECT patternCode FROM route_pattern_cache " +
            "WHERE fetchedAtEpochMillis >= :minFetchedAtEpochMillis " +
            "ORDER BY lastAccessedAtEpochMillis DESC, fetchedAtEpochMillis DESC, patternCode ASC " +
            "LIMIT :maxPatterns)",
    )
    suspend fun prunePatterns(
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    )

    @Query(
        "DELETE FROM route_pattern_route_fetches " +
            "WHERE fetchedAtEpochMillis < :minFetchedAtEpochMillis " +
            "OR (SELECT COUNT(*) FROM route_pattern_cache " +
            "WHERE route_pattern_cache.routeId = route_pattern_route_fetches.routeId) " +
            "!= expectedPatternCount",
    )
    suspend fun pruneRouteFetches(minFetchedAtEpochMillis: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPatterns(patterns: List<RoutePatternCacheEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRouteFetches(fetches: List<RoutePatternRouteFetchEntity>)

    @Transaction
    suspend fun getOrEvictExpiredByCode(
        patternCode: String,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): RoutePatternCacheEntity? {
        val existing = getByCode(patternCode) ?: return null
        return if (existing.fetchedAtEpochMillis < minFetchedAtEpochMillis) {
            prunePatterns(minFetchedAtEpochMillis = minFetchedAtEpochMillis, maxPatterns = Int.MAX_VALUE)
            pruneRouteFetches(minFetchedAtEpochMillis = minFetchedAtEpochMillis)
            null
        } else {
            touchPatterns(listOf(patternCode), accessedAtEpochMillis)
            existing
        }
    }

    @Transaction
    suspend fun getCompleteRoutesOrEvictExpired(
        routeIds: List<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): CompleteRoutePatternsSnapshot {
        prunePatterns(minFetchedAtEpochMillis = minFetchedAtEpochMillis, maxPatterns = Int.MAX_VALUE)
        pruneRouteFetches(minFetchedAtEpochMillis = minFetchedAtEpochMillis)
        val fetches = if (routeIds.isEmpty()) emptyList() else getRouteFetches(routeIds)
        val completeRouteIds = fetches.map(RoutePatternRouteFetchEntity::routeId)
        val patterns = if (completeRouteIds.isEmpty()) emptyList() else getByRouteIds(completeRouteIds)
        if (patterns.isNotEmpty()) {
            touchPatterns(patterns.map(RoutePatternCacheEntity::patternCode), accessedAtEpochMillis)
        }
        return CompleteRoutePatternsSnapshot(fetches = fetches, patterns = patterns)
    }

    @Transaction
    suspend fun saveAndPrune(
        replaceRouteIds: List<String>,
        patterns: List<RoutePatternCacheEntity>,
        fetches: List<RoutePatternRouteFetchEntity>,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    ) {
        if (replaceRouteIds.isNotEmpty()) {
            deletePatternsForRoutes(replaceRouteIds)
        }
        if (patterns.isNotEmpty()) {
            upsertPatterns(patterns)
        }
        if (fetches.isNotEmpty()) {
            upsertRouteFetches(fetches)
        }
        prunePatterns(minFetchedAtEpochMillis = minFetchedAtEpochMillis, maxPatterns = maxPatterns)
        pruneRouteFetches(minFetchedAtEpochMillis = minFetchedAtEpochMillis)
    }
}
