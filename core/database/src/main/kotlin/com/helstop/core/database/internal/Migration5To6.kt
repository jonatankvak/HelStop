package com.helstop.core.database.internal

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Adds disposable **API Cache** tables for Explore viewport stop tiles and **Route Patterns**
 * (`ADR-0003`, `ADR-0007`). The **Durable Store** and existing cache tables stay intact.
 */
internal object Migration5To6 : Migration(5, 6) {
    val statements: List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS `viewport_transit_cache_tiles` (`tileKey` TEXT NOT NULL, " +
            "`tileLat` INTEGER NOT NULL, `tileLon` INTEGER NOT NULL, `fetchedAtEpochMillis` " +
            "INTEGER NOT NULL, `lastAccessedAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`tileKey`))",
        "CREATE INDEX IF NOT EXISTS `index_viewport_transit_cache_tiles_fetchedAtEpochMillis` ON " +
            "`viewport_transit_cache_tiles` (`fetchedAtEpochMillis`)",
        "CREATE INDEX IF NOT EXISTS `index_viewport_transit_cache_tiles_lastAccessedAtEpochMillis` " +
            "ON `viewport_transit_cache_tiles` (`lastAccessedAtEpochMillis`)",
        "CREATE TABLE IF NOT EXISTS `viewport_transit_cache_items` (`rowId` INTEGER PRIMARY KEY " +
            "AUTOINCREMENT NOT NULL, `tileKey` TEXT NOT NULL, `sequenceIndex` INTEGER NOT NULL, " +
            "`locationId` TEXT NOT NULL, `name` TEXT NOT NULL, `latitude` REAL NOT NULL, " +
            "`longitude` REAL NOT NULL, `kind` TEXT NOT NULL, `modesCsv` TEXT NOT NULL, " +
            "`servingPatternsJson` TEXT NOT NULL, FOREIGN KEY(`tileKey`) REFERENCES " +
            "`viewport_transit_cache_tiles`(`tileKey`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_viewport_transit_cache_items_tileKey` ON " +
            "`viewport_transit_cache_items` (`tileKey`)",
        "CREATE TABLE IF NOT EXISTS `route_pattern_cache` (`patternCode` TEXT NOT NULL, " +
            "`routeId` TEXT NOT NULL, `routeShortName` TEXT NOT NULL, `routeLongName` TEXT, " +
            "`routeMode` TEXT NOT NULL, `gtfsRouteType` INTEGER, `directionId` INTEGER, " +
            "`headsign` TEXT, `geometryJson` TEXT NOT NULL, `stopsJson` TEXT NOT NULL, " +
            "`fetchedAtEpochMillis` INTEGER NOT NULL, `lastAccessedAtEpochMillis` INTEGER NOT NULL, " +
            "PRIMARY KEY(`patternCode`))",
        "CREATE INDEX IF NOT EXISTS `index_route_pattern_cache_routeId` ON " +
            "`route_pattern_cache` (`routeId`)",
        "CREATE INDEX IF NOT EXISTS `index_route_pattern_cache_fetchedAtEpochMillis` ON " +
            "`route_pattern_cache` (`fetchedAtEpochMillis`)",
        "CREATE INDEX IF NOT EXISTS `index_route_pattern_cache_lastAccessedAtEpochMillis` ON " +
            "`route_pattern_cache` (`lastAccessedAtEpochMillis`)",
        "CREATE TABLE IF NOT EXISTS `route_pattern_route_fetches` (`routeId` TEXT NOT NULL, " +
            "`expectedPatternCount` INTEGER NOT NULL, `fetchedAtEpochMillis` INTEGER NOT NULL, " +
            "`lastAccessedAtEpochMillis` INTEGER NOT NULL, PRIMARY KEY(`routeId`))",
        "CREATE INDEX IF NOT EXISTS `index_route_pattern_route_fetches_fetchedAtEpochMillis` ON " +
            "`route_pattern_route_fetches` (`fetchedAtEpochMillis`)",
        "CREATE INDEX IF NOT EXISTS `index_route_pattern_route_fetches_lastAccessedAtEpochMillis` " +
            "ON `route_pattern_route_fetches` (`lastAccessedAtEpochMillis`)",
    )

    override fun migrate(db: SupportSQLiteDatabase) = statements.forEach(db::execSQL)
}
