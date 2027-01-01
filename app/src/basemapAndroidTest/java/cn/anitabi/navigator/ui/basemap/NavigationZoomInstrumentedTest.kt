package cn.anitabi.navigator.ui.basemap

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.navigation.NavigationRuntime
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.map.USER_SCALE
import cn.anitabi.navigator.ui.map.routeColors
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.map.LocalMapStyleJson
import cn.anitabi.navigator.ui.map.LocalRouteMapHost
import cn.anitabi.navigator.ui.navigation.GuidanceMapState
import cn.anitabi.navigator.ui.navigation.NavigationBackground
import cn.anitabi.navigator.ui.navigation.NavigationKind
import cn.anitabi.navigator.ui.navigation.NavigationOverlay
import cn.anitabi.navigator.ui.navigation.GuidanceSettings
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Same authored trip in both isolated packages. No search, GPS or navigation service. */
class NavigationZoomInstrumentedTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var controls: PageControls
    private lateinit var state: MutableState<NavigationRuntimeState>
    private val map = GuidanceMapState(GuidanceView.FOLLOW)

    @Before fun onlyAnIsolatedMapWithoutLocation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as AnitabiApplication
        check(app.packageName == "cn.anitabi.navigator.baidutest")
        for (permission in listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) {
            check(app.checkSelfPermission(permission) == PackageManager.PERMISSION_DENIED)
        }
        if (isLiveMap) {
            assumeTrue(InstrumentationRegistry.getArguments().getString("liveMap") == "reviewed")
            val access = requireNotNull(createTrial(app, null)).access
            check(access.channelAllowed && access.requestsBounded && access.keyBound && access.consent == true)
        } else check(app.checkSelfPermission(Manifest.permission.INTERNET) == PackageManager.PERMISSION_DENIED)
    }

    private lateinit var window: Window
    private var lineColor = 0

    private fun open(
        coastal: Boolean, pan: Boolean = false, appearance: AppAppearance = AppAppearance.SYSTEM, turning: Boolean = false,
    ) {
        val headingUp = mutableStateOf(turning)
        // Only the offline simulator asks for this abstract test cell. The live factory uses
        // its signed-off regional index and a separate, revocable camera grant.
        val example = if (coastal || isLiveMap) StudyMap else object : MapExample by StudyMap {
            override fun coverage(): ViewportCoverage {
                check(!isLiveMap)
                return ViewportCoverage.testOnly(listOf(Area(AreaKind.MAINLAND, listOf(
                    GeoPoint(30.0, 104.0), GeoPoint(30.0, 114.0), GeoPoint(39.0, 113.0),
                    GeoPoint(38.0, 104.0), GeoPoint(30.0, 104.0),
                ))))
            }
        }
        controls = PageControls(example, decoration = if (!pan) null else { host, settings, status, obstacles ->
            PageNotice(host, settings, status, hasToken = false, obstacles)
        }).apply {
            agree(true) // The live purpose must already have been granted. This does not persist it.
            switch(coastal)
        }
        val trip = StudyData.plan()
        val geometry = if (pan) {
            val origin = SampleScene.stop.coordinate
            List(151) {
                if (turning) origin.copy(longitude = origin.longitude + it * .00008)
                else origin.copy(latitude = origin.latitude + it * .00008)
            }
        } else if (coastal) trip.legs.flatMap { it.geometry }.distinct()
            else listOf(GeoPoint(34.26, 108.76), GeoPoint(34.26, 109.12))
        val start = trip.orderedPoints.first().copy(coordinate = geometry.first())
        val end = trip.orderedPoints.last().copy(coordinate = geometry.last())
        val stops = listOf(start, end)
        val distance = RouteLine(geometry).lengthMeters
        val leg = trip.legs.first().copy(from = start.coordinate, to = end.coordinate, steps = emptyList(),
            geometry = geometry, distanceMeters = distance, durationSeconds = distance,
            destinationPointId = end.id, provider = MapProvider.BAIDU)
        val plan = trip.copy(orderedPoints = stops, selectedPoints = stops, legs = listOf(leg),
            initialStart = start.coordinate, estimatedDurationSeconds = leg.durationSeconds, mapProvider = MapProvider.BAIDU)
        state = mutableStateOf(StudyData.guidance(plan, 0))
        val style = if (isLiveMap) null else localStreetStyle(false)
        rule.setContent {
            AnitabiTheme(appearance) {
                window = requireNotNull(LocalActivity.current).window
                lineColor = routeColors().way
                CompositionLocalProvider(LocalPageControls provides controls, LocalRouteMapHost provides RoutePages,
                    LocalMapStyleJson provides style) {
                    Column(Modifier.fillMaxSize().systemBarsPadding()) {
                        if (isLiveMap && !pan) TrialAttribution(controls.status) {}
                        Box(Modifier.widthIn(max = 380.dp).weight(1f)) {
                            NavigationBackground(plan, state.value, NavigationKind.ROAD,
                                PaddingValues(bottom = 140.dp), map, isHeadingUp = headingUp.value)
                            if (pan) {
                                val gap = SheetInsets(liveBottom = 140.dp, settledBottom = 140.dp, start = 0.dp, expanded = false)
                                val guidance = GuidanceSettings(isHeadingUp = headingUp.value, onHeadingUpChange = { headingUp.value = it })
                                NavigationOverlay(plan, state.value, NavigationKind.ROAD, map, guidance, gap, false) {}
                            }
                        }
                    }
                }
            }
        }
    }

    // showUser animates through valid intermediate frames. Wait for the original follow zoom
    // before inspecting alignment or starting a gesture on the returned map.
    private fun ready(engine: Engine, atZoom: (Float) -> Boolean): SampleController {
        try {
            rule.waitUntil(timeoutMillis = 15_000) {
                rule.runOnUiThread {
                    controls.current?.let {
                        it.status.ready && !it.status.loading && it.status.engine == engine && atZoom(it.position.zoom) &&
                            (engine != Engine.MAINLAND || !isLiveMap || it.onVerifiedStreet) &&
                            ((it.overlay as RoutePageOverlay).baiduLinesDrawn > 0) == (isLiveMap && engine == Engine.MAINLAND)
                    } == true
                }
            }
        } finally {
            rule.runOnUiThread {
                val host = controls.current ?: return@runOnUiThread
                val deck = host.deck
                val f = deck.nativeFrames
                val summary = "NAV_ZOOM engine=${host.status.engine} view=${map.view} zoom=${host.position.zoom}" +
                    " mounts=${deck.mounted} releases=${deck.released} native=${deck.nativeStreet}" +
                    " reason=${host.status.reason} valid=${host.onVerifiedStreet} auth=${deck.authCode}" +
                    " lines=${(host.overlay as RoutePageOverlay).baiduLinesDrawn} tiles=${f.tile} match=${f.matched}" +
                    " loaded=${f.loaded} issued=${f.issued} rendered=${f.rendered} invalid=${f.invalid} mismatch=${f.mismatch}" +
                    " loadMs=${f.loadMs} renderMs=${f.renderMs} first=${f.firstFrame} controlDp=${f.lastAlignment?.maxControlDp}" +
                    " reread=${f.rechecked} corrections=${f.corrected} scale=${f.lastAlignment?.scaleError} anchorDp=${f.lastAlignment?.anchorDp}"
                InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                    putString("stream", "\n$summary\n")
                })
            }
        }
        return rule.runOnIdle {
            requireNotNull(controls.current).also {
                assertEquals(1, it.deck.count)
                if (engine == Engine.MAINLAND && isLiveMap) {
                    assertTrue(it.deck.nativeFrames.lastAlignment?.acceptable == true)
                    assertFalse(it.status.copyright.isNullOrBlank())
                }
            }
        }
    }

    private fun pinchOut() {
        rule.onNodeWithTag("page-map").performTouchInput {
            pinch(Offset(.18f * width, centerY), Offset(.38f * width, centerY),
                Offset(.82f * width, centerY), Offset(.62f * width, centerY))
        }
    }

    @Test fun inlandOverviewPinchAndEndKeepTheSameViewUntilTheMapLeavesTheMainland() {
        open(coastal = false)
        // Start on the same global view as the other isolated business page tests. Turning
        // on the experiment must keep the route off that view until the street frame is valid.
        val initial = ready(Engine.GLOBAL) { it > 15f }
        rule.runOnIdle {
            assertEquals(0, (initial.overlay as RoutePageOverlay).baiduLinesDrawn)
            controls.switch(true)
        }
        val host = ready(Engine.MAINLAND) { it > 15f }
        assertSame(initial, host)
        val original = rule.runOnIdle { host.deck.owner }
        val followZoom = rule.runOnIdle { host.position.zoom }
        val mounts = rule.runOnIdle { host.deck.mounted }
        rule.runOnIdle { map.showOverview() }
        ready(Engine.MAINLAND) { it <= 11f }
        rule.runOnIdle {
            val camera = requireNotNull(host.currentCamera)
            for (stop in requireNotNull(state.value.plan).orderedPoints) {
                assertTrue(camera.layout.content.contains(camera.project(stop.coordinate)))
                assertTrue(camera.layout.content.contains(requireNotNull(host.deck.projected(stop.coordinate))))
            }
        }
        rule.runOnIdle { map.showUser() }
        ready(Engine.MAINLAND) { it == followZoom }
        rule.runOnIdle { host.place(host.position.copy(zoom = 11.75f)) }
        ready(Engine.MAINLAND) { it == 11.75f }
        pinchOut()
        ready(Engine.MAINLAND) { it < 11f }
        rule.runOnIdle {
            assertEquals(GuidanceView.FREE, map.view)
            assertSame(original, host.deck.owner)
            assertEquals(mounts, host.deck.mounted)
            assertEquals(0, state.value.progress?.legIndex)
            state.value = state.value.copy(isRunning = false)
        }
        // Normal browsing now uses the same geographic rule. Ending navigation removes
        // only the pinch limit, so the remaining inland overview stays on its current map.
        rule.waitForIdle()
        rule.runOnIdle { host.zoom(10f - host.position.zoom) }
        ready(Engine.MAINLAND) { it == 10f }
        rule.runOnIdle {
            assertSame(original, host.deck.owner)
            host.place(host.position.copy(center = SampleScene.stop.coordinate))
        }
        if (isLiveMap) {
            ready(Engine.MAINLAND) { it == 10f }
            rule.runOnIdle {
                assertTrue(host.onVerifiedStreet)
                host.place(host.position.copy(center = GeoPoint(31.6, 122.6)))
            }
        }
        ready(Engine.GLOBAL) { it == 10f }
        rule.runOnIdle {
            assertSame(host, controls.current)
            assertEquals(0, (host.overlay as RoutePageOverlay).baiduLinesDrawn)
        }
    }

    @Test fun dragAndRecenterKeepBaiduRouteOnEveryCommittedStreetDraw() = checkDrag(advancing = false)

    @Test fun darkMapRetainsTheRouteWhileProgressChangesUnderTheFinger() = checkDrag(advancing = true)

    private fun checkDrag(advancing: Boolean) {
        open(coastal = true, pan = true, appearance = if (advancing) AppAppearance.DARK else AppAppearance.LIGHT)
        val host = ready(Engine.MAINLAND) { it > 15f }
        val layer = host.overlay as RoutePageOverlay
        val line = RouteLine(requireNotNull(state.value.plan).legs.single().geometry)
        var ticks = 0
        fun drag(from: Offset, to: Offset) {
            var events = 0
            NativeTouch.drag(from, to, steps = 20) {
                // Move the split as actual touch events arrive, without starting a GPS service.
                events++
                if (advancing && (events == 7 || events == 15)) rule.runOnUiThread {
                    val distance = ++ticks * 1.5
                    val point = requireNotNull(line.pointAt(distance))
                    state.value = state.value.copy(currentLocation = point, routePosition = line.locate(point, distance))
                }
            }
        }
        var frames = 0
        var missing = 0
        var moving = 0
        val original = rule.runOnIdle { requireNotNull(host.deck.owner) }
        val strip = if (!isLiveMap) null else rule.runOnIdle {
            RouteStripProbe(window, host.deck, lineColor).apply { start() }
        }
        val start = rule.runOnIdle {
            val origin = IntArray(2).also(host.deck::getLocationOnScreen)
            layer.onRouteDraw = { lease, lines ->
                frames++
                if (!host.status.ready) moving++
                if (lease !== original || (lines > 0) != isLiveMap) missing++
            }
            Offset(origin[0] + host.deck.width * .40f, origin[1] + host.deck.height * .42f)
        }
        try {
            if (strip != null) {
                rule.waitUntil(timeoutMillis = 6_000) { rule.runOnUiThread { strip.hits >= 2 } }
                rule.runOnUiThread { strip.beginDrag() }
            }
            val delta = Offset(110f, 72f)
            repeat(2) {
                drag(start, start + delta)
                ready(Engine.MAINLAND) { it > 15f }
                rule.runOnIdle { assertEquals(GuidanceView.FREE, map.view) }
                val credit = rule.onNodeWithTag("map-credits").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val pill = rule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                assertFalse("Recenter overlaps map attribution", credit.overlaps(pill))
                drag(start + delta, start)
                ready(Engine.MAINLAND) { it > 15f }
            }
            rule.runOnIdle { map.showUser() }
            ready(Engine.MAINLAND) { it > 15f }
            rule.runOnIdle {
                assertSame(original, host.deck.owner)
                assertEquals(GuidanceView.FOLLOW, map.view)
                assertEquals(0, state.value.progress?.legIndex)
                assertEquals(1, host.deck.count)
                if (advancing) {
                    assertEquals(8, ticks)
                    assertEquals(12.0, requireNotNull(state.value.routePosition).alongMeters, 0.1)
                }
            }
        } finally {
            rule.runOnUiThread { strip?.stop(); layer.onRouteDraw = null }
            if (strip != null) rule.waitUntil(timeoutMillis = 2_000) { rule.runOnUiThread { !strip.pending } }
            val summary = rule.runOnUiThread {
                val lines = host.deck.displayedRouteLines
                "NAV_ZOOM dragFrames=$frames moving=$moving incorrect=$missing live=$isLiveMap ticks=$ticks" +
                    " hits=${strip?.hits} misses=${strip?.misses} errors=${strip?.errors} gap=${strip?.longestMiss}" +
                    " travelPx=${strip?.travel} created=${lines?.creations} fallback=${lines?.useCanvas}"
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                putString("stream", "\n$summary\n")
            })
        }
        if (strip != null) {
            assertTrue(strip.hits > 5)
            assertTrue("The colored path must actually move with a 110px drag", strip.travel > 70)
            assertEquals(0, strip.errors)
            assertEquals(0, strip.misses)
            rule.runOnIdle {
                // One continuing route plus a single additional passed line once we start walking.
                assertEquals(if (advancing) 2 else 1, host.deck.displayedRouteLines?.creations)
                assertEquals(false, host.deck.displayedRouteLines?.useCanvas)
            }
        }
        assertTrue("Must include intermediate frames", moving > 0)
        assertEquals("Route disappeared during a pan or appeared without native tiles", 0, missing)
    }

    // Exercise the same active trip guard as the installed app. No navigation service,
    // location permission, voice or route search is started by these in-memory states.
    private fun withNavigation(action: (SampleController) -> Unit) {
        open(coastal = true, pan = true, appearance = AppAppearance.DARK)
        val host = ready(Engine.MAINLAND) { it > 15f }
        val prior = NavigationRuntime.state.value
        check(!prior.isInHand)
        try {
            NavigationRuntime.set(state.value)
            action(host)
        } finally {
            NavigationRuntime.set(prior)
        }
    }

    @Test fun endingTheTripWhileStoppedReleasesTheSuspendedMap() = withNavigation { host ->
        val scenario = rule.activityRule.scenario
        scenario.moveToState(Lifecycle.State.CREATED)
        rule.runOnUiThread {
            assertEquals(isLiveMap, host.deck.streetPaused)
            NavigationRuntime.update { it.copy(isRunning = false) }
            state.value = state.value.copy(isRunning = false)
        }
        rule.waitUntil(timeoutMillis = 3_000) { rule.runOnUiThread { host.deck.count == 0 } }
        rule.runOnUiThread {
            assertFalse(host.deck.streetPaused)
            assertEquals(host.deck.mounted, host.deck.released)
            assertFalse(host.onVerifiedStreet)
            controls.switch(false)
        }
        scenario.moveToState(Lifecycle.State.RESUMED)
        ready(Engine.GLOBAL) { it > 15f }
    }

    @Test fun backgroundAndReturnReusesTheVerifiedNavigationMapUntilTheStreetGrantEnds() = withNavigation { host ->
        val first = rule.runOnIdle { host.deck.owner }
        val lines = rule.runOnIdle { host.deck.displayedRouteLines }
        val gaps = rule.runOnIdle { host.deck.drawsWithoutMap }
        val scenario = rule.activityRule.scenario
        var retained = 0
        val home = InstrumentationRegistry.getArguments().getString("returnViaHome") == "emulator"
        if (home) check(android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
        repeat(3) { round ->
            if (home) {
                val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                check(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                rule.waitUntil(timeoutMillis = 5_000) { scenario.state == Lifecycle.State.CREATED }
                SystemClock.sleep(1_000)
            } else scenario.moveToState(Lifecycle.State.CREATED)
            rule.runOnUiThread {
                assertFalse(host.onVerifiedStreet)
                assertEquals(isLiveMap, host.deck.streetPaused)
                if (isLiveMap) assertFalse(host.deck.isEnabled)
                assertFalse(host.status.ready)
                val previous = host.deck.nativeFrames.issued
                val old = host.position
                host.follow(old.copy(center = old.center.copy(latitude = old.center.latitude + .00001)))
                assertEquals(previous, host.deck.nativeFrames.issued)
            }
            val start = SystemClock.elapsedRealtime()
            if (home) {
                // ActivityScenario can close its own transparent activity, but Home
                // actually moves the task away. Bring that same task to the front.
                val command = "am start -W --activity-single-top -n cn.anitabi.navigator.baidutest/androidx.activity.ComponentActivity"
                val response = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
                ParcelFileDescriptor.AutoCloseInputStream(response).bufferedReader().use { reader ->
                    check(reader.readText().contains("Status: ok"))
                }
                rule.waitUntil(timeoutMillis = 5_000) { scenario.state == Lifecycle.State.RESUMED }
            } else scenario.moveToState(Lifecycle.State.RESUMED)
            val shown = SystemClock.elapsedRealtime()
            val probe = if (!isLiveMap) null else rule.runOnUiThread {
                RouteStripProbe(window, host.deck, lineColor).apply { start() }
            }
            try {
                if (probe != null) rule.waitUntil(timeoutMillis = 15_000) { rule.runOnUiThread { probe.hits > 0 } }
                val visible = SystemClock.elapsedRealtime()
                assertSame(host, ready(Engine.MAINLAND) { it > 15f })
                rule.runOnIdle {
                    val ownerKept = host.deck.owner === first && lines === host.deck.displayedRouteLines
                    if (ownerKept) retained++
                    assertEquals(GuidanceView.FOLLOW, map.view)
                    assertEquals(0, state.value.progress?.legIndex)
                    assertTrue(host.deck.isEnabled)
                    val stats = "NAV_ZOOM resume=$round home=$home kept=$ownerKept mounts=${host.deck.mounted}" +
                        " releases=${host.deck.released} gaps=${host.deck.drawsWithoutMap - gaps}" +
                        " openMs=${shown - start} lineMs=${visible - shown} misses=${probe?.misses}" +
                        " noSurface=${probe?.noSurface} errors=${probe?.errors}"
                    InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                        putString("stream", "\n$stats\n")
                    })
                    if (probe != null) {
                        assertEquals(0, probe.errors)
                        assertTrue("Route waited for a new map", visible - shown < 1_000)
                    }
                }
            } finally {
                rule.runOnUiThread { probe?.stop() }
                if (probe != null) rule.waitUntil(timeoutMillis = 2_000) { rule.runOnUiThread { !probe.pending } }
            }
        }
        if (isLiveMap) {
            assertEquals(3, retained)
            rule.runOnIdle {
                assertEquals(1, host.deck.mounted)
                assertEquals(0, host.deck.released)
                assertEquals(gaps, host.deck.drawsWithoutMap)
                assertEquals(1, lines?.creations)
            }
        } else assertEquals(0, retained)
        // Revoke the page's local grant while paused. Do not edit device consent.
        scenario.moveToState(Lifecycle.State.CREATED)
        rule.runOnUiThread {
            controls.agree(false)
            assertEquals(0, host.deck.count)
        }
        scenario.moveToState(Lifecycle.State.RESUMED)
        ready(Engine.GLOBAL) { it > 15f }
        rule.runOnIdle {
            assertNotSame(first, host.deck.owner)
            assertNull(host.deck.displayedRouteLines)
        }
    }

    @Test fun followTurnsTheBaiduGroundAndNorthUpSwitchesBackWithoutReload() {
        // The lab has no device location or compass. Drive the real heading animation
        // through its existing route-bearing fallback, with an eastbound authored path.
        open(coastal = true, pan = true, turning = true, appearance = AppAppearance.DARK)
        val host = ready(Engine.MAINLAND) { it > 15f }
        val first = rule.runOnIdle { host.deck.owner }
        fun verify(degrees: Float) {
            fun error(actual: Float) = kotlin.math.abs((actual - degrees + 540f).mod(360f) - 180f)
            try {
                rule.waitUntil(timeoutMillis = 15_000) {
                    rule.runOnUiThread {
                        host.status.ready && host.status.engine == Engine.MAINLAND && error(host.position.bearing) < .1f &&
                            (!isLiveMap || host.onVerifiedStreet)
                    }
                }
                rule.runOnIdle {
                    assertSame(first, host.deck.owner)
                    assertEquals(GuidanceView.FOLLOW, map.view)
                    assertEquals(1, host.deck.count)
                    val shot = requireNotNull(host.currentCamera).snapshot()
                    val proof = requireNotNull(shot.measure(host.deck::projected))
                    assertTrue("Projected controls must agree at $degrees", proof.acceptable)
                    val east = requireNotNull(host.deck.projected(shot.controls[1]))
                    val anchor = requireNotNull(host.deck.projected(shot.anchor))
                    if (degrees == 90f) assertTrue("East must be up", east.y < anchor.y && kotlin.math.abs(east.x - anchor.x) < 15)
                    if (degrees == 0f) assertTrue("East must be right", east.x > anchor.x && kotlin.math.abs(east.y - anchor.y) < 15)
                    if (isLiveMap) assertEquals(1, host.deck.displayedRouteLines?.creations)
                }
                if (isLiveMap) {
                    val (center, scale) = rule.runOnIdle {
                        val origin = IntArray(2).also(host.deck::getLocationInWindow)
                        val dot = requireNotNull(host.deck.projected(requireNotNull(state.value.currentLocation)))
                        ScreenPoint(origin[0] + dot.x, origin[1] + dot.y) to host.deck.resources.displayMetrics.density * USER_SCALE
                    }
                    rule.waitUntil(timeoutMillis = 2_000) {
                        arrowMatches(window, center, scale, dark = true, right = degrees == 0f)
                    }
                }
            } finally {
                val summary = rule.runOnUiThread {
                    val stats = host.deck.nativeFrames
                    "NAV_ZOOM heading=$degrees bearing=${host.position.bearing} engine=${host.status.engine}" +
                        " reason=${host.status.reason} views=${host.deck.mounted} issued=${stats.issued} mismatch=${stats.mismatch}" +
                        " controlDp=${stats.lastAlignment?.maxControlDp} anchorDp=${stats.lastAlignment?.anchorDp}"
                }
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                    putString("stream", "\n$summary\n")
                })
            }
        }
        verify(90f)
        val turn = rule.onNodeWithTag(TestTags.NAVIGATION_ORIENTATION)
        turn.assertIsDisplayed().performClick()
        verify(0f)
        turn.assertIsDisplayed().performClick()
        verify(90f)
        for (facing in listOf(180f, 270f, 359.85f, .2f, 34.6f, 90f)) {
            rule.runOnIdle {
                state.value = state.value.copy(routePosition = requireNotNull(state.value.routePosition).copy(bearingDegrees = facing))
            }
            verify(facing)
        }
        val start = rule.runOnIdle {
            val origin = IntArray(2).also(host.deck::getLocationOnScreen)
            Offset(origin[0] + host.deck.width * .40f, origin[1] + host.deck.height * .42f)
        }
        val probe = if (!isLiveMap) null else rule.runOnIdle {
            RouteStripProbe(window, host.deck, lineColor).apply { start() }
        }
        try {
            if (probe != null) {
                rule.waitUntil(timeoutMillis = 4_000) { rule.runOnUiThread { probe.hits >= 2 } }
                rule.runOnUiThread { probe.beginDrag() }
            }
            NativeTouch.drag(start, start + Offset(110f, 72f), steps = 20)
            ready(Engine.MAINLAND) { it > 15f }
            rule.runOnIdle {
                assertEquals(GuidanceView.FREE, map.view)
                assertEquals(90f, host.position.bearing, .1f)
            }
            rule.onNodeWithTag(TestTags.NAVIGATION_RECENTER).assertIsDisplayed().performClick()
            verify(90f)
        } finally {
            rule.runOnUiThread { probe?.stop() }
            if (probe != null) rule.waitUntil(timeoutMillis = 2_000) { rule.runOnUiThread { !probe.pending } }
        }
        if (probe != null) {
            assertTrue(probe.hits > 5 && probe.travel > 70)
            assertEquals(0, probe.misses)
            assertEquals(0, probe.errors)
        }
    }

    @Test fun startingOnBaiduAndPinchingAtTheCoastNeverSendsTheMixedViewport() {
        open(coastal = true)
        val host = ready(Engine.MAINLAND) { it > 15f }
        val original = rule.runOnIdle { host.deck.owner }
        val followZoom = rule.runOnIdle { host.position.zoom }
        val seen = mutableListOf<BusinessCamera>()
        val mask = if (isLiveMap) runBlocking { host.approvedCoverage() } else StudyMap.coverage()
        fun reserve(view: BusinessCamera) = if (isLiveMap) MainlandCoverage.margins(view).keepPx
            else 64f * view.layout.density
        rule.runOnIdle {
            host.deck.onStreetCommand = { seen += it.camera }
            host.zoom(9f - host.position.zoom)
        }
        val edge = ready(Engine.MAINLAND) { it in 9.01f..15.99f }
        val atLimit = rule.runOnIdle { requireNotNull(edge.currentCamera) }
        val focus = atLimit.layout.content.center
        val beyond = atLimit.move(focus, focus, -.02f)
        assertEquals(Coverage.MIXED, mask.classify(beyond.footprint(reserve(beyond))))
        pinchOut()
        ready(Engine.MAINLAND) { it in 9.01f..15.99f }
        val commands = rule.runOnIdle {
            assertEquals(GuidanceView.FREE, map.view)
            assertEquals(0, state.value.progress?.legIndex)
            assertSame(original, host.deck.owner)
            assertEquals(1, host.deck.mounted)
            seen.toList()
        }
        assertTrue(commands.isNotEmpty())
        for (camera in commands) assertEquals(Coverage.INSIDE, mask.classify(camera.footprint(reserve(camera))))
        rule.runOnIdle { map.showUser() }
        ready(Engine.MAINLAND) { it == followZoom }
        rule.runOnIdle {
            assertSame(original, host.deck.owner)
            state.value = state.value.copy(isRunning = false)
        }
        rule.waitForIdle()
        rule.runOnIdle { host.zoom(9f - host.position.zoom) }
        ready(Engine.GLOBAL) { it == 9f }
    }
}
