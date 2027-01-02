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
