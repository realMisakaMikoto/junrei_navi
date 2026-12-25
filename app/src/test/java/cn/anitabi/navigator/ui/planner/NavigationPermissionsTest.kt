package cn.anitabi.navigator.ui.planner

import android.Manifest
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationPermissionsTest {
    @Test
    fun `only the missing permissions are requested`() {
        assertTrue(navigationRuntimePermissions(hasPreciseLocation = true, asksForNotifications = false).isEmpty())
        assertEquals(
            listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            navigationRuntimePermissions(hasPreciseLocation = false, asksForNotifications = false),
        )
        assertEquals(
            listOf(Manifest.permission.POST_NOTIFICATIONS),
            navigationRuntimePermissions(hasPreciseLocation = true, asksForNotifications = true),
        )
        assertEquals(3, navigationRuntimePermissions(hasPreciseLocation = false, asksForNotifications = true).size)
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
