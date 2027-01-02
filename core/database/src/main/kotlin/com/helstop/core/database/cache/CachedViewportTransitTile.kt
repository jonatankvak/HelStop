package com.helstop.core.database.cache

import com.helstop.core.model.ViewportTransitItem

/** Key for one spatial tile in the Explore viewport stop **API Cache**. */
data class ViewportTransitTileKey(
    val tileLat: Int,
    val tileLon: Int,
) {
    val storageKey: String
        get() = "$tileLat:$tileLon"
}

/** One spatial tile of **Transit Locations** (after **Station Grouping**) stored in the **API Cache**. */
data class CachedViewportTransitTile(
    val key: ViewportTransitTileKey,
    val fetchedAtEpochMillis: Long,
    val items: List<ViewportTransitItem>,
)
