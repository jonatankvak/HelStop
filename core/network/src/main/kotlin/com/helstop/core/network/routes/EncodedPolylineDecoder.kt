package com.helstop.core.network.routes

import com.helstop.core.model.GeoPoint

private const val POLYLINE_PRECISION = 1e5
private const val ASCII_OFFSET = 63
private const val FIVE_BIT_MASK = 0x1f
private const val CONTINUATION_BIT = 0x20
private const val MAX_SHIFT_BITS = 30

/**
 * Decodes a Google-encoded polyline string (Digitransit `Polyline`, precision `1e5`) into
 * [GeoPoint] coordinates. Returns null when [encoded] is malformed or produces out-of-range
 * coordinates.
 */
internal fun decodeEncodedPolyline(encoded: String): List<GeoPoint>? {
    if (encoded.isEmpty()) return emptyList()
    val points = ArrayList<GeoPoint>()
    var index = 0
    var latE5 = 0
    var lonE5 = 0
    var valid = true

    while (index < encoded.length && valid) {
        val dLat = readNextDelta(encoded, index)
        val dLon = dLat?.let { readNextDelta(encoded, it.nextIndex) }
        if (dLat == null || dLon == null) {
            valid = false
        } else {
            latE5 += dLat.delta
            lonE5 += dLon.delta
            index = dLon.nextIndex
            val lat = latE5 / POLYLINE_PRECISION
            val lon = lonE5 / POLYLINE_PRECISION
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                points.add(GeoPoint(latitude = lat, longitude = lon))
            } else {
                valid = false
            }
        }
    }

    return if (valid) points else null
}

private data class DecodedDelta(val delta: Int, val nextIndex: Int)

private fun readNextDelta(encoded: String, startIndex: Int): DecodedDelta? {
    var index = startIndex
    var result = 0
    var shift = 0
    var complete = false
    var failed = false

    while (!complete && !failed) {
        val byteValue = if (index < encoded.length && shift <= MAX_SHIFT_BITS) {
            encoded[index].code - ASCII_OFFSET
        } else {
            -1
        }
        if (byteValue < 0) {
            failed = true
        } else {
            index++
            result = result or ((byteValue and FIVE_BIT_MASK) shl shift)
            shift += 5
            complete = byteValue < CONTINUATION_BIT
        }
    }

    val delta = if ((result and 1) != 0) (result ushr 1).inv() else (result ushr 1)
    return if (complete) DecodedDelta(delta = delta, nextIndex = index) else null
}
