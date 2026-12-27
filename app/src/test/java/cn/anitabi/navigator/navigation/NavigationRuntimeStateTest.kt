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
        val old = NavigationRuntimeState(currentLocation = shown, currentLocationAccuracyMeters = 8.0).withoutNewFix(isLost = true)

        val updated = old.withFix(elsewhere, accuracyMeters = 120.0)

        assertEquals(elsewhere, updated.currentLocation)
        assertEquals(120.0, updated.currentLocationAccuracyMeters)
        assertFalse(updated.isLocationStale)
        assertFalse(updated.isLocationLost)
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
        assertTrue(updated.isLocationLost)
        assertEquals("next", updated.instruction)
        assertFalse(old.withPositionFrom(update()).isLocationStale)
    }

    @Test
    fun `a rough position aboard is current while the trip has lost the exact ones`() {
        val aboard = update(fix = elsewhere, accuracyMeters = 178.0).copy(isLocationLost = true)

        val shownNow = NavigationRuntimeState(currentLocation = shown, isLocationStale = true).withPositionFrom(aboard)

        assertEquals(elsewhere, shownNow.currentLocation)
        assertFalse(shownNow.isLocationStale)
        assertTrue(shownNow.isLocationLost && shownNow.isLocationApproximate)
        assertTrue(shownNow.withPositionFrom(update().copy(isLocationLost = true)).isLocationLost)
    }

    @Test
    fun `time alone makes an old position neither newer nor lost`() {
        val unwatched = NavigationRuntimeState(currentLocation = shown, currentLocationAccuracyMeters = 8.0).withPositionUnwatched()

        val goingOn = unwatched.withPositionFrom(update())
        assertTrue("guidance that has just begun has not seen anybody yet", goingOn.isLocationStale)
        assertFalse("and has not waited for long either", goingOn.isLocationLost)
        assertEquals("a trip in a map app counts the same way", goingOn, unwatched.withoutNewFix(isLost = false))

        val later = goingOn.withoutNewFix(isLost = true)
        assertTrue(later.isLocationStale && later.isLocationLost)
        val current = later.withFix(elsewhere, accuracyMeters = 8.0).withoutNewFix(isLost = false)
        assertFalse(current.isLocationStale || current.isLocationLost)
    }

    @Test
    fun `an update with a fix replaces the position and how exact it is`() {
        val old = NavigationRuntimeState(currentLocation = shown, currentLocationAccuracyMeters = 8.0).withoutNewFix(isLost = true)

        val takenOver = NavigationRuntimeState().withPositionOf(old)
        assertEquals("the position comes with all that is known of it", old, takenOver)
        val updated = takenOver.withPositionFrom(update(fix = elsewhere, accuracyMeters = 90.0))

        assertEquals(elsewhere, updated.currentLocation)
        assertEquals(90.0, updated.currentLocationAccuracyMeters)
        assertFalse(updated.isLocationStale)
        assertFalse(updated.isLocationLost)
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
