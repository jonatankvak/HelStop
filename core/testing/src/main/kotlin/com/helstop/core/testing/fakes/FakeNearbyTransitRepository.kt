package com.helstop.core.testing.fakes

import com.helstop.core.data.nearby.NearbyTransitRepository
import com.helstop.core.model.GeoBounds
import com.helstop.core.model.NearbyTransitData
import com.helstop.core.model.ViewportTransitData
import com.helstop.core.model.ViewportTransitItem

data class NearbyTransitRequest(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    val forceRefresh: Boolean,
)

data class ViewportTransitRequest(
    val bounds: GeoBounds,
    val forceRefresh: Boolean,
)

class FakeNearbyTransitRepository(
    defaultResponse: Result<NearbyTransitData> = Result.success(NearbyTransitData(emptyList())),
    queuedResponses: List<Result<NearbyTransitData>> = emptyList(),
    defaultViewportResponse: Result<ViewportTransitData>? = null,
    queuedViewportResponses: List<Result<ViewportTransitData>> = emptyList(),
) : NearbyTransitRepository {
    private val lock = Any()
    private var defaultResponse: Result<NearbyTransitData> = defaultResponse
    private val responseQueue = ArrayDeque(queuedResponses)
    private var defaultViewportResponse: Result<ViewportTransitData>? = defaultViewportResponse
    private val viewportResponseQueue = ArrayDeque(queuedViewportResponses)

    private val _requests = mutableListOf<NearbyTransitRequest>()
    val requests: List<NearbyTransitRequest>
        get() = synchronized(lock) { _requests.toList() }

    private val _viewportRequests = mutableListOf<ViewportTransitRequest>()
    val viewportRequests: List<ViewportTransitRequest>
        get() = synchronized(lock) { _viewportRequests.toList() }

    val forceRefreshCalls: List<Boolean>
        get() = synchronized(lock) {
            if (_viewportRequests.isNotEmpty()) {
                _viewportRequests.map(ViewportTransitRequest::forceRefresh)
            } else {
                _requests.map(NearbyTransitRequest::forceRefresh)
            }
        }

    fun setDefaultResponse(response: Result<NearbyTransitData>) {
        synchronized(lock) {
            defaultResponse = response
            defaultViewportResponse = null
        }
    }

    fun setDefaultViewportResponse(response: Result<ViewportTransitData>) {
        synchronized(lock) {
            defaultViewportResponse = response
        }
    }

    fun enqueueResponse(response: Result<NearbyTransitData>) {
        synchronized(lock) {
            responseQueue.addLast(response)
        }
    }

    fun enqueueResponses(responses: List<Result<NearbyTransitData>>) {
        synchronized(lock) {
            responseQueue.addAll(responses)
        }
    }

    fun enqueueViewportResponse(response: Result<ViewportTransitData>) {
        synchronized(lock) {
            viewportResponseQueue.addLast(response)
        }
    }

    override suspend fun getNearbyTransit(
        latitude: Double,
        longitude: Double,
        radiusMeters: Int,
        forceRefresh: Boolean,
    ): Result<NearbyTransitData> = synchronized(lock) {
        _requests += NearbyTransitRequest(
            latitude = latitude,
            longitude = longitude,
            radiusMeters = radiusMeters,
            forceRefresh = forceRefresh,
        )
        responseQueue.removeFirstOrNull() ?: defaultResponse
    }

    override suspend fun getTransitInBounds(
        bounds: GeoBounds,
        forceRefresh: Boolean,
    ): Result<ViewportTransitData> = synchronized(lock) {
        _viewportRequests += ViewportTransitRequest(
            bounds = bounds,
            forceRefresh = forceRefresh,
        )
        viewportResponseQueue.removeFirstOrNull()
            ?: defaultViewportResponse
            ?: (responseQueue.removeFirstOrNull() ?: defaultResponse).map { data ->
                ViewportTransitData(
                    items = data.items.map { item -> ViewportTransitItem(location = item.location) },
                    isOfflineFallback = data.isOfflineFallback,
                )
            }
    }
}
