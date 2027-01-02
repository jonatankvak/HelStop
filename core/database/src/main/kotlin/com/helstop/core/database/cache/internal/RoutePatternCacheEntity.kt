package com.helstop.core.database.cache.internal

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "route_pattern_cache",
    indices = [
        Index(value = ["routeId"]),
        Index(value = ["fetchedAtEpochMillis"]),
        Index(value = ["lastAccessedAtEpochMillis"]),
    ],
)
internal data class RoutePatternCacheEntity(
    @PrimaryKey val patternCode: String,
    val routeId: String,
    val routeShortName: String,
    val routeLongName: String?,
    val routeMode: String,
    val gtfsRouteType: Int?,
    val directionId: Int?,
    val headsign: String?,
    val geometryJson: String,
    val stopsJson: String,
    val fetchedAtEpochMillis: Long,
    val lastAccessedAtEpochMillis: Long,
)

/**
 * Records that all patterns for [routeId] were fetched together, along with how many pattern rows
 * belong to that fetch so single-pattern lookups and partial LRU evictions never masquerade as a
 * complete route cache hit.
 */
@Entity(
    tableName = "route_pattern_route_fetches",
    indices = [
        Index(value = ["fetchedAtEpochMillis"]),
        Index(value = ["lastAccessedAtEpochMillis"]),
    ],
)
internal data class RoutePatternRouteFetchEntity(
    @PrimaryKey val routeId: String,
    val expectedPatternCount: Int,
    val fetchedAtEpochMillis: Long,
    val lastAccessedAtEpochMillis: Long,
)
