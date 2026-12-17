package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.copy.MessageCopy
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.targetZoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryLocateDecisionTest {
    private val tokyo = GeoPoint(35.6812, 139.7671)
    /** About 22 m east of [tokyo]. */
    private val nearTokyo = GeoPoint(35.6812, 139.7673)
    /** About 2 km north of [tokyo]. */
    private val farTokyo = GeoPoint(35.6992, 139.7671)
    private val locating = DiscoveryUiState(locating = true)
    private var sequence = 10L

    @Test fun quickFixMovesTheMapAndEndsTheWait() {
        val next = locating.apply(LocatePhase.QUICK, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, 20.0)))
        val command = next.cameraCommand as DiscoveryCameraCommand.Locate
        assertFalse(next.locating)
        assertEquals(tokyo, next.location)
        assertTrue(next.locationEstablished)
        assertEquals(16f, command.zoom)
        assertTrue(command.animate)
        assertEquals(11L, command.sequence)
        assertEquals(locating.viewportToken.generation + 1, next.viewportToken.generation)
    }

    @Test fun startupLocateDoesNotAnimate() {
        val next = locating.apply(LocatePhase.FRESH, DiscoveryLocationRead(DiscoveryLocationFix(tokyo)), initial = true)
        assertFalse((next.cameraCommand as DiscoveryCameraCommand.Locate).animate)
    }

    @Test fun quickReadWithoutCacheChangesNothing() {
        assertSame(locating, locating.apply(LocatePhase.QUICK, DiscoveryLocationRead(null)))
    }

    @Test fun eachFailureNamesWhatToFix() {
        mapOf(
            DiscoveryLocateFailure.PERMISSION to MessageCopy.NEED_LOCATION_PERMISSION,
            DiscoveryLocateFailure.SERVICES_OFF to MessageCopy.LOCATION_OFF,
            DiscoveryLocateFailure.UNAVAILABLE to MessageCopy.NO_LOCATION,
        ).forEach { (failure, message) ->
            listOf(LocatePhase.QUICK, LocatePhase.FRESH).forEach { phase ->
                val next = locating.copy(location = tokyo).apply(phase, DiscoveryLocationRead(null, failure))
                assertEquals(message, next.message)
                assertFalse(next.locating)
                assertNull(next.location)
            }
        }
    }

    @Test fun startupFailureStaysQuiet() {
        val next = locating.apply(LocatePhase.FRESH, DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE), initial = true)
        assertNull(next.message)
        assertFalse(next.locating)
    }

    @Test fun refinementWithinItsUncertaintyOnlyMovesTheOwnPoint() {
        val settled = settledAt(tokyo)
        val next = settled.apply(LocatePhase.REFINE, DiscoveryLocationRead(DiscoveryLocationFix(nearTokyo, 15.0)))
        assertEquals(nearTokyo, next.location)
        assertNull(next.cameraCommand)
        assertEquals(settled.viewportToken, next.viewportToken)
    }

    @Test fun refinementFarAwayRecentresOnceWhenTheUserHasNotMoved() {
        val next = settledAt(tokyo).apply(LocatePhase.REFINE, DiscoveryLocationRead(DiscoveryLocationFix(farTokyo, 15.0)))
        assertEquals(farTokyo, (next.cameraCommand as DiscoveryCameraCommand.Locate).coordinate)
    }

    @Test fun refinementNeverRecentresAfterTheUserMovedTheMap() {
        val next = settledAt(tokyo).apply(
            LocatePhase.REFINE, DiscoveryLocationRead(DiscoveryLocationFix(farTokyo, 15.0)), mayMove = false,
        )
        assertEquals(farTokyo, next.location)
        assertNull(next.cameraCommand)
    }

    @Test fun coarseRefinementNeedsToMoveFurtherThanHalfItsAccuracy() {
        assertFalse(refinedFixMovedEnough(tokyo, DiscoveryLocationFix(farTokyo, 5_000.0)))
        assertTrue(refinedFixMovedEnough(tokyo, DiscoveryLocationFix(farTokyo, 1_000.0)))
        assertTrue(refinedFixMovedEnough(null, DiscoveryLocationFix(tokyo, 1_000.0)))
    }

    @Test fun refinementFailureKeepsTheQuickFixWithoutAMessage() {
        val settled = settledAt(tokyo)
        listOf(DiscoveryLocateFailure.UNAVAILABLE, DiscoveryLocateFailure.SERVICES_OFF).forEach { failure ->
            val next = settled.apply(LocatePhase.REFINE, DiscoveryLocationRead(null, failure))
            assertEquals(tokyo, next.location)
            assertNull(next.message)
        }
        val revoked = settled.apply(LocatePhase.REFINE, DiscoveryLocationRead(null, DiscoveryLocateFailure.PERMISSION))
        assertNull(revoked.location)
    }

    @Test fun anEarlierFixIsShownAsARoughPositionWithANotice() {
        val fourMinutesOld = DiscoveryLocationFix(tokyo, 40.0, ageMillis = 240_000)
        val next = locating.apply(LocatePhase.EARLIER, DiscoveryLocationRead(fourMinutesOld))
        val command = next.cameraCommand as DiscoveryCameraCommand.Locate
        assertEquals(tokyo, next.location)
        assertEquals(tokyo, command.coordinate)
        assertTrue(next.locationShown)
        assertTrue(next.locationEstablished)
        assertTrue(next.isLocationApproximate)
        assertEquals(NOW_MILLIS - 240_000, next.locationCapturedAtMillis)
        assertEquals(MessageCopy.EARLIER_LOCATION, next.message)
        assertFalse(next.locating)
    }

    @Test fun anEarlierFixAtStartupStaysQuiet() {
        val next = locating.apply(LocatePhase.EARLIER, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, 40.0)), initial = true)
        assertNull(next.message)
        assertTrue(next.isLocationApproximate)
        assertFalse((next.cameraCommand as DiscoveryCameraCommand.Locate).animate)
    }

    @Test fun onlyAFreshReadWithoutSignalCallsForTheEarlierFix() {
        val noSignal = DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE)
        assertTrue(noSignal.callsForEarlierFix(LocatePhase.FRESH))
        // A refinement already has the quick fix on the map.
        assertFalse(noSignal.callsForEarlierFix(LocatePhase.REFINE))
        assertFalse(DiscoveryLocationRead(null, DiscoveryLocateFailure.PERMISSION).callsForEarlierFix(LocatePhase.FRESH))
        assertFalse(DiscoveryLocationRead(null, DiscoveryLocateFailure.SERVICES_OFF).callsForEarlierFix(LocatePhase.FRESH))
        assertFalse(DiscoveryLocationRead(DiscoveryLocationFix(tokyo)).callsForEarlierFix(LocatePhase.FRESH))
    }

    @Test fun aFixCoarserThan150MetersIsARoughPosition() {
        fun shown(accuracyMeters: Double?) =
            locating.apply(LocatePhase.FRESH, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, accuracyMeters)))
        assertTrue(shown(800.0).isLocationApproximate)
        assertTrue(shown(800.0).locationShown)
        assertEquals(800.0, shown(800.0).locationAccuracyMeters)
        assertTrue(shown(150.1).isLocationApproximate)
        assertFalse(shown(150.0).isLocationApproximate)
        assertFalse(shown(20.0).isLocationApproximate)
        // A fix that says nothing about its accuracy is taken at its word, as the located zoom does.
        assertFalse(shown(null).isLocationApproximate)
    }

    @Test fun aFailedRefinementLeavesTheQuickFixAsARoughPosition() {
        val quick = locating.apply(LocatePhase.QUICK, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, 20.0)))
        assertFalse(quick.isLocationApproximate)
        val next = quick.apply(LocatePhase.REFINE, DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE))
        assertEquals(tokyo, next.location)
        assertTrue(next.locationShown)
        assertTrue(next.isLocationApproximate)
        val refined = next.apply(LocatePhase.REFINE, DiscoveryLocationRead(DiscoveryLocationFix(nearTokyo, 15.0)))
        assertFalse(refined.isLocationApproximate)
    }

    @Test fun aRefreshWithoutSignalKeepsTheOwnPointForTenMinutes() {
        val shown = locating.apply(LocatePhase.FRESH, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, 20.0)))
        val noSignal = DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE)
        val kept = shown.refreshed(noSignal, NOW_MILLIS + TEN_MINUTES_MILLIS)
        assertEquals(tokyo, kept.location)
        assertTrue(kept.locationShown)
        assertTrue(kept.isLocationApproximate)
        assertEquals(shown.cameraCommand, kept.cameraCommand)
        val hidden = kept.refreshed(noSignal, NOW_MILLIS + TEN_MINUTES_MILLIS + 1)
        assertNull(hidden.location)
        assertFalse(hidden.locationShown)
        assertFalse(hidden.isLocationApproximate)
    }

    @Test fun theAgeOfAFixCountsTowardsTheTenMinutes() {
        val sixMinutesOld = DiscoveryLocationFix(tokyo, 20.0, ageMillis = 360_000)
        val shown = locating.apply(LocatePhase.EARLIER, DiscoveryLocationRead(sixMinutesOld))
        val noSignal = DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE)
        assertTrue(shown.refreshed(noSignal, NOW_MILLIS + 240_000).locationShown)
        assertFalse(shown.refreshed(noSignal, NOW_MILLIS + 240_001).locationShown)
    }

    @Test fun aGoodRefreshRestoresThePreciseLookWithoutMovingTheCamera() {
        val shown = locating.apply(LocatePhase.FRESH, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, 20.0)))
        val kept = shown.refreshed(DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE), NOW_MILLIS + 15_000)
        val renewed = kept.refreshed(DiscoveryLocationRead(DiscoveryLocationFix(nearTokyo, 12.0)), NOW_MILLIS + 30_000)
        assertEquals(nearTokyo, renewed.location)
        assertFalse(renewed.isLocationApproximate)
        assertEquals(NOW_MILLIS + 30_000, renewed.locationCapturedAtMillis)
        assertEquals(shown.cameraCommand, renewed.cameraCommand)
        assertEquals(shown.viewportToken, renewed.viewportToken)
    }

    @Test fun aRevokedPermissionOrSwitchedOffLocationRemovesTheOwnPointAtOnce() {
        val shown = locating.apply(LocatePhase.FRESH, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, 20.0)))
        val switchedOff = shown.refreshed(DiscoveryLocationRead(null, DiscoveryLocateFailure.SERVICES_OFF), NOW_MILLIS + 15_000)
        assertNull(switchedOff.location)
        assertFalse(switchedOff.locationShown)
        assertEquals(shown.cameraCommand, switchedOff.cameraCommand)
        val revoked = shown.refreshed(DiscoveryLocationRead(null, DiscoveryLocateFailure.PERMISSION), NOW_MILLIS + 15_000)
        assertNull(revoked.location)
        assertFalse(revoked.locationShown)
        assertNull(revoked.cameraCommand)
    }

    @Test fun aRefreshWithoutSignalHasNothingToKeepWhenThereWasNoPosition() {
        val next = DiscoveryUiState().refreshed(DiscoveryLocationRead(null, DiscoveryLocateFailure.UNAVAILABLE), NOW_MILLIS)
        assertNull(next.location)
        assertFalse(next.locationShown)
        assertFalse(next.isLocationApproximate)
    }

    @Test fun locateZoomFollowsAccuracy() {
        assertEquals(16f, discoveryLocateZoom(null))
        assertEquals(16f, discoveryLocateZoom(150.0))
        assertEquals(15f, discoveryLocateZoom(151.0))
        assertEquals(14f, discoveryLocateZoom(1_500.0))
        assertEquals(13f, discoveryLocateZoom(1_501.0))
    }

    @Test fun requestedLocateKeepsACloserViewButStartupUsesTheFixZoom() {
        val asked = DiscoveryCameraCommand.Locate(1, tokyo, zoom = 15f, animate = true)
        assertEquals(18f, asked.targetZoom(currentZoom = 18f, maxZoom = 20f))
        assertEquals(15f, asked.targetZoom(currentZoom = 5f, maxZoom = 20f))
        assertEquals(15f, asked.copy(animate = false).targetZoom(currentZoom = 18f, maxZoom = 20f))
        assertEquals(15f, DiscoveryCameraCommand.Locate(1, tokyo).targetZoom(currentZoom = 3f, maxZoom = 20f))
        assertEquals(14f, asked.targetZoom(currentZoom = 18f, maxZoom = 14f))
    }

    private fun settledAt(location: GeoPoint) = DiscoveryUiState(
        location = location, locationEstablished = true,
    )

    private fun DiscoveryUiState.apply(
        phase: LocatePhase,
        read: DiscoveryLocationRead,
        initial: Boolean = false,
        mayMove: Boolean = true,
        nowMillis: Long = NOW_MILLIS,
    ) = located(phase, read, initial, mayMove, nowMillis) { ++sequence }

    private companion object {
        /** Any moment on the view model's clock; only differences from it matter. */
        const val NOW_MILLIS = 1_000_000L
        const val TEN_MINUTES_MILLIS = 600_000L
    }
}
