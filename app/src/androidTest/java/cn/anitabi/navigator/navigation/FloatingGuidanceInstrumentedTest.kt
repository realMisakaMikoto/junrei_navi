package cn.anitabi.navigator.navigation

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.R
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.core.navigation.RideProgress
import cn.anitabi.navigator.core.navigation.RoutePosition
import cn.anitabi.navigator.ui.navigation.PlaceClock
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Run on an isolated test device, with overlay access granted to this app before instrumentation. */
@RunWith(AndroidJUnit4::class)
class FloatingGuidanceInstrumentedTest {
    private val tool = InstrumentationRegistry.getInstrumentation()
    private val app = tool.targetContext.applicationContext

    @Test
    fun guidanceRequestsACompactLiveNotificationOnSupportedSystems() {
        val glance = GlanceGuidance("2站", R.drawable.ic_glance_train, "地铁8号线 · 还剩 2 站", "人民广场 · 16 号口", riding = true)
        val notice = NavigationNotice("乘车", "人民广场", canEnd = true, glance = glance)
        val notification = navigationNotification(app, notice)
        assertEquals(glance.action, notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE))
        assertTrue(notification.extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT)?.contains("16 号口") == true)
        if (Build.VERSION.SDK_INT >= 36) {
            assertTrue(notification.isRequestPromotedOngoing)
            assertTrue(notification.hasPromotableCharacteristics())
            assertEquals(glance.chip, notification.shortCriticalText)
            assertFalse(navigationNotification(app, notice.copy(glance = null)).isRequestPromotedOngoing)
        }
    }

    @Test fun actualNotificationUsesOneBoldLeftTurnAndDistanceOnly() {
        val left = walking.copy(guidance = Guidance(TurnKind.LEFT, "左转", 24.0))
        val glance = requireNotNull(glanceGuidance(plan, left, "左转", PlaceClock()))
        val notice = NavigationNotice("左转", "24 米", canEnd = true, glance = glance)
        val result = navigationNotification(app, notice)
        if (Build.VERSION.SDK_INT >= 28) assertEquals(R.drawable.ic_glance_left, result.smallIcon.resId)
        assertEquals("24m", glance.chip)
        if (Build.VERSION.SDK_INT >= 36) {
            assertTrue(result.hasPromotableCharacteristics())
            assertEquals("24m", result.shortCriticalText)
        }
        val drawable = requireNotNull(result.smallIcon.loadDrawable(app))
        val mask = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 24, 24)
        drawable.draw(android.graphics.Canvas(mask))
        fun on(x: Int, y: Int) = android.graphics.Color.alpha(mask.getPixel(x, y)) > 80
        assertTrue(on(1, 9))
        assertTrue((17..22).count { on(it, 20) } >= 5)
        assertFalse(on(3, 20))
        assertTrue((0..23).sumOf { y -> (0..23).count { x -> on(x, y) } } >= 150)
        mask.recycle()
        val right = notice.copy(glance = glanceGuidance(plan, walking, "右转", PlaceClock()))
        if (Build.VERSION.SDK_INT >= 28) assertEquals(R.drawable.ic_glance_right, navigationNotification(app, right).smallIcon.resId)
    }

    /** Optional on-device evidence. Never post test notifications on an ordinary test run. */
    @Test fun systemStatusChipShowsTheCurrentManeuver() {
        assumeTrue(Build.VERSION.SDK_INT >= 36)
        assumeTrue(InstrumentationRegistry.getArguments().getString("captureFrontendReview") == "true")
        assumeTrue(NavigationControlAvailability.notificationsVisible(app))
        val manager = app.getSystemService(android.app.NotificationManager::class.java)!!
        val id = 8091
        val left = walking.copy(guidance = Guidance(TurnKind.LEFT, "左转", 24.0))
        try {
            for ((label, sample) in listOf("left" to left, "right" to walking)) {
                val glance = requireNotNull(glanceGuidance(plan, sample, "步行", PlaceClock()))
                val notice = NavigationNotice("步行", "前往车站", canEnd = true, glance = glance)
                manager.notify(id, navigationNotification(app, notice))
                SystemClock.sleep(2400)
                val posted = manager.activeNotifications.single { it.id == id }.notification
                if (Build.VERSION.SDK_INT >= 36) {
                    assertEquals(glance.chip, posted.shortCriticalText)
                    assertEquals(glance.icon, posted.smallIcon.resId)
                    android.util.Log.i("GlanceCheck", "promoted=" + (posted.flags and android.app.Notification.FLAG_PROMOTED_ONGOING != 0))
                }
                capture("turn-chip-$label")
            }
        } finally {
            manager.cancel(id)
        }
    }

    private val automation = tool.uiAutomation
    private val origin = GeoPoint(35.06649, 136.6848)
    private val next = GeoPoint(35.06720, 136.6848)
    private val end = PilgrimagePoint("98::station", "车站", GeoPoint(35.06720, 136.6858))
    private val road = TourLeg(origin, end.coordinate, TravelMode.WALK, listOf(origin, next, end.coordinate), emptyList(),
        168.0, 130.0, "TEST_ONLY", destinationPointId = end.id)
    private val plan = TourPlan("floating-test", Anime(98, "TEST_ONLY"), listOf(end), listOf(end), listOf(road),
        TravelMode.WALK, RouteObjective.FASTEST, EndPolicy.OPEN, 130.0, emptyList(), initialStart = origin)
    private val walking = NavigationRuntimeState(
        plan, NavigationProgress(plan.id, state = NavigationState.NAVIGATING), currentLocation = origin, instruction = "右转",
        remainingDistanceMeters = 168.0, currentTargetDistanceMeters = 168.0, isRunning = true,
        guidance = Guidance(TurnKind.RIGHT, "右转", 80.0),
        routePosition = RoutePosition(origin, 0.0, 168.0, 0.0, 0, 0f),
    )

    @Test fun aRealOverlayOpensInPlaceAndDisappearsWhenGuidanceIsNoLongerNeeded() {
        assumeTrue(Settings.canDrawOverlays(app))
        assumeTrue(InstrumentationRegistry.getArguments().getString("verifyOverlay") == "true")
        val options = automation.serviceInfo
        val flags = options.flags
        options.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = options
        val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        val initialPages = appPagesOnScreen.value
        lateinit var surfaces: GuidanceSurfaces
        tool.runOnMainSync {
            appPagesOnScreen.value = 0
            surfaces = GuidanceSurfaces(app, scope)
        }
        fun show(state: NavigationRuntimeState) = tool.runOnMainSync {
            surfaces.show(state, glanceGuidance(requireNotNull(state.plan), state, state.instruction, PlaceClock()))
        }
        try {
            show(walking)
            val bubble = waitFor("展开导航小窗")
            assertTrue(bubble.contentDescription.contains("右转"))
            capture("turn-ball")
            assertTrue(bubble.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val panel = waitFor("返回完整导航")
            assertTrue(panel.contentDescription.contains("80 米"))
            assertTrue(panel.contentDescription.contains("到达"))
            SystemClock.sleep(2300)
            capture("turn-map")
            val ride = TransitLegDetails("SUBWAY", line = "地铁8号线", arrivalStop = "人民广场", arrivalExit = "19 号口",
                departureStop = "西藏北路", stopCount = 3, intermediateStops = listOf(RideStop("中兴路"), RideStop("曲阜路")))
            val moving = walking.copy(
                plan = plan.copy(mode = TravelMode.TRANSIT, legs = listOf(road.copy(mode = TravelMode.TRANSIT, transit = ride))),
                guidance = null, rideProgress = RideProgress(0, 1, 3, true, .5f, lastName = "中兴路", nextName = "曲阜路"),
            )
            show(moving)
            assertTrue(waitFor("还剩 2 站").contentDescription.contains("19 号口"))
            SystemClock.sleep(1500)
            capture("metro-map")
            assertTrue(waitFor("收回贴边球").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(waitFor("展开导航小窗").contentDescription.contains("还剩 2 站"))
            capture("metro-ball")
            show(moving.copy(rideProgress = moving.rideProgress!!.copy(stop = 2, lastName = "曲阜路", nextName = "人民广场")))
            waitFor("下一站下车")
            tool.runOnMainSync { appPagesOnScreen.value = 1 }
            waitUntilGone()
            tool.runOnMainSync { appPagesOnScreen.value = 0 }
            waitFor("下一站下车")
            show(walking.copy(progress = walking.progress!!.copy(isPaused = true)))
            waitUntilGone()
            show(walking.copy(isLocationStale = true))
            waitFor("位置暂不可用")
            show(walking.copy(isRunning = false))
            waitUntilGone()
        } finally {
            tool.runOnMainSync {
                surfaces.clear()
                scope.cancel()
                appPagesOnScreen.value = initialPages
            }
            options.flags = flags
            automation.serviceInfo = options
        }
    }

    private fun find(label: String, node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null || node.packageName != app.packageName) return null
        if (node.contentDescription?.contains(label) == true) return node
        for (i in 0 until node.childCount) find(label, node.getChild(i))?.let { return it }
        return null
    }

    private fun waitFor(label: String): AccessibilityNodeInfo {
        repeat(90) {
            val node = automation.windows.firstNotNullOfOrNull { find(label, it.root) }
            if (node != null) return node
            SystemClock.sleep(80)
        }
        throw AssertionError("No accessible control for $label")
    }

    private fun waitUntilGone() {
        repeat(60) {
            if (automation.windows.none { find("展开导航小窗", it.root) != null || find("返回完整导航", it.root) != null }) return
            SystemClock.sleep(80)
        }
        fail("A guidance overlay outlived the navigation state")
    }

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureFrontendReview") != "true") return
        tool.waitForIdleSync()
        // The WindowManager finishes a resize asynchronously after the node appears.
        SystemClock.sleep(320)
        val image = requireNotNull(automation.takeScreenshot())
        val file = File(app.getExternalFilesDir("frontend-review"), "$name-api${Build.VERSION.SDK_INT}.png")
        try {
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
    }
}
