package com.helstop.core.database.internal

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import org.junit.Assert.assertEquals
import org.junit.Test

class Migration5To6Test {
    private val before = exportedTables(version = 5)
    private val after = exportedTables(version = 6)

    @Test
    fun addsOnlyViewportAndRoutePatternCacheTables() {
        val addedTables = setOf(TILES, TILE_ITEMS, PATTERNS, ROUTE_FETCHES)
        assertEquals(before, after - addedTables)
        assertEquals(
            addedTables.flatMap { after.getValue(it) }.toSet(),
            Migration5To6.statements.toSet(),
        )
    }

    @Test
    fun preservesJourneysAndExistingCachesWhileCreatingNewCacheTables() {
        BundledSQLiteDriver().open(":memory:").use { db ->
            before.values.flatten().forEach(db::execSQL)
            db.execSQL("INSERT INTO journeys VALUES ('kept', 'Journey', 'LIVE_GPS', 1000, 2000)")
            db.execSQL(
                "INSERT INTO nearby_transit_cache_buckets VALUES " +
                    "('601700:249380:800', 601700, 249380, 800, 1000, 1000)",
            )

            Migration5To6.statements.forEach(db::execSQL)

            assertEquals(1, db.count("journeys"))
            assertEquals(1, db.count("nearby_transit_cache_buckets"))
            assertEquals(0, db.count(TILES))
            assertEquals(0, db.count(TILE_ITEMS))
            assertEquals(0, db.count(PATTERNS))
            assertEquals(0, db.count(ROUTE_FETCHES))
        }
    }

    private fun SQLiteConnection.count(table: String): Int = prepare("SELECT COUNT(*) FROM $table").use {
        it.step()
        it.getInt(0)
    }

    private companion object {
        const val TILES = "viewport_transit_cache_tiles"
        const val TILE_ITEMS = "viewport_transit_cache_items"
        const val PATTERNS = "route_pattern_cache"
        const val ROUTE_FETCHES = "route_pattern_route_fetches"
    }
}
