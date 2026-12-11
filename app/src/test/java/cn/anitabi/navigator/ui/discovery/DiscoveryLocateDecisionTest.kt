package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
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
    private val locating = DiscoveryUiState(locating = true, provider = MapProvider.AMAP)
    private var sequence = 10L

    @Test fun quickFixMovesTheMapAndEndsTheWait() {
        val next = locating.apply(LocatePhase.QUICK, DiscoveryLocationRead(DiscoveryLocationFix(tokyo, 20.0)))
        val command = next.cameraCommand as DiscoveryCameraCommand.Locate
        assertFalse(next.locating)
        assertEquals(tokyo, next.location)
        assertEquals(MapProvider.GOOGLE, next.provider)
        assertEquals(MapProvider.GOOGLE, next.establishedLocationProvider)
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
        assertNull(revoked.locationProvider)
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
        location = location, locationProvider = MapProvider.GOOGLE, establishedLocationProvider = MapProvider.GOOGLE,
    )

    private fun DiscoveryUiState.apply(
        phase: LocatePhase,
        read: DiscoveryLocationRead,
        initial: Boolean = false,
        mayMove: Boolean = true,
    ) = located(phase, read, initial, mayMove, { MapProvider.GOOGLE }, { ++sequence })
}
