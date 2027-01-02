package com.helstop.feature.explore

import com.helstop.core.data.nearby.NearbyTransitRepository
import com.helstop.core.data.territory.TerritoryRepository
import com.helstop.core.location.LocationRepository
import com.helstop.core.location.LocationState
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.GeoPoint
import com.helstop.core.model.HelsinkiCenter
import com.helstop.core.model.MapViewport
import com.helstop.core.model.Territory
import com.helstop.core.model.TransitMode
import com.helstop.core.model.ViewportTransitData
import com.helstop.core.model.ViewportTransitItem
import com.helstop.core.model.distanceMetersTo
import com.helstop.core.model.toBoundingBox
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val InitialViewportRadiusMeters = 800.0
private const val ReloadDistanceMeters = 100
private const val ViewportReloadDistanceMeters = 50
private const val ViewportSpanChangeThreshold = 0.10

private val InitialSearchBounds: GeoBounds = HelsinkiCenter.toBoundingBox(InitialViewportRadiusMeters)

/** Where the player is. [territory] is around the player, or central Helsinki in **City Preview**. */
internal data class ExploreLocation(
    val state: LocationState = LocationState.Locating,
    /** The player's position inside the **HSL Service Area**, or null in **City Preview**. */
    val userPosition: GeoPoint? = null,
    val territory: Territory? = null,
)

/**
 * Player location, visible map viewport, the **Transit Locations** loaded for the viewport,
 * and what the player picked from them. Every change returns a new snapshot so [ExploreAreaFeed]
 * can apply it atomically.
 */
internal data class ExploreArea(
    val location: ExploreLocation = ExploreLocation(),
    val viewport: MapViewport? = null,
    /** The **Territory** at the map center once a viewport is active, or null outside polygon boundaries. */
    val mapTerritory: Territory? = null,
    val isMapInServiceArea: Boolean = true,
    val nearbyTransitState: NearbyTransitUiState = NearbyTransitUiState.Loading,
    val modeFilter: TransitMode? = null,
    val selectedStopId: String? = null,
    val search: StopSearch = StopSearch(),
    private val loadedItems: List<ViewportTransitItem> = emptyList(),
    private val loadedBounds: GeoBounds = InitialSearchBounds,
) {
    val visibleItems: List<ViewportTransitItem> =
        if (modeFilter == null) loadedItems else loadedItems.filter { modeFilter in it.location.modes }

    /** The **Territory** shown in the HUD Territory Pill (tracks map center when the map is active). */
    val activeTerritory: Territory?
        get() = if (viewport != null) mapTerritory else location.territory

    /** Visual center of the active map viewport, or the player/Helsinki anchor before the map reports one. */
    val mapCenter: GeoPoint
        get() = viewport?.center ?: location.userPosition ?: HelsinkiCenter

    /** Follows the player; before the map emits its own viewport, also anchors the initial bbox search. */
    fun movedTo(location: ExploreLocation): ExploreArea {
        val moved = copy(location = location)
        if (viewport != null) return moved

        val center = location.userPosition ?: HelsinkiCenter
        val isAroundPlayer = location.userPosition != null
        val movedMeters = center.distanceMetersTo(search.bounds.center)
        // Let a running search finish during a fast ride, except when replacing the initial
        // HelsinkiCenter fallback with the player's first resolved GPS fix.
        val isFirstUserFix = isAroundPlayer && !search.isAroundPlayer
        val isShortMove = !isFirstUserFix &&
            location.state is LocationState.Fix &&
            movedMeters < InitialViewportRadiusMeters

        return when {
            movedMeters < ReloadDistanceMeters -> moved.copy(search = search.copy(isAroundPlayer = isAroundPlayer))
            isShortMove && search.isRunning -> moved
            else -> {
                val targetBounds = center.toBoundingBox(InitialViewportRadiusMeters)
                val searching = moved.copy(
                    search = search.next(
                        bounds = targetBounds,
                        isAroundPlayer = isAroundPlayer,
                        isFromViewport = false,
                        forceRefresh = false,
                    ),
                )
                // Stops loaded close by are still nearby, so they stay visible while reloading.
                if (center.distanceMetersTo(loadedBounds.center) >= InitialViewportRadiusMeters) {
                    searching.loading()
                } else {
                    searching
                }
            }
        }
    }

    /** Updates the visible map viewport and map-center **Territory**, reloading stops when the view changed enough. */
    fun viewportMovedTo(
        viewport: MapViewport,
        territory: Territory?,
        inServiceArea: Boolean,
    ): ExploreArea {
        val updated = copy(
            viewport = viewport,
            mapTerritory = territory,
            isMapInServiceArea = inServiceArea,
        )
        val hasCurrentStops = nearbyTransitState is NearbyTransitUiState.Content
        return when {
            !inServiceArea -> updated.copy(
                nearbyTransitState = NearbyTransitUiState.Empty,
                loadedItems = emptyList(),
                selectedStopId = null,
                search = search.cancelled(
                    bounds = viewport.bounds,
                    isAroundPlayer = location.userPosition != null,
                ),
            )
            hasCurrentStops && !shouldReloadViewport(search.bounds, viewport.bounds) ->
                updated.copy(search = search.copy(isFromViewport = true))
            else -> {
                val searching = updated.copy(
                    search = search.next(
                        bounds = viewport.bounds,
                        isAroundPlayer = location.userPosition != null,
                        isFromViewport = true,
                        forceRefresh = false,
                    ),
                )
                if (hasCurrentStops && viewport.bounds.intersects(loadedBounds)) searching else searching.loading()
            }
        }
    }

    fun retried(): ExploreArea {
        if (viewport != null && !isMapInServiceArea) return this
        val targetBounds = viewport?.bounds ?: search.bounds
        val searching = copy(
            search = search.next(
                bounds = targetBounds,
                isAroundPlayer = search.isAroundPlayer,
                isFromViewport = viewport != null,
                forceRefresh = true,
            ),
        )
        return if (nearbyTransitState is NearbyTransitUiState.Content) searching else searching.loading()
    }

    /** Applies the [result] of [finished], unless another search has replaced it. */
    fun loaded(finished: StopSearch, result: Result<ViewportTransitData>): ExploreArea {
        if (finished.number != search.number) return this
        val idle = copy(search = search.copy(isRunning = false))
        val shown = nearbyTransitState as? NearbyTransitUiState.Content
        val loaded = result.toNearbyTransitUiState()
        val showsSavedStops = loaded == NearbyTransitUiState.Content(StopsFreshness.OFFLINE) ||
            (result.isFailure && shown != null)
        val isRepeated = finished.forceRefresh && shown != null && shown.freshness != StopsFreshness.CURRENT
        val newState = when {
            !showsSavedStops -> loaded
            isRepeated -> NearbyTransitUiState.Content(StopsFreshness.STILL_OFFLINE)
            else -> NearbyTransitUiState.Content(StopsFreshness.OFFLINE)
        }
        return when {
            result.isSuccess -> idle.copy(
                nearbyTransitState = newState,
                loadedItems = result.getOrNull()?.items.orEmpty(),
                loadedBounds = finished.bounds,
            ).withoutHiddenSelection()

            // The stops already shown are better than none.
            shown != null -> idle.copy(nearbyTransitState = newState)

            else -> idle.copy(nearbyTransitState = newState, loadedItems = emptyList()).withoutHiddenSelection()
        }
    }

    fun withModeToggled(mode: TransitMode?): ExploreArea =
        copy(modeFilter = if (mode == modeFilter) null else mode).withoutHiddenSelection()

    private fun loading(): ExploreArea = copy(
        nearbyTransitState = NearbyTransitUiState.Loading,
        loadedItems = emptyList(),
        selectedStopId = null,
    )

    private fun withoutHiddenSelection(): ExploreArea =
        if (selectedStopId == null || visibleItems.any { it.location.id == selectedStopId }) {
            this
        } else {
            copy(selectedStopId = null)
        }
}

private fun shouldReloadViewport(previous: GeoBounds, next: GeoBounds): Boolean {
    if (previous.center.distanceMetersTo(next.center) >= ViewportReloadDistanceMeters) return true
    val latChange = relativeSpanChange(previous.latitudeSpan, next.latitudeSpan)
    val lonChange = relativeSpanChange(previous.longitudeSpan, next.longitudeSpan)
    return latChange >= ViewportSpanChangeThreshold || lonChange >= ViewportSpanChangeThreshold
}

private fun relativeSpanChange(previous: Double, next: Double): Double {
    val baseline = previous.coerceAtLeast(1e-6)
    return abs(next - previous) / baseline
}

/** The last viewport bbox search for stops. */
internal data class StopSearch(
    val bounds: GeoBounds = InitialSearchBounds,
    val isAroundPlayer: Boolean = false,
    val isFromViewport: Boolean = false,
    val forceRefresh: Boolean = false,
    /** Tells searches apart, also when the player retries at the same viewport. */
    val number: Int = 0,
    val isRunning: Boolean = true,
) {
    fun next(
        bounds: GeoBounds,
        isAroundPlayer: Boolean,
        isFromViewport: Boolean,
        forceRefresh: Boolean,
    ) = StopSearch(
        bounds = bounds,
        isAroundPlayer = isAroundPlayer,
        isFromViewport = isFromViewport,
        forceRefresh = forceRefresh,
        number = number + 1,
    )

    /** Advances [number] so `collectLatest` cancels any in-flight load without starting a new one. */
    fun cancelled(
        bounds: GeoBounds,
        isAroundPlayer: Boolean,
    ) = StopSearch(
        bounds = bounds,
        isAroundPlayer = isAroundPlayer,
        isFromViewport = true,
        forceRefresh = false,
        number = number + 1,
        isRunning = false,
    )
}

/**
 * Tracks the player's real GPS location and the visible map viewport, keeping visible **Transit Locations**
 * and the map-center **Territory** loaded. Everything runs in [scope], and every function can be called
 * from any thread.
 */
internal class ExploreAreaFeed(
    scope: CoroutineScope,
    private val locationRepository: LocationRepository,
    private val nearbyTransitRepository: NearbyTransitRepository,
    private val territoryRepository: TerritoryRepository,
) {
    private val mutableArea = MutableStateFlow(ExploreArea())

    /**
     * Location is observed only while this is collected. The value stays current without a collector: it keeps the last
     * location, viewport, loaded stops, and player choices.
     */
    val area: StateFlow<ExploreArea> = mutableArea.asStateFlow()

    /** Signals that [ExploreArea.search] may be new; collecting [mutableArea] would keep location updates on. */
    private val searchChanges = Channel<Unit>(Channel.CONFLATED).apply { trySend(Unit) }

    /** Latest settled viewport emitted by the map. */
    private val viewportChanges = Channel<MapViewport>(Channel.CONFLATED)

    init {
        scope.launch {
            mutableArea.subscriptionCount
                .map { it > 0 }
                .distinctUntilChanged()
                .collectLatest { isCollected -> if (isCollected) followPlayer() }
        }
        scope.launch {
            viewportChanges.receiveAsFlow()
                .collectLatest(::applyViewport)
        }
        scope.launch {
            searchChanges.receiveAsFlow()
                .map { mutableArea.value.search }
                .distinctUntilChangedBy(StopSearch::number)
                .collectLatest(::load)
        }
    }

    /** Called when `TransitMap` settles on a new visible rectangle and zoom level. */
    fun onViewportChanged(viewport: MapViewport) {
        viewportChanges.trySend(viewport)
    }

    /** Loads again without the cache. Stops already shown stay visible until the new ones arrive. */
    fun retry() {
        mutableArea.update(ExploreArea::retried)
        searchChanges.trySend(Unit)
    }

    /** Shows only [mode]. Null, or the mode already selected, shows every mode again. */
    fun selectMode(mode: TransitMode?) {
        mutableArea.update { it.withModeToggled(mode) }
    }

    fun selectStop(stopId: String?) {
        mutableArea.update { it.copy(selectedStopId = stopId) }
    }

    private suspend fun followPlayer() {
        val lastState = mutableArea.value.location.state
        locationRepository.observeLocation()
            // Observing again starts with Locating, so keep the last fix until something new arrives.
            .dropWhile { it == LocationState.Locating && lastState is LocationState.Fix }
            .onEach { state ->
                val location = locate(state)
                mutableArea.update { it.movedTo(location) }
                searchChanges.trySend(Unit)
            }
            .catch { error -> logStreamFailure("location", error) }
            .collect()
    }

    private suspend fun applyViewport(viewport: MapViewport) {
        val located = territoryRepository.locateInServiceArea(viewport.center)
        mutableArea.update { area ->
            area.viewportMovedTo(
                viewport = viewport,
                territory = located?.territory,
                inServiceArea = located != null,
            )
        }
        searchChanges.trySend(Unit)
    }

    /** Resolves [state] once for everything Explore shows. */
    private suspend fun locate(state: LocationState): ExploreLocation {
        val player = (state as? LocationState.Fix)?.let { territoryRepository.locateInServiceArea(it.position) }
        return ExploreLocation(
            state = state,
            userPosition = player?.position,
            territory = (player ?: territoryRepository.locateInServiceArea(HelsinkiCenter))?.territory,
        )
    }

    private suspend fun load(search: StopSearch) {
        if (!search.isRunning) return
        val result = nearbyTransitRepository.getTransitInBounds(
            bounds = search.bounds,
            forceRefresh = search.forceRefresh,
        )
        mutableArea.update { it.loaded(search, result) }
    }
}
