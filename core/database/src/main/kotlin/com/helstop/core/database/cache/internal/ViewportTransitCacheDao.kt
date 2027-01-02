package com.helstop.core.database.cache.internal

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
internal interface ViewportTransitCacheDao {
    @Transaction
    @Query("SELECT * FROM viewport_transit_cache_tiles WHERE tileKey IN (:tileKeys)")
    suspend fun getTilesWithItems(tileKeys: List<String>): List<ViewportTransitCacheTileWithItems>

    @Query(
        "UPDATE viewport_transit_cache_tiles " +
            "SET lastAccessedAtEpochMillis = :accessedAtEpochMillis " +
            "WHERE tileKey IN (:tileKeys)",
    )
    suspend fun touchTiles(
        tileKeys: List<String>,
        accessedAtEpochMillis: Long,
    )

    @Query("DELETE FROM viewport_transit_cache_tiles WHERE tileKey IN (:tileKeys)")
    suspend fun deleteTiles(tileKeys: List<String>)

    @Query("DELETE FROM viewport_transit_cache_tiles WHERE fetchedAtEpochMillis < :minFetchedAtEpochMillis")
    suspend fun deleteExpiredTiles(minFetchedAtEpochMillis: Long)

    @Query(
        "DELETE FROM viewport_transit_cache_tiles WHERE tileKey NOT IN (" +
            "SELECT tileKey FROM viewport_transit_cache_tiles " +
            "ORDER BY lastAccessedAtEpochMillis DESC, fetchedAtEpochMillis DESC, tileKey ASC " +
            "LIMIT :maxTiles)",
    )
    suspend fun trimToMaxTiles(maxTiles: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTiles(tiles: List<ViewportTransitCacheTileEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertItems(items: List<ViewportTransitCacheItemEntity>)

    @Transaction
    suspend fun getOrEvictExpiredTiles(
        tileKeys: List<String>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): List<ViewportTransitCacheTileWithItems> {
        val found = if (tileKeys.isEmpty()) emptyList() else getTilesWithItems(tileKeys)
        val (valid, expired) = found.partition { it.tile.fetchedAtEpochMillis >= minFetchedAtEpochMillis }
        if (expired.isNotEmpty()) {
            deleteTiles(expired.map { it.tile.tileKey })
        }
        if (valid.isNotEmpty()) {
            touchTiles(valid.map { it.tile.tileKey }, accessedAtEpochMillis)
        }
        return valid
    }

    @Transaction
    suspend fun replaceAndPrune(
        tiles: List<ViewportTransitCacheTileEntity>,
        items: List<ViewportTransitCacheItemEntity>,
        minFetchedAtEpochMillis: Long,
        maxTiles: Int,
    ) {
        if (tiles.isNotEmpty()) {
            deleteTiles(tiles.map(ViewportTransitCacheTileEntity::tileKey))
            insertTiles(tiles)
            if (items.isNotEmpty()) {
                insertItems(items)
            }
        }
        deleteExpiredTiles(minFetchedAtEpochMillis)
        trimToMaxTiles(maxTiles)
    }
}
