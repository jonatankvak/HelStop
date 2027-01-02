package com.helstop.core.database.cache

import com.helstop.core.model.RoutePattern

/** One cached **Route Pattern** stored in the disposable **API Cache**. */
data class CachedRoutePattern(
    val pattern: RoutePattern,
    val fetchedAtEpochMillis: Long,
)
