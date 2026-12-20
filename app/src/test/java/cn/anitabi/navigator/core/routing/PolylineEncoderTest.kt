package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Test

class PolylineEncoderTest {
    /** The example from the published description of the format. */
    private val reference = listOf(GeoPoint(38.5, -120.2), GeoPoint(40.7, -120.95), GeoPoint(43.252, -126.453))

    @Test
    fun `the published example is encoded as published`() {
        assertEquals("_p~iF~ps|U_ulLnnqC_mqNvxq`@", PolylineEncoder.encode(reference))
        assertEquals("", PolylineEncoder.encode(emptyList()))
    }

    @Test
    fun `what is encoded can be read back`() {
        val precise = listOf(GeoPoint(35.123456, 139.654321), GeoPoint(-33.000001, -70.999999), GeoPoint(0.0, 180.0))
        assertEquals(precise, PolylineDecoder.decode(PolylineEncoder.encode(precise, 6), 6))
        assertEquals(reference, PolylineDecoder.decode(PolylineEncoder.encode(reference), 5))
    }

    @Test
    fun `seven digits east of 107 degrees are read without running over`() {
        val expected = listOf(GeoPoint(35.1234567, 139.7654321), GeoPoint(35.0, -60.2345679))
        assertEquals(expected, PolylineDecoder.decode("m_t||Sar`yhrAlgjjA~~huevB", 7))
    }
}
