package com.helstop.core.database.cache.internal

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(
    tableName = "viewport_transit_cache_tiles",
    indices = [
        Index(value = ["fetchedAtEpochMillis"]),
        Index(value = ["lastAccessedAtEpochMillis"]),
    ],
)
internal data class ViewportTransitCacheTileEntity(
    @PrimaryKey val tileKey: String,
    val tileLat: Int,
    val tileLon: Int,
    val fetchedAtEpochMillis: Long,
    val lastAccessedAtEpochMillis: Long,
)

@Entity(
    tableName = "viewport_transit_cache_items",
    foreignKeys = [
        ForeignKey(
            entity = ViewportTransitCacheTileEntity::class,
            parentColumns = ["tileKey"],
            childColumns = ["tileKey"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["tileKey"])],
)
internal data class ViewportTransitCacheItemEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val tileKey: String,
    val sequenceIndex: Int,
    val locationId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val kind: String,
    val modesCsv: String,
    val servingPatternsJson: String,
)

internal data class ViewportTransitCacheTileWithItems(
    @Embedded val tile: ViewportTransitCacheTileEntity,
    @Relation(
        parentColumn = "tileKey",
        entityColumn = "tileKey",
    )
    val items: List<ViewportTransitCacheItemEntity>,
)
