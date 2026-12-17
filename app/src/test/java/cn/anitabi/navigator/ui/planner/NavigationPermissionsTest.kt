package cn.anitabi.navigator.ui.planner

import android.Manifest
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.PermissionCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationPermissionsTest {
    @Test
    fun `only the missing permissions are requested`() {
        assertTrue(navigationRuntimePermissions(hasLocation = true, hasNotifications = true).isEmpty())
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            navigationRuntimePermissions(hasLocation = false, hasNotifications = true),
        )
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            navigationRuntimePermissions(hasLocation = true, hasNotifications = false),
        )
        assertEquals(3, navigationRuntimePermissions(hasLocation = false, hasNotifications = false).size)
    }

    @Test
    fun `the error names every permission still missing`() {
        assertNull(navigationPermissionError(hasLocation = true, hasNotifications = true))
        assertEquals(PermissionCopy.NAV_LOCATION, navigationPermissionError(hasLocation = false, hasNotifications = true))
        assertEquals(
            PermissionCopy.NAV_NOTIFICATIONS,
            navigationPermissionError(hasLocation = true, hasNotifications = false),
        )
        assertEquals(
            PermissionCopy.NAV_LOCATION_AND_NOTIFICATIONS,
            navigationPermissionError(hasLocation = false, hasNotifications = false),
        )
    }

    @Test
    fun `a trip in a map app asks for the precise location and takes either control`() {
        assertTrue(externalTripRuntimePermissions(hasPreciseLocation = true, hasNotifications = true).isEmpty())
        assertEquals(
            listOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
            ),
            externalTripRuntimePermissions(hasPreciseLocation = false, hasNotifications = false),
        )
        assertNull(externalTripProblem(hasPreciseLocation = true, hasControl = true))
        assertEquals(ExternalMapCopy.NEED_PRECISE_LOCATION, externalTripProblem(hasPreciseLocation = false, hasControl = true))
        assertEquals(ExternalMapCopy.NEED_CONTROL, externalTripProblem(hasPreciseLocation = true, hasControl = false))
    }
}
