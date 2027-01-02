package com.helstop.core.model

/** Result of loading **Transit Locations** for the visible map viewport. */
data class ViewportTransitData(
    val items: List<ViewportTransitItem>,
    /** The [items] came from stale cache or **Bundled Fallback** because current data could not be loaded. */
    val isOfflineFallback: Boolean = false,
)

/** A **Transit Location** in the visible Explore viewport together with its serving route patterns. */
data class ViewportTransitItem(
    val location: TransitLocation,
    val servingPatterns: List<ServingPatternSummary> = emptyList(),
)
