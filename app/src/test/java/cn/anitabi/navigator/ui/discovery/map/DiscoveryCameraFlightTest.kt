package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryCameraFlightTest {
    private val tokyo = GeoPoint(35.6812, 139.7671)
    /** About 1 km away from [tokyo]. */
    private val nearby = GeoPoint(35.6900, 139.7700)
    private val osaka = GeoPoint(34.7025, 135.4959)
    private val saoPaulo = GeoPoint(-23.55, -46.63)

    @Test fun reducedMotionPlansNoFlight() {
        assertTrue(planDiscoveryFlight(request(tokyo, 15f, osaka, 16f), motionEnabled = false).isEmpty())
    }

    @Test fun nearbyTargetIsOneSmoothMove() {
        val legs = planDiscoveryFlight(request(tokyo, 14f, nearby, 16f), motionEnabled = true)
        assertEquals(1, legs.size)
        assertEquals(nearby, legs.single().center)
        assertEquals(16f, legs.single().zoom)
        assertTrue(legs.single().durationMillis in FLIGHT_SHORT_MIN_MILLIS..FLIGHT_SHORT_MAX_MILLIS)
    }

    @Test fun zoomingFromACountryViewStaysOneMoveAndTakesLonger() {
        val legs = planDiscoveryFlight(request(GeoPoint(37.0, 138.0), 4.5f, tokyo, 16f), motionEnabled = true)
        assertEquals(1, legs.size)
        assertEquals(FLIGHT_SHORT_MAX_MILLIS, legs.single().durationMillis)
    }

    @Test fun farTargetZoomsOutToShowBothEndsThenIn() {
        val legs = planDiscoveryFlight(request(tokyo, 15f, osaka, 16f), motionEnabled = true)
        assertEquals(2, legs.size)
        val (bridge, arrival) = legs
        assertTrue(bridge.zoom < 15f)
        assertEquals(worldMidpoint(tokyo, osaka), bridge.center)
        val bothEndsSpan = worldDistance(tokyo, osaka) * WORLD_AT_ZERO * 2.0.pow(bridge.zoom.toDouble())
        assertTrue("both ends fit at the bridge: $bothEndsSpan", bothEndsSpan <= VIEWPORT)
        assertEquals(osaka, arrival.center)
        assertEquals(16f, arrival.zoom)
        assertEquals(FLIGHT_BRIDGE_OUT_MILLIS, bridge.durationMillis)
        assertEquals(FLIGHT_BRIDGE_IN_MILLIS, arrival.durationMillis)
    }

    @Test fun bridgeNeverGoesBelowTheMapsMinimumZoom() {
        val legs = planDiscoveryFlight(request(tokyo, 15f, saoPaulo, 16f, minZoom = 3f), motionEnabled = true)
        assertEquals(3f, legs.first().zoom)
    }

    @Test fun unmeasuredScaleFallsBackToNoFlight() {
        val legs = planDiscoveryFlight(request(tokyo, 15f, osaka, 16f).copy(worldPixelsAtZoomZero = 0.0), motionEnabled = true)
        assertTrue(legs.isEmpty())
    }

    private fun request(start: GeoPoint, startZoom: Float, end: GeoPoint, endZoom: Float, minZoom: Float = 2f) =
        DiscoveryFlightRequest(start, startZoom, end, endZoom, VIEWPORT, WORLD_AT_ZERO, minZoom)

    private companion object {
        const val WORLD_AT_ZERO = 256.0 * 2.75
        const val VIEWPORT = 1_000f
    }
}
