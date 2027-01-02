package com.helstop.core.database.cache

import com.helstop.core.database.cache.internal.ExploreCacheJson
import com.helstop.core.database.cache.internal.RoutePatternCacheDao
import com.helstop.core.database.cache.internal.RoutePatternCacheEntity
import com.helstop.core.database.internal.toTransitModeOrNull
import com.helstop.core.model.RoutePattern
import com.helstop.core.model.RouteSummary
import com.helstop.core.model.TransitMode
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomRoutePatternApiCache @Inject internal constructor(
    private val routePatternCacheDao: RoutePatternCacheDao,
) : RoutePatternApiCache {
    override suspend fun getPattern(
        patternCode: String,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): CachedRoutePattern? = routePatternCacheDao
        .getOrEvictExpiredByCode(
            patternCode = patternCode,
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            accessedAtEpochMillis = accessedAtEpochMillis,
        )
        ?.toCachedRoutePattern()

    override suspend fun getPatternsForRoutes(
        routeIds: Set<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<String, List<CachedRoutePattern>> {
        if (routeIds.isEmpty()) return emptyMap()
        return routePatternCacheDao
            .getOrEvictExpiredByRouteIds(
                routeIds = routeIds.toList(),
                minFetchedAtEpochMillis = minFetchedAtEpochMillis,
                accessedAtEpochMillis = accessedAtEpochMillis,
            )
            .map(RoutePatternCacheEntity::toCachedRoutePattern)
            .groupBy { it.pattern.route.id }
    }

    override suspend fun putPatterns(
        patterns: List<CachedRoutePattern>,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    ) {
        routePatternCacheDao.upsertAndPrune(
            patterns = patterns.map(CachedRoutePattern::toEntity),
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            maxPatterns = maxPatterns.coerceAtLeast(1),
        )
    }
}

private fun CachedRoutePattern.toEntity(): RoutePatternCacheEntity = RoutePatternCacheEntity(
    patternCode = pattern.code,
    routeId = pattern.route.id,
    routeShortName = pattern.route.shortName,
    routeLongName = pattern.route.longName,
    routeMode = pattern.route.mode.name,
    gtfsRouteType = pattern.route.gtfsRouteType,
    directionId = pattern.directionId,
    headsign = pattern.headsign,
    geometryJson = ExploreCacheJson.encodeGeometry(pattern.geometry),
    stopsJson = ExploreCacheJson.encodeLocations(pattern.stops),
    fetchedAtEpochMillis = fetchedAtEpochMillis,
    lastAccessedAtEpochMillis = fetchedAtEpochMillis,
)

private fun RoutePatternCacheEntity.toCachedRoutePattern(): CachedRoutePattern = CachedRoutePattern(
    pattern = RoutePattern(
        code = patternCode,
        route = RouteSummary(
            id = routeId,
            shortName = routeShortName,
            longName = routeLongName,
            mode = routeMode.toTransitModeOrNull() ?: TransitMode.OTHER,
            gtfsRouteType = gtfsRouteType,
        ),
        directionId = directionId,
        headsign = headsign,
        geometry = ExploreCacheJson.decodeGeometry(geometryJson),
        stops = ExploreCacheJson.decodeLocations(stopsJson),
    ),
    fetchedAtEpochMillis = fetchedAtEpochMillis,
)
