package com.helstop.core.network.routes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EncodedPolylineDecoderTest {
    @Test
    fun decodesStandardPrecisionFivePolyline() {
        // Canonical Google polyline example: (38.5, -120.2), (40.7, -120.95), (43.252, -126.453)
        val decoded = decodeEncodedPolyline("_p~iF~ps|U_ulLnnqC_mqNvxq`@")

        assertNotNull(decoded)
        val points = checkNotNull(decoded)
        assertEquals(3, points.size)
        assertEquals(38.5, points[0].latitude, 1e-5)
        assertEquals(-120.2, points[0].longitude, 1e-5)
        assertEquals(40.7, points[1].latitude, 1e-5)
        assertEquals(-120.95, points[1].longitude, 1e-5)
        assertEquals(43.252, points[2].latitude, 1e-5)
        assertEquals(-126.453, points[2].longitude, 1e-5)
    }

    @Test
    fun emptyStringReturnsEmptyList() {
        assertEquals(emptyList<Any>(), decodeEncodedPolyline(""))
    }

    @Test
    fun truncatedPolylineReturnsNull() {
        assertNull(decodeEncodedPolyline("_p~iF"))
    }
}
