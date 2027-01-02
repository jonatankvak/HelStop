package com.helstop.core.database.cache

import com.helstop.core.database.cache.internal.ExploreCacheJson
import com.helstop.core.database.cache.internal.RoutePatternCacheDao
import com.helstop.core.database.cache.internal.RoutePatternCacheEntity
import com.helstop.core.database.cache.internal.RoutePatternRouteFetchEntity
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

    override suspend fun getCompleteRoutes(
        routeIds: Set<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<String, CachedRoutePatternsForRoute> {
        if (routeIds.isEmpty()) return emptyMap()
        val snapshot = routePatternCacheDao.getCompleteRoutesOrEvictExpired(
            routeIds = routeIds.toList(),
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            accessedAtEpochMillis = accessedAtEpochMillis,
        )
        val patternsByRoute = snapshot.patterns
            .map(RoutePatternCacheEntity::toCachedRoutePattern)
            .groupBy { it.pattern.route.id }
        return snapshot.fetches.associate { fetch ->
            fetch.routeId to CachedRoutePatternsForRoute(
                routeId = fetch.routeId,
                fetchedAtEpochMillis = fetch.fetchedAtEpochMillis,
                patterns = patternsByRoute[fetch.routeId].orEmpty(),
            )
        }
    }

    override suspend fun putPatterns(
        patterns: List<CachedRoutePattern>,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    ) {
        routePatternCacheDao.saveAndPrune(
            replaceRouteIds = emptyList(),
            patterns = patterns.map(CachedRoutePattern::toEntity),
            fetches = emptyList(),
            minFetchedAtEpochMillis = minFetchedAtEpochMillis,
            maxPatterns = maxPatterns.coerceAtLeast(1),
        )
    }

    override suspend fun replaceRoutes(
        routeIds: Set<String>,
        patterns: List<CachedRoutePattern>,
        fetchedAtEpochMillis: Long,
        minFetchedAtEpochMillis: Long,
        maxPatterns: Int,
    ) {
        val entities = patterns.map(CachedRoutePattern::toEntity)
        val countsByRoute = entities.groupingBy(RoutePatternCacheEntity::routeId).eachCount()
        val fetches = routeIds.map { routeId ->
            RoutePatternRouteFetchEntity(
                routeId = routeId,
                expectedPatternCount = countsByRoute[routeId] ?: 0,
                fetchedAtEpochMillis = fetchedAtEpochMillis,
                lastAccessedAtEpochMillis = fetchedAtEpochMillis,
            )
        }
        routePatternCacheDao.saveAndPrune(
            replaceRouteIds = routeIds.toList(),
            patterns = entities,
            fetches = fetches,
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
