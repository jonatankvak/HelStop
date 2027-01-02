package com.helstop.feature.explore

import com.helstop.core.data.nearby.NearbyTransitFailure
import com.helstop.core.model.ViewportTransitData

sealed interface NearbyTransitUiState {
    data object Loading : NearbyTransitUiState

    /** The stops are on [ExploreUiState.stops]; this tells how current they are. */
    data class Content(
        val freshness: StopsFreshness = StopsFreshness.CURRENT,
    ) : NearbyTransitUiState

    data object Empty : NearbyTransitUiState

    /**
     * @property isInternetProblem true when the phone could not reach the server; false for every other failure.
     */
    data class Error(
        val isInternetProblem: Boolean,
    ) : NearbyTransitUiState
}

enum class StopsFreshness {
    CURRENT,
    OFFLINE,

    /** The player asked to refresh while offline, and it still could not reach the server. */
    STILL_OFFLINE,
}

internal fun Result<ViewportTransitData>.toNearbyTransitUiState(): NearbyTransitUiState = fold(
    onSuccess = { data ->
        when {
            data.items.isEmpty() -> NearbyTransitUiState.Empty
            data.isOfflineFallback -> NearbyTransitUiState.Content(StopsFreshness.OFFLINE)
            else -> NearbyTransitUiState.Content()
        }
    },
    onFailure = { NearbyTransitUiState.Error(isInternetProblem = it is NearbyTransitFailure.Connection) },
)
