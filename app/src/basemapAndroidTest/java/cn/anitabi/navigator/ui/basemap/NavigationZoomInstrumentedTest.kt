package cn.anitabi.navigator.ui.basemap

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.navigation.RouteLine
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.map.GuidanceView
import cn.anitabi.navigator.ui.map.LocalMapStyleJson
import cn.anitabi.navigator.ui.map.LocalRouteMapHost
import cn.anitabi.navigator.ui.navigation.GuidanceMapState
import cn.anitabi.navigator.ui.navigation.NavigationBackground
import cn.anitabi.navigator.ui.navigation.NavigationKind
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Same authored trip in both isolated packages. No search, GPS or navigation service. */
class NavigationZoomInstrumentedTest {
    @get:Rule val rule = createComposeRule()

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

    private fun open(coastal: Boolean) {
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
        controls = PageControls(example).apply {
            agree(true) // The live purpose must already have been granted. This does not persist it.
            switch(coastal)
        }
        val trip = StudyData.plan()
        val geometry = if (coastal) trip.legs.flatMap { it.geometry }.distinct()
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
            AnitabiTheme {
                CompositionLocalProvider(LocalPageControls provides controls, LocalRouteMapHost provides RoutePages,
                    LocalMapStyleJson provides style) {
                    Column(Modifier.fillMaxSize().systemBarsPadding()) {
                        if (isLiveMap) TrialAttribution(controls.status) {}
                        Box(Modifier.widthIn(max = 380.dp).weight(1f)) {
                            NavigationBackground(plan, state.value, NavigationKind.ROAD,
                                PaddingValues(bottom = 140.dp), map, isHeadingUp = false)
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

    @Test fun dragAndRecenterKeepBaiduRouteOnEveryCommittedStreetDraw() {
        open(coastal = true)
        val host = ready(Engine.MAINLAND) { it > 15f }
        val layer = host.overlay as RoutePageOverlay
        var frames = 0
        var missing = 0
        var moving = 0
        val original = rule.runOnIdle { requireNotNull(host.deck.owner) }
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
            val delta = Offset(110f, 72f)
            repeat(2) {
                NativeTouch.drag(start, start + delta, steps = 20)
                ready(Engine.MAINLAND) { it > 15f }
                rule.runOnIdle { assertEquals(GuidanceView.FREE, map.view) }
                NativeTouch.drag(start + delta, start, steps = 20)
                ready(Engine.MAINLAND) { it > 15f }
            }
            rule.runOnIdle { map.showUser() }
            ready(Engine.MAINLAND) { it > 15f }
            rule.runOnIdle {
                assertSame(original, host.deck.owner)
                assertEquals(GuidanceView.FOLLOW, map.view)
                assertEquals(0, state.value.progress?.legIndex)
                assertEquals(1, host.deck.count)
            }
        } finally {
            rule.runOnUiThread { layer.onRouteDraw = null }
            val summary = "NAV_ZOOM dragFrames=$frames moving=$moving incorrect=$missing live=$isLiveMap"
            InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                putString("stream", "\n$summary\n")
            })
        }
        assertTrue("Must include intermediate frames", moving > 0)
        assertEquals("Route disappeared during a pan or appeared without native tiles", 0, missing)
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
