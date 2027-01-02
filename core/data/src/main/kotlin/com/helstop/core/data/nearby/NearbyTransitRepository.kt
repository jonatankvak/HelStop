package com.helstop.core.data.nearby

import com.helstop.core.model.GeoBounds
import com.helstop.core.model.NearbyTransitData
import com.helstop.core.model.ViewportTransitData

interface NearbyTransitRepository {
    /** The **Transit Locations** within [radiusMeters], after **Station Grouping**, nearest first. */
    suspend fun getNearbyTransit(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int,
        forceRefresh: Boolean = false,
    ): Result<NearbyTransitData>

    /** The **Transit Locations** inside [bounds], after **Station Grouping**, with serving route patterns. */
    suspend fun getTransitInBounds(
        bounds: GeoBounds,
        forceRefresh: Boolean = false,
    ): Result<ViewportTransitData>
}
