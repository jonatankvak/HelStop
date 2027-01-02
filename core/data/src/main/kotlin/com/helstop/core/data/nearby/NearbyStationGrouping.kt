package com.helstop.core.data.nearby

import com.helstop.core.model.NearbyTransitItem
import com.helstop.core.model.ServingPatternSummary
import com.helstop.core.model.TransitLocationKind
import com.helstop.core.model.TransitMode
import com.helstop.core.model.ViewportTransitItem
import com.helstop.core.model.groupByStation
import com.helstop.core.network.nearby.NetworkNearbyTransitEntry
import com.helstop.core.network.nearby.NetworkViewportTransitEntry

internal val NearestFirst: Comparator<NearbyTransitItem> = compareBy(
    NearbyTransitItem::walkingDistanceMeters,
    { it.location.name },
    { it.location.id },
)

internal val AlphabeticalByLocation: Comparator<ViewportTransitItem> = compareBy(
    { it.location.name },
    { it.location.id },
)

/** Applies **Station Grouping**. A **Station** is as far away as its nearest **Stop**. */
internal fun List<NetworkNearbyTransitEntry>.toNearbyTransitItems(): List<NearbyTransitItem> =
    groupByStation(
        locationOf = NetworkNearbyTransitEntry::location,
        parentStationOf = NetworkNearbyTransitEntry::parentStation,
    ).map { grouped ->
        NearbyTransitItem(
            location = grouped.location,
            walkingDistanceMeters = grouped.sourceItems.minOf(NetworkNearbyTransitEntry::walkingDistanceMeters),
        )
    }.sortedWith(NearestFirst)

/** Applies **Station Grouping** to viewport stops, merging serving patterns across child stops of a **Station**. */
internal fun List<NetworkViewportTransitEntry>.toViewportTransitItems(): List<ViewportTransitItem> =
    groupByStation(
        locationOf = NetworkViewportTransitEntry::location,
        parentStationOf = NetworkViewportTransitEntry::parentStation,
    ).map { grouped ->
        ViewportTransitItem(
            location = grouped.location,
            servingPatterns = mergeServingPatterns(grouped.sourceItems.flatMap { it.servingPatterns }),
        )
    }.sortedWith(AlphabeticalByLocation)

/** Deduplicates **Transit Locations** that appeared across adjacent spatial tiles while merging modes and patterns. */
internal fun List<ViewportTransitItem>.mergeViewportTransitItems(): List<ViewportTransitItem> {
    if (isEmpty()) return emptyList()
    val byId = linkedMapOf<String, MutableList<ViewportTransitItem>>()
    forEach { item -> byId.getOrPut(item.location.id) { mutableListOf() }.add(item) }
    return byId.values.map { group ->
        if (group.size == 1) {
            group.single()
        } else {
            val first = group.first()
            val mergedModes = linkedSetOf<TransitMode>()
            group.forEach { mergedModes.addAll(it.location.modes) }
            val kind = if (group.any { it.location.kind == TransitLocationKind.STATION }) {
                TransitLocationKind.STATION
            } else {
                first.location.kind
            }
            ViewportTransitItem(
                location = first.location.copy(kind = kind, modes = mergedModes),
                servingPatterns = mergeServingPatterns(group.flatMap(ViewportTransitItem::servingPatterns)),
            )
        }
    }.sortedWith(AlphabeticalByLocation)
}

private fun mergeServingPatterns(patterns: List<ServingPatternSummary>): List<ServingPatternSummary> {
    if (patterns.isEmpty()) return emptyList()
    val byCode = linkedMapOf<String, ServingPatternSummary>()
    patterns.forEach { pattern -> byCode.putIfAbsent(pattern.code, pattern) }
    return byCode.values.sortedWith(
        compareBy<ServingPatternSummary>(
            { it.route.mode.ordinal },
            { it.route.shortName },
            { it.directionId ?: Int.MAX_VALUE },
            { it.code },
        ),
    )
}
