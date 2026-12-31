package cn.anitabi.navigator.ui.basemap

import android.content.pm.PackageManager
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Launch the actual Activity without a GL renderer, Firebase project, internet or location permissions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = BasemapApplication::class, qualifiers = "w411dp-h900dp")
class SampleLaunchTest {
    @Test fun isolatedLauncherMeasuresTheHostAndReleasesItWithoutInitializingAProvider() {
        val scenario = Robolectric.buildActivity(BasemapActivity::class.java).setup()
        val activity = scenario.get()
        val main = shadowOf(Looper.getMainLooper())
        repeat(10) { main.idleFor(Duration.ofMillis(40)) }
        fun findDeck(node: View): SampleDeck? {
            if (node is SampleDeck) return node
            if (node is ViewGroup) repeat(node.childCount) { findDeck(node.getChildAt(it))?.let { deck -> return deck } }
            return null
        }
        val deck = requireNotNull(findDeck(activity.window.decorView))
        assertTrue(deck.width > 0 && deck.height > 0)
        assertEquals("cn.anitabi.navigator.baidutest", activity.packageName)
        for (name in listOf("INTERNET", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION")) {
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission("android.permission.$name"))
        }
        assertEquals(0, deck.count)
        assertNull((activity.application as BasemapApplication).container.baiduStreetConsent.agreed.value)
        scenario.pause().stop().destroy()
        main.idle()
        assertEquals(deck.mounted, deck.released)
        assertNull(deck.gestures)
    }
}
