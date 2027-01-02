package com.helstop.core.network.nearby

import com.helstop.core.model.GeoBounds

interface NearbyTransitRemoteSource {
    suspend fun getNearbyTransit(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int,
    ): NetworkNearbyTransitData

    /** Fetches all **Stops** and **Stations** within [bounds], along with serving route patterns. */
    suspend fun getViewportTransit(bounds: GeoBounds): NetworkViewportTransitData
}
