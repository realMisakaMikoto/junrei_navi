package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationRuntimeStateTest {
    private val shown = GeoPoint(35.0, 135.0)
    private val elsewhere = GeoPoint(35.001, 135.001)

    @Test
    fun `a position is drawn as rough when it only tells the station or is old`() {
        fun approximate(accuracyMeters: Double?, isStale: Boolean = false) = NavigationRuntimeState(
            currentLocation = shown,
            currentLocationAccuracyMeters = accuracyMeters,
            isLocationStale = isStale,
        ).isLocationApproximate

        assertFalse(approximate(accuracyMeters = 5.0))
        assertFalse(approximate(accuracyMeters = 50.0))
        assertTrue(approximate(accuracyMeters = 50.1))
        assertTrue(approximate(accuracyMeters = 5.0, isStale = true))
        assertFalse("a position whose accuracy nobody gave is drawn as before", approximate(accuracyMeters = null))
    }

    @Test
    fun `a fix that at least tells the station is shown and makes the position current`() {
        val old = NavigationRuntimeState(currentLocation = shown, currentLocationAccuracyMeters = 8.0, isLocationStale = true)

        val updated = old.withFix(elsewhere, accuracyMeters = 120.0)

        assertEquals(elsewhere, updated.currentLocation)
        assertEquals(120.0, updated.currentLocationAccuracyMeters)
        assertFalse(updated.isLocationStale)
        assertTrue(updated.isLocationApproximate)
    }

    @Test
    fun `a fix too coarse to use leaves the shown position where it was`() {
        val old = NavigationRuntimeState(currentLocation = shown, currentLocationAccuracyMeters = 8.0, isLocationStale = true)

        assertSame(old, old.withFix(elsewhere, accuracyMeters = 150.1))
        assertSame(old, old.withFix(elsewhere, accuracyMeters = Double.POSITIVE_INFINITY))
    }

    @Test
    fun `an update without a fix keeps the position and only says whether it is old`() {
        val old = NavigationRuntimeState(currentLocation = shown, currentLocationAccuracyMeters = 8.0)

        val updated = NavigationRuntimeState(instruction = "next").withPositionOf(old).withPositionFrom(update(isStale = true))

        assertEquals(shown, updated.currentLocation)
        assertEquals(8.0, updated.currentLocationAccuracyMeters)
        assertTrue(updated.isLocationStale)
        assertEquals("next", updated.instruction)
        assertTrue("guidance that has just begun does not make it any newer", updated.withPositionFrom(update()).isLocationStale)
        assertFalse(old.withPositionFrom(update()).isLocationStale)
    }

    @Test
    fun `an update with a fix replaces the position and how exact it is`() {
        val old = NavigationRuntimeState(currentLocation = shown, currentLocationAccuracyMeters = 8.0, isLocationStale = true)

        val updated = NavigationRuntimeState().withPositionOf(old).withPositionFrom(update(fix = elsewhere, accuracyMeters = 90.0))

        assertEquals(elsewhere, updated.currentLocation)
        assertEquals(90.0, updated.currentLocationAccuracyMeters)
        assertFalse(updated.isLocationStale)
    }

    private fun update(fix: GeoPoint? = null, accuracyMeters: Double? = null, isStale: Boolean = false) = NavigationUpdate(
        progress = NavigationProgress(tourId = "tour"),
        currentLocation = fix,
        target = null,
        targetPointId = null,
        remainingDistanceMeters = 0.0,
        instruction = "",
        requestReroute = false,
        currentLocationAccuracyMeters = accuracyMeters,
        isLocationStale = isStale,
    )
}
