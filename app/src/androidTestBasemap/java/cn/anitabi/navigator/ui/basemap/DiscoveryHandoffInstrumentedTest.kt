package cn.anitabi.navigator.ui.basemap

import android.os.Bundle
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.discovery.map.*
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Exercises the same camera-command stream as the home card. All numbers and artwork are local. */
class DiscoveryHandoffInstrumentedTest {
    @get:Rule val rule = createComposeRule()
    private val controls = PageControls(StudyMap).apply { agree(true); switch(true) }
    private var command by mutableStateOf<DiscoveryCameraCommand?>(null)
    private var accuracy by mutableDoubleStateOf(25.0)
    private var location by mutableStateOf<GeoPoint?>(SampleScene.stop.coordinate)
    private var dark by mutableStateOf(false)
    private var half by mutableStateOf(false)
    private val completed = mutableListOf<Long>()
    private var manualMoves = 0
    private var visible = emptySet<String>()
    private var hits = emptyList<String>()
    private var unsafe = 0
    private var streetCommands = 0
    private val host get() = requireNotNull(controls.current)
    private val street get() = host.overlay as DiscoveryPageOverlay
    private val area = ViewportCoverage.testOnly(listOf(SampleScene.testArea))
    private val here = SampleScene.stop.coordinate
    private val abroad = requireNotNull(SampleScene.find("下北泽")).center

    private fun open(points: List<DiscoveryMapPoint> = listOf(DiscoveryMapPoint("first", 1, here, "街角", 0xff008876.toInt()))) {
        check(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "cn.anitabi.navigator.baidutest")
        rule.setContent {
            AnitabiTheme(if (dark) AppAppearance.DARK else AppAppearance.LIGHT) {
                CompositionLocalProvider(LocalPageControls provides controls, LocalDiscoveryMapHost provides DiscoveryPages) {
                    DiscoveryMap(
                        "synthetic", points, emptySet(), null, false, dark, DiscoveryMapPadding(0, 100, 0, if (half) 760 else 340),
                        command, onVisibleIdsChanged = { visible = it }, onPointClick = { hits = listOf(it) },
                        onOverlapClick = { hits = it }, onCameraChanged = {},
                        onManualMove = { manualMoves++; command = null },
                        onUnavailable = { error("Offline map failed") }, modifier = Modifier.fillMaxSize(),
                        onCameraCommandApplied = { sequence, _ -> completed += sequence; command = null },
                        startCamera = SampleScene.shanghai, motion = DiscoveryMotion { true },
                        userLocation = location, userHeading = 70f, userAccuracyMeters = accuracy,
                        userLocationApproximate = accuracy > 150,
                    )
                }
            }
        }
        await { controls.current?.status?.let { it.ready && !it.loading && it.engine == Engine.MAINLAND } == true && visible.isNotEmpty() }
        rule.runOnIdle {
            host.deck.onStreetCommand = { shot ->
                streetCommands++
                if (area.classify(shot.camera.footprint(64 * shot.camera.layout.density)) != Coverage.INSIDE) unsafe++
            }
        }
    }

    private fun await(condition: () -> Boolean) {
        rule.waitUntil(timeoutMillis = 15_000) { rule.runOnUiThread(condition) }
    }

    @Test fun approximateRelocatesUseOneStreetViewEvenWhenFixesDriftOrDisappear() {
        open()
        val original = rule.runOnIdle { host.deck.owner to host.deck.mounted }
        repeat(3) { attempt ->
            val target = here.copy(longitude = here.longitude + (attempt + 1) * .00025)
            rule.runOnIdle {
                accuracy = listOf(900.0, 2600.0, 6100.0)[attempt]
                location = target
                command = DiscoveryCameraCommand.Locate(attempt + 1L, target, 13f, animate = true)
            }
            await { completed.size == attempt + 1 && host.status.ready && !host.status.loading }
            rule.runOnIdle {
                assertEquals(target, host.position.center)
                assertEquals(SampleScene.shanghai.zoom, host.position.zoom)
                assertSame(original.first, host.deck.owner)
                assertEquals(original.second, host.deck.mounted)
                assertEquals(0, unsafe)
                assertEquals(0, manualMoves)
                location = null
            }
        }
        rule.runOnIdle {
            assertEquals(listOf(1L, 2L, 3L), completed)
            assertTrue(streetCommands > 0)
            assertEquals(1, host.deck.count)
        }
    }

    @Test fun movingFromACachedToAFreshFixReplacesTheCommandAndKeepsTheStreetView() {
        open()
        val previous = rule.runOnIdle {
            command = DiscoveryCameraCommand.Locate(1L, here.copy(latitude = here.latitude + .0005), 17f, true)
            host.deck.owner to host.deck.mounted
        }
        await { host.position.center != here && command != null }
        val latest = here.copy(longitude = here.longitude - .0004)
        rule.runOnUiThread { command = DiscoveryCameraCommand.Locate(2L, latest, 17f, true) }
        await { completed.isNotEmpty() && host.status.ready }
        rule.runOnIdle {
            assertEquals(listOf(2L), completed)
            assertEquals(latest, host.position.center)
            assertSame(previous.first, host.deck.owner)
            assertEquals(previous.second, host.deck.mounted)
            assertEquals(0, unsafe)
        }
    }

    @Test fun restoredSubdegreeRotationKeepsTheChosenBlockAndLetsDiscoveryUseStreet() {
        command = DiscoveryCameraCommand.Restore(1L, SampleScene.shanghai.copy(bearing = 359.8f))
        open()
        await { completed == listOf(1L) }
        rule.runOnIdle {
            assertEquals(SampleScene.shanghai, host.position)
            assertEquals(Engine.MAINLAND, host.deck.owner?.engine)
        }
    }

    @Test fun turningOffStreetDuringLocateReleasesTheAnimationAndLetsGlobalOpen() {
        open()
        rule.runOnIdle {
            command = DiscoveryCameraCommand.Locate(1L, here.copy(latitude = here.latitude + .0005), 17f, true)
        }
        await { host.position.center != here && command != null }
        val issued = rule.runOnUiThread { controls.switch(false); streetCommands }
        await { host.status.engine == Engine.GLOBAL && host.status.ready && !host.status.loading }
        rule.runOnIdle {
            assertTrue(completed.isEmpty())
            assertEquals(issued, streetCommands)
            assertEquals(1, host.deck.count)
            command = null
            controls.switch(true)
        }
        await { host.status.engine == Engine.MAINLAND && host.status.ready }
        rule.runOnIdle {
            assertEquals(1, host.deck.count)
            assertTrue(completed.isEmpty())
            assertEquals(0, unsafe)
        }
    }

    @Test fun cancelledLocateDuringLocalMotionReturnsControlWithoutAGlobalDetour() {
        open()
        val original = rule.runOnIdle {
            command = DiscoveryCameraCommand.Locate(1L, here.copy(latitude = here.latitude + .0005), 17f, true)
            host.deck.owner to host.deck.mounted
        }
        await { host.position.center != here && command != null }
        val interrupted = rule.runOnUiThread { command = null; host.position }
        await { host.status.ready && !host.status.loading }
        rule.runOnIdle {
            assertTrue(completed.isEmpty())
            assertSame(original.first, host.deck.owner)
            assertEquals(original.second, host.deck.mounted)
            assertEquals(0, unsafe)
            assertTrue(host.position.zoom >= interrupted.zoom)
            assertTrue(host.position.zoom < 17f)
        }
    }

    @Test fun animatedOverseasLocateHasOneCompletionAndNoStreetCommandOnItsPath() {
        open()
        rule.runOnIdle { command = DiscoveryCameraCommand.Locate(1L, abroad, 16f, animate = true) }
        await { completed.isNotEmpty() }
        rule.runOnIdle {
            assertEquals(listOf(1L), completed)
            assertEquals(0, unsafe)
            assertEquals(0, streetCommands)
            assertEquals(abroad, host.position.center)
            assertEquals(Engine.GLOBAL, host.status.engine)
            assertEquals(1, host.deck.count)
            command = DiscoveryCameraCommand.Restore(2L, SampleScene.shanghai)
        }
        await { completed.size == 2 && host.status.engine == Engine.MAINLAND && host.status.ready }
        rule.runOnIdle {
            assertEquals(listOf(1L, 2L), completed)
            assertTrue(streetCommands > 0)
            assertEquals(0, unsafe)
            assertEquals(0, manualMoves)
        }
    }

    @Test fun aDragInterruptsAFlightAndLateCompletionCannotStealTheCamera() {
        open()
        rule.runOnIdle { command = DiscoveryCameraCommand.Locate(1L, abroad, 16f, animate = true) }
        await { host.deck.owner?.engine == Engine.GLOBAL && host.position.center != here && command != null }
        val at = rule.runOnUiThread {
            check(host.deck.hasWindowFocus())
            val origin = IntArray(2).also(host.deck::getLocationOnScreen)
            Offset(origin[0] + host.deck.width * .45f, origin[1] + host.deck.height * .42f)
        }
        NativeTouch.drag(at, at + Offset(185f, 0f))
        await { manualMoves > 0 && host.status.ready && !host.status.loading }
        rule.runOnIdle {
            assertTrue(completed.isEmpty())
            assertEquals(1, manualMoves)
            assertNotEquals(abroad, host.position.center)
            assertEquals(0, unsafe)
            assertNull(command)
        }
    }

    @Test fun fiftyThousandPlacesRetainEveryLocalHitAndReuseTheSnapshotThroughThemeAndMasterSwitch() {
        val count = 50_000
        val local = 128
        val points = List(count) { i ->
            val point = if (i < local) here else GeoPoint(35.0, 139.0 + i * .00001)
            DiscoveryMapPoint(i.toString().padStart(5, '0'), 1L, point, "自建", 0xff337777.toInt())
        }
        open(points)
        val initial = rule.runOnIdle {
            val frame = requireNotNull(street.screenDots)
            assertEquals(count, frame.snapshot.size)
            assertEquals(local, frame.points.size)
            assertEquals(local, visible.size)
            host.deck.confirmedTap(frame.points.first().screen)
            assertEquals(points.take(local).map { it.id }.reversed(), hits)
            controls.switch(false)
            frame.snapshot
        }
        await { host.status.engine == Engine.GLOBAL && host.status.ready }
        rule.runOnIdle { controls.switch(true) }
        await { host.status.engine == Engine.MAINLAND && host.status.ready }
        val prior = rule.runOnIdle {
            assertSame(initial, street.screenDots?.snapshot)
            half = true
            host
        }
        await { host.currentCamera?.layout?.padding?.bottom == 760 && host.status.ready }
        // A theme change keeps the page and its index. Only the street texture is replaced.
        val (last, lease, released) = rule.runOnIdle {
            Triple(host.position, requireNotNull(host.deck.owner), host.deck.released).also { dark = true }
        }
        await {
            controls.current === prior && host.deck.owner !== lease &&
                host.status.engine == Engine.MAINLAND && host.status.ready && !host.status.loading
        }
        rule.runOnIdle {
            assertSame(prior, host)
            assertEquals(last, host.position)
            assertTrue(requireNotNull(host.deck.owner).generation > lease.generation)
            assertEquals(released + 1, host.deck.released)
            assertEquals(1, host.deck.mounted - host.deck.released)
            assertEquals(1, host.deck.count)
            val frame = requireNotNull(street.screenDots)
            assertSame(initial, frame.snapshot)
            assertEquals(local, frame.points.size)
            hits = emptyList()
            host.deck.confirmedTap(frame.points.first().screen)
            assertEquals(points.take(local).map { it.id }.reversed(), hits)
            assertEquals(0, unsafe)
            assertEquals(local, hits.size)
            InstrumentationRegistry.getInstrumentation().sendStatus(2, Bundle().apply {
                putString("stream", "\nBASEMAP_BATCH total=$count visible=$local hits=${hits.size} reused=true\n")
            })
        }
    }
}
