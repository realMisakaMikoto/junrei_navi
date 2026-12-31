package cn.anitabi.navigator.ui.discovery.map

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryFlightRunnerTest {
    private val legs = listOf(
        DiscoveryFlightLeg(GeoPoint(35.0, 137.0), 6f, 900),
        DiscoveryFlightLeg(GeoPoint(34.7, 135.5), 16f, 1_100),
    )
    private val flown = mutableListOf<DiscoveryFlightLeg>()
    private val finishers = mutableListOf<() -> Unit>()
    private val cancellers = mutableListOf<() -> Unit>()
    private var arrived = 0
    private var interrupted = 0
    private val runner = DiscoveryFlightRunner()

    @Test fun legsRunInOrderAndArriveOnce() {
        start()
        assertEquals(listOf(legs[0]), flown)
        assertTrue(runner.isFlying)
        finishers[0]()
        assertEquals(legs, flown)
        assertEquals(0, arrived)
        finishers[1]()
        assertEquals(1, arrived)
        assertFalse(runner.isFlying)
    }

    @Test fun aFinishedLegCannotStartTwoSecondLegsOrCancelAnotherLeg() {
        start()
        finishers[0]()
        finishers[0]()
        cancellers[0]()
        assertEquals(legs, flown)
        assertTrue(runner.isFlying)
        finishers[1]()
        cancellers[1]()
        finishers[1]()
        assertEquals(1, arrived)
        assertEquals(0, interrupted)
        assertFalse(runner.isFlying)
    }

    @Test fun anSdkCancelStopsTheFlightWithoutArriving() {
        start()
        cancellers[0]()
        assertEquals(1, interrupted)
        assertEquals(0, arrived)
        assertEquals(1, flown.size)
        finishers[0]()
        assertEquals(1, flown.size)
    }

    @Test fun cancelledFlightIgnoresLateCallbacks() {
        start()
        runner.cancel()
        finishers[0]()
        cancellers[0]()
        assertEquals(1, flown.size)
        assertEquals(0, arrived)
        assertEquals(0, interrupted)
    }

    @Test fun aNewFlightIgnoresTheOldOnesCallbacks() {
        start()
        start()
        finishers[0]()
        assertEquals(2, flown.size)
        finishers[1]()
        assertEquals(legs[1], flown.last())
        finishers[2]()
        assertEquals(1, arrived)
    }

    @Test fun noLegsArriveAtOnce() {
        runner.start(emptyList(), { _, _, _ -> error("Nothing to fly") }, { arrived++ }, { interrupted++ })
        assertEquals(1, arrived)
        assertFalse(runner.isFlying)
    }

    private fun start() = runner.start(
        legs,
        fly = { leg, finish, cancel -> flown += leg; finishers += finish; cancellers += cancel },
        onArrived = { arrived++ },
        onInterrupted = { interrupted++ },
    )
}
