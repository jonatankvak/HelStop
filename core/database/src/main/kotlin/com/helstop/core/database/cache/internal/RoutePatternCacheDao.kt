package com.helstop.core.database.cache.internal

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
internal interface RoutePatternCacheDao {
    @Query("SELECT * FROM route_pattern_cache WHERE patternCode = :patternCode")
    suspend fun getByCode(patternCode: String): RoutePatternCacheEntity?

    @Query("SELECT * FROM route_pattern_cache WHERE routeId IN (:routeIds)")
    suspend fun getByRouteIds(routeIds: List<String>): List<RoutePatternCacheEntity>

    @Query(
        "UPDATE route_pattern_cache " +
            "SET lastAccessedAtEpochMillis = :accessedAtEpochMillis " +
            "WHERE patternCode IN (:patternCodes)",
    )
    suspend fun touchPatterns(
        patternCodes: List<String>,
        accessedAtEpochMillis: Long,
    )

    @Query("DELETE FROM route_pattern_cache WHERE patternCode IN (:patternCodes)")
    suspend fun deletePatterns(patternCodes: List<String>)

    @Query("DELETE FROM route_pattern_cache WHERE fetchedAtEpochMillis < :minFetchedAtEpochMillis")
    suspend fun deleteExpiredPatterns(minFetchedAtEpochMillis: Long)

    @Query(
        "DELETE FROM route_pattern_cache WHERE patternCode NOT IN (" +
            "SELECT patternCode FROM route_pattern_cache " +
            "ORDER BY lastAccessedAtEpochMillis DESC, fetchedAtEpochMillis DESC, patternCode ASC " +
            "LIMIT :maxPatterns)",
    )
    suspend fun trimToMaxPatterns(maxPatterns: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPatterns(patterns: List<RoutePatternCacheEntity>)

    @Transaction
    suspend fun getOrEvictExpiredByCode(
        patternCode: String,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): RoutePatternCacheEntity? {
        val existing = getByCode(patternCode) ?: return null
        return if (existing.fetchedAtEpochMillis < minFetchedAtEpochMillis) {
            deletePatterns(listOf(patternCode))
            null
        } else {
            touchPatterns(listOf(patternCode), accessedAtEpochMillis)
            existing
        }
    }

    @Transaction
    suspend fun getOrEvictExpiredByRouteIds(
        routeIds: List<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): List<RoutePatternCacheEntity> {
        val found = if (routeIds.isEmpty()) emptyList() else getByRouteIds(routeIds)
        val (valid, expired) = found.partition { it.fetchedAtEpochMillis >= minFetchedAtEpochMillis }
        if (expired.isNotEmpty()) {
            deletePatterns(expired.map(RoutePatternCacheEntity::patternCode))
        }
        if (valid.isNotEmpty()) {
            touchPatterns(valid.map(RoutePatternCacheEntity::patternCode), accessedAtEpochMillis)
        }
        return valid
    }

    @Transaction
    suspend fun upsertAndPrune(
        patterns: List<RoutePatternCacheEntity>,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    ) {
        if (patterns.isNotEmpty()) {
            upsertPatterns(patterns)
        }
        deleteExpiredPatterns(minFetchedAtEpochMillis)
        trimToMaxPatterns(maxPatterns)
    }
}
