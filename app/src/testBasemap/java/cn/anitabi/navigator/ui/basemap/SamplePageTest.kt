package cn.anitabi.navigator.ui.basemap

import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import cn.anitabi.navigator.data.network.baidu.BaiduPurposeConsent
import cn.anitabi.navigator.ui.design.SECOND_TAP_MILLIS
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.time.Duration
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Real Compose page and gesture controller, two local views. No JNI, device, privacy write or paid service. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = BasemapApplication::class, qualifiers = "w411dp-h900dp")
class SamplePageTest {
    @get:Rule val rule = createComposeRule()
    private val restore = StateRestorationTester(rule)
    private lateinit var host: SampleController
    private val loop get() = shadowOf(Looper.getMainLooper())

    private fun renderUntil(description: String, matches: () -> Boolean) {
        repeat(400) {
            loop.idleFor(Duration.ofMillis(16))
            rule.mainClock.advanceTimeByFrame()
            if (::host.isInitialized) {
                host.deck.draw(Canvas())
                if (matches()) return
            }
        }
        error("No frame for $description, last status " + host.status)
    }

    private fun ready(engine: Engine) {
        renderUntil(engine.name) { host.status.let { it.engine == engine && it.ready && !it.loading } }
        assertEquals(1, host.deck.count)
        assertEquals(1, host.deck.mounted - host.deck.released)
        assertTrue(host.lastAlignment?.acceptable == true)
    }

    private fun show(agreed: Boolean? = true): BaiduPurposeConsent {
        val consent = BaiduPurposeConsent(agreed, { true }, {})
        val global = GlobalFactory { context, _, art, events, _ -> SampleStreet(context, art, events, false) }
        restore.setContent { AnitabiTheme { BasemapSample(consent, global) { host = it } } }
        ready(Engine.GLOBAL)
        assertEquals(Reason.DISABLED, host.status.reason)
        card("enabled")
        return consent
    }

    private fun card(tag: String) = rule.onNodeWithTag("sample-$tag").performScrollTo().performClick()

    private fun answer(tag: String) {
        loop.idleFor(Duration.ofMillis(SwitchCoordinator.IDLE_MS + 50))
        rule.waitForIdle()
        val button = rule.onNodeWithTag("sample-$tag")
        button.fetchSemanticsNode()
        rule.mainClock.advanceTimeBy(SECOND_TAP_MILLIS + 100)
        button.performClick()
        rule.waitForIdle()
    }

    @Test fun firstDecisionDirectSearchAndRevocation() {
        val consent = show(null)
        card("田子坊")
        renderUntil("eligible") { host.status.ready && host.status.reason == Reason.CONSENT }
        answer("deny")
        assertEquals(false, consent.agreed.value)
        card("东亚")
        card("田子坊")
        ready(Engine.GLOBAL)
        rule.onNodeWithTag("sample-agree").assertDoesNotExist()
        rule.onNodeWithTag("sample-privacy").performClick()
        answer("agree")
        ready(Engine.MAINLAND)
        card("下北泽")
        ready(Engine.GLOBAL)
        assertEquals(SampleScene.find("下北泽"), host.position)
        rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true)
        card("田子坊")
        ready(Engine.MAINLAND)
        rule.onNodeWithTag("sample-privacy").performClick()
        answer("deny")
        ready(Engine.GLOBAL)
        assertEquals(false, consent.agreed.value)
        assertEquals(SampleScene.shanghai, host.position)
    }

    @Test fun panZoomAndRestoreRetainTheNewBlockAndUnsubmittedSearch() {
        show()
        rule.onNodeWithTag("sample-query").performScrollTo().performTextReplacement("沼津")
        card("田子坊")
        ready(Engine.MAINLAND)
        val first = host.position.center
        card("select")
        ready(Engine.MAINLAND)
        rule.onNodeWithTag("sample-shot").assertTextContains("步行样例", substring = true)
        repeat(5) {
            val deck = host.deck
            val down = SystemClock.uptimeMillis()
            fun send(what: Int, x: Float) {
                val touch = MotionEvent.obtain(down, SystemClock.uptimeMillis(), what, x * deck.width, deck.height * .25f, 0)
                try { deck.dispatchTouchEvent(touch) } finally { touch.recycle() }
            }
            send(MotionEvent.ACTION_DOWN, .80f)
            for (step in 1..10) {
                loop.idleFor(Duration.ofMillis(30))
                send(MotionEvent.ACTION_MOVE, .80f - step * .06f)
            }
            loop.idleFor(Duration.ofMillis(300))
            send(MotionEvent.ACTION_MOVE, .20f)
            send(MotionEvent.ACTION_UP, .20f)
            ready(Engine.MAINLAND)
        }
        val moved = host.position.center
        assertTrue(moved.longitude - first.longitude > .01)
        repeat(6) { rule.onNodeWithTag("sample-out").performClick() }
        ready(Engine.GLOBAL)
        assertEquals(moved.longitude, host.position.center.longitude, 1e-8)
        assertEquals(moved.latitude, host.position.center.latitude, 1e-8)
        card("resize")
        val old = host.deck
        restore.emulateSavedInstanceStateRestore()
        ready(Engine.GLOBAL)
        assertEquals(old.mounted, old.released)
        assertEquals(moved.longitude, host.position.center.longitude, 1e-8)
        rule.onNodeWithTag("sample-query").assertTextContains("沼津")
        rule.onNodeWithTag("sample-shot").assertTextContains("步行样例", substring = true)
        card("go")
        ready(Engine.GLOBAL)
        assertEquals(SampleScene.find("沼津"), host.position)
    }

    @Test fun timeoutAndKillPreserveTheCurrentPageAndSelection() {
        show()
        card("slow")
        card("田子坊")
        renderUntil("timeout") { host.status.reason == Reason.TIMEOUT }
        ready(Engine.GLOBAL)
        card("retry")
        renderUntil("loading") { host.status.loading }
        card("沼津")
        ready(Engine.GLOBAL)
        card("slow")
        card("田子坊")
        ready(Engine.MAINLAND)
        card("enabled")
        ready(Engine.GLOBAL)
        assertEquals(Reason.DISABLED, host.status.reason)
        rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true)
    }

    @Test fun confirmedTapUsesTheDrawnNumberAndBackgroundDoesNotRetainAView() {
        show()
        card("田子坊")
        ready(Engine.MAINLAND)
        card("select")
        ready(Engine.MAINLAND)
        val deck = host.deck
        val pin = requireNotNull(deck.projected(SampleScene.stop.coordinate))
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val touch = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, pin.x, pin.y, 0)
            try { deck.dispatchTouchEvent(touch) } finally { touch.recycle() }
            loop.idleFor(Duration.ofMillis(25))
        }
        ready(Engine.MAINLAND)
        loop.idleFor(Duration.ofMillis(500))
        rule.onNodeWithTag("sample-shot").assertTextContains("01", substring = true)
        host.pause()
        assertEquals(0, deck.count)
        assertEquals(deck.mounted, deck.released)
        host.resume()
        ready(Engine.MAINLAND)
        assertEquals(SampleScene.shanghai, host.position)
    }
}
