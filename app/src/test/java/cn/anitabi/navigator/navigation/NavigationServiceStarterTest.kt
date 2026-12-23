package cn.anitabi.navigator.navigation

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationServiceStarterTest {
    @Test
    fun `without the location permission the service is not started`() {
        var starts = 0

        val refusal = startLocationService(hasPermission = false) { starts += 1 }

        assertEquals(StartRefusal.NO_LOCATION_PERMISSION, refusal)
        assertEquals("Android ends the app when such a service can not come to the foreground", 0, starts)
    }

    @Test
    fun `with the location permission it is started once`() {
        var starts = 0

        assertNull(startLocationService(hasPermission = true) { starts += 1 })

        assertEquals(1, starts)
    }

    @Test
    fun `a no from Android is an answer`() {
        listOf<RuntimeException>(SecurityException("permission"), IllegalStateException("background")).forEach { no ->
            assertEquals(StartRefusal.NOT_NOW, startLocationService(hasPermission = true) { throw no })
        }
    }

    /** A caller that goes around the check brings the crash back, and only on a phone without the permission. */
    @Test
    fun `every service is started for the foreground behind the check`() {
        val sources = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.toList()

        assertTrue("the sources are read from the folder of the module", sources.isNotEmpty())
        assertEquals(
            listOf("NavigationServiceStarter.kt"),
            sources.filter { "startForegroundService(" in it.readText() }.map(File::getName),
        )
    }
}
