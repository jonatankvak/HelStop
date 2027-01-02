package com.helstop.core.database.cache

interface ViewportTransitApiCache {
    /**
     * Returns non-expired cached tiles for [keys] (evicting any expired ones) and updates their
     * LRU access timestamp.
     */
    suspend fun getTiles(
        keys: Set<ViewportTransitTileKey>,
        minFetchedAtEpochMillis: Long,
        accessedAtEpochMillis: Long,
    ): Map<ViewportTransitTileKey, CachedViewportTransitTile>

    /** Replaces [tiles] and prunes expired tiles and entries beyond [maxTiles] by LRU order. */
    suspend fun putTiles(
        tiles: List<CachedViewportTransitTile>,
        minFetchedAtEpochMillis: Long,
        maxTiles: Int,
    )
}
