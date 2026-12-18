package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.routing.TourOptimizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic coordinates on a made-up clock. */
class LocationFusionTest {
    private val start = GeoPoint(35.0, 135.0)

    private fun gps(at: GeoPoint, millis: Long, accuracy: Double = 5.0) =
        LiveFix(at, accuracy, millis, LocationOrigin.PLATFORM_GPS)

    private fun network(at: GeoPoint, millis: Long, accuracy: Double = 30.0) =
        LiveFix(at, accuracy, millis, LocationOrigin.PLATFORM_NETWORK)

    private fun east(meters: Double) = LocationFusion.moved(start, meters, 0.0)

    private fun distance(state: FusionState?, to: GeoPoint) = TourOptimizer.haversineMeters(state!!.fix.coordinate, to)

    @Test fun firstSampleIsThePosition() {
        val state = LocationFusion.fuse(null, gps(start, 1_000), 1_000)
        assertEquals(start, state!!.fix.coordinate)
        assertEquals(5.0, state.fix.accuracyMeters, 0.001)
        assertEquals(LocationOrigin.PLATFORM_GPS, state.fix.origin)
    }

    @Test fun sampleOlderThanTenSecondsIsLeftOut() {
        assertNull(LocationFusion.fuse(null, gps(start, 1_000), 11_001))
        val state = LocationFusion.fuse(null, gps(start, 20_000), 20_000)
        assertSame(state, LocationFusion.fuse(state, gps(east(40.0), 9_000), 20_000))
    }

    @Test fun sampleWithoutAUsableAccuracyIsLeftOutOrTakenAsCoarse() {
        assertNull(LocationFusion.fuse(null, gps(start, 1_000, accuracy = Double.NaN), 1_000))
        val unknown = LocationFusion.fuse(null, gps(start, 1_000, accuracy = Double.POSITIVE_INFINITY), 1_000)
        assertEquals(100.0, unknown!!.fix.accuracyMeters, 0.001)
    }

    @Test fun coarseSampleNearbyBarelyMovesAPrecisePosition() {
        var state = LocationFusion.fuse(null, gps(start, 0), 0)
        state = LocationFusion.fuse(state, gps(start, 1_000), 1_000)
        state = LocationFusion.fuse(state, network(east(25.0), 1_100), 1_100)
        assertTrue(distance(state, start) < 2.0)
        assertEquals(LocationOrigin.PLATFORM_GPS, state!!.fix.origin)
    }

    @Test fun coarseSampleFarAwayIsTurnedAwayWhileSatellitesStillReport() {
        var state = LocationFusion.fuse(null, gps(start, 0), 0)
        for (second in 1..10) {
            state = LocationFusion.fuse(state, gps(start, second * 1_000L), second * 1_000L)
            state = LocationFusion.fuse(state, network(east(400.0), second * 1_000L + 100), second * 1_000L + 100)
        }
        assertTrue(distance(state, start) < 1.0)
    }

    @Test fun coarseSourceTakesOverOnceThePreciseOneGoesQuiet() {
        var state = LocationFusion.fuse(null, gps(start, 0), 0)
        val away = east(400.0)
        for (second in 1..3) state = LocationFusion.fuse(state, network(away, second * 1_000L), second * 1_000L)
        assertTrue(distance(state, away) < 5.0)
        assertEquals(LocationOrigin.PLATFORM_NETWORK, state!!.fix.origin)
    }

    @Test fun preciseSampleFarAwayIsBelievedAtOnce() {
        var state = LocationFusion.fuse(null, network(start, 0, accuracy = 80.0), 0)
        state = LocationFusion.fuse(state, gps(east(600.0), 1_000), 1_000)
        assertTrue(distance(state, east(600.0)) < 5.0)
    }

    @Test fun positionKeepsUpWithATrain() {
        var state: FusionState? = null
        val speed = 80.0
        for (second in 0..30) {
            state = LocationFusion.fuse(state, gps(east(speed * second), second * 1_000L), second * 1_000L)
            if (second >= 2) assertTrue("second $second", distance(state, east(speed * second)) < 10.0)
        }
        assertEquals(speed, state!!.speedMetersPerSecond, 1.0)
    }

    @Test fun steadyMovementIsFollowedWithoutTrailingStallingOrLeaping() {
        var state: FusionState? = null
        val speed = 11.0
        var previous = start
        for (second in 0..40) {
            val before = state
            state = LocationFusion.fuse(state, gps(east(speed * second), second * 1_000L), second * 1_000L)
            assertTrue("second $second was turned away", state !== before)
            if (second >= 4) {
                assertTrue("second $second trails", distance(state, east(speed * second)) < 2.0)
                val step = TourOptimizer.haversineMeters(previous, state!!.fix.coordinate)
                assertTrue("second $second moved $step m", step in 9.0..13.0)
            }
            previous = state!!.fix.coordinate
        }
        assertEquals(speed, state!!.speedMetersPerSecond, 0.5)
    }

    @Test fun aWalkWithNoisySamplesStaysWithinTheNoise() {
        var state: FusionState? = null
        val noise = listOf(3.0, -2.0, 4.0, -3.0, 1.0, -4.0, 2.0, -1.0, 3.0, -3.0)
        for (second in 0..59) {
            val truth = 1.4 * second
            state = LocationFusion.fuse(state, gps(east(truth + noise[second % noise.size]), second * 1_000L), second * 1_000L)
            if (second >= 10) assertTrue("second $second", distance(state, east(truth)) < 4.0)
        }
    }

    @Test fun stoppingAfterMovingSettlesWhereThePhoneStopped() {
        var state: FusionState? = null
        val stoppedAt = east(11.0 * 20)
        for (second in 0..35) {
            val truth = east(11.0 * minOf(second, 20))
            state = LocationFusion.fuse(state, gps(truth, second * 1_000L), second * 1_000L)
            assertTrue("second $second overshoots", distance(state, truth) < 8.0)
        }
        assertTrue(distance(state, stoppedAt) < 1.0)
        assertTrue(state!!.speedMetersPerSecond < 0.5)
    }

    @Test fun aLeapSaysNothingAboutTheSpeed() {
        var state = LocationFusion.fuse(null, network(start, 0, accuracy = 80.0), 0)
        state = LocationFusion.fuse(state, gps(east(600.0), 1_000), 1_000)
        assertEquals(0.0, state!!.speedMetersPerSecond, 0.001)
        state = LocationFusion.fuse(state, gps(east(600.0), 2_000), 2_000)
        assertTrue(distance(state, east(600.0)) < 1.0)
    }

    @Test fun oneCoarseSampleDoesNotMakeAPositionSatellitesStillRenewLookCoarse() {
        var state: FusionState? = null
        listOf(4.0, 4.2, 4.1, 4.3).forEachIndexed { second, accuracy ->
            state = LocationFusion.fuse(state, gps(start, second * 1_000L, accuracy), second * 1_000L)
        }
        // The best sample is now more than three seconds old, and a coarse one arrives nearby.
        state = LocationFusion.fuse(state, network(east(20.0), 3_400, accuracy = 80.0), 3_400)
        assertEquals(4.1, state!!.floor.accuracyMeters, 0.01)
        assertTrue(state.fix.accuracyMeters < 10.0)
    }

    @Test fun theAccuracyFallsToTheCoarseSourceOnceThePreciseOneHasGoneQuiet() {
        var state = LocationFusion.fuse(null, gps(start, 0, accuracy = 4.0), 0)
        for (second in 1..8) {
            state = LocationFusion.fuse(state, network(start, second * 1_000L, accuracy = 80.0), second * 1_000L)
        }
        assertEquals(80.0, state!!.fix.accuracyMeters, 0.01)
    }

    @Test fun aLateSampleFromASlowerSourceDoesNotPullAMovingPhoneBack() {
        var state: FusionState? = null
        val speed = 11.0
        for (second in 0..20) {
            state = LocationFusion.fuse(state, gps(east(speed * second), second * 1_000L), second * 1_000L)
        }
        val before = state!!.fix.coordinate
        // Reported now, but measured 800 ms ago, where the phone then was.
        val late = LiveFix(east(speed * 19.2), 5.0, 19_200, LocationOrigin.GOOGLE_FUSED)
        state = LocationFusion.fuse(state, late, 20_050)
        assertTrue(TourOptimizer.haversineMeters(before, state!!.fix.coordinate) < 0.5)
        assertEquals(20_000L, state.fix.elapsedRealtimeMillis)
    }

    @Test fun samplesOfTwoSourcesInTheSameInstantAreBothWeighed() {
        var state = LocationFusion.fuse(null, gps(start, 0), 0)
        state = LocationFusion.fuse(state, gps(start, 1_000), 1_000)
        val before = state!!.positionVariance
        state = LocationFusion.fuse(state, LiveFix(start, 5.0, 1_000, LocationOrigin.GOOGLE_FUSED), 1_000)
        assertTrue(state!!.positionVariance < before)
        assertEquals(start.latitude, state.fix.coordinate.latitude, 1e-9)
    }

    @Test fun standingStillAveragesTheNoiseAway() {
        var state: FusionState? = null
        val noise = listOf(4.0, -3.0, 5.0, -4.0, 2.0, -5.0, 3.0, -2.0, 4.0, -4.0)
        noise.forEachIndexed { index, meters ->
            state = LocationFusion.fuse(state, gps(east(meters), index * 1_000L), index * 1_000L)
        }
        assertTrue(distance(state, start) < 3.0)
        assertEquals(5.0, state!!.fix.accuracyMeters, 0.001)
    }

    @Test fun repeatedCoarseSamplesNeverClaimToBePrecise() {
        var state: FusionState? = null
        for (second in 0..30) state = LocationFusion.fuse(state, network(start, second * 1_000L, accuracy = 100.0), second * 1_000L)
        assertEquals(100.0, state!!.fix.accuracyMeters, 0.001)
    }

    @Test fun offsetAndMoveAgreeAcrossTheDateLine() {
        val from = GeoPoint(10.0, 179.9995)
        val moved = LocationFusion.moved(from, 200.0, 0.0)
        assertTrue(moved.longitude < -179.0)
        assertEquals(200.0, LocationFusion.offsetMeters(from, moved).first, 0.5)
    }
}
