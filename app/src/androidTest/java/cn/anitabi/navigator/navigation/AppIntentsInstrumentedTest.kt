package cn.anitabi.navigator.navigation

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppIntentsInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theAppComesBackWithTheIntentOfItsIcon() {
        val icon = requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))
        val opened = openAppIntent(context)

        assertEquals(icon.component, opened.component)
        assertTrue("Android puts a second copy of the app on a task that began with another intent", Intent(opened).filterEquals(icon.setPackage(null)))
        assertNull(opened.finishedTourId)
    }

    @Test
    fun theEndOfATripIsShownOnceAndNotAgainFromTheRecentApps() {
        val opened = openAppIntent(context, finishedTourId = "synthetic-trip")
        assertEquals("synthetic-trip", opened.finishedTourId)
        assertNull(Intent(opened).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY).finishedTourId)
    }
}
