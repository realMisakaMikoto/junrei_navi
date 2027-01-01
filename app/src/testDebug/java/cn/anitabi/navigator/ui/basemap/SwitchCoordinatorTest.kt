package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.core.model.GeoPoint
import org.junit.Assert.*
import org.junit.Test

class SwitchCoordinatorTest {
    private class FakeHost : MapHost {
        val live = mutableSetOf<MapLease>()
        val mounts = mutableListOf<Frame>()
        val commands = mutableListOf<Pair<Engine, CameraSnapshot>>()
        val releases = mutableSetOf<MapLease>()
        val commits = mutableListOf<MapLease>()
        var input: MapLease? = null
        var failMount = false
        var applied: (Frame) -> Unit = {}
        override fun mount(frame: Frame, camera: CameraSnapshot) {
            check(live.add(frame.view))
            mounts += frame
            if (failMount) throw UnsatisfiedLinkError()
            apply(frame, camera)
        }
        override fun apply(frame: Frame, camera: CameraSnapshot, correction: Alignment?) {
            check(frame.view in live)
            commands += frame.view.engine to camera
            if (input === frame.view) applied(frame)
        }
        override fun commit(view: MapLease, previous: MapLease?) {
            assertSame(previous, input)
            assertTrue(view in live)
            input = view
            commits += view
        }
        override fun release(view: MapLease) {
            assertTrue(live.remove(view))
            assertTrue(releases.add(view))
            if (view === input) input = null
        }
    }

    private var time = 0L
    private var revision = 0L
    private val host = FakeHost()
    private val page = SwitchCoordinator(host) { time }
    private val ok = RenderProof(true, true, true, true, true, Alignment(0f,0f,0f,0f,0.0,0f))
    init { host.applied = { page.rendered(it, ok) } }
    private fun next(
        zoom: Float = 15f, access: Access = grants, area: Coverage = Coverage.INSIDE,
        interaction: Interaction = Interaction(), theme: Long = 0,
        centre: GeoPoint = GeoPoint(31.21, 121.47), layout: Long = 1,
    ): ViewRequest {
        val camera = camera(zoom, ++revision, centre, layoutVersion = layout)
        return ViewRequest(camera.snapshot(), CoverageResult(camera.version, area, area), access,
            interaction = interaction, theme = theme)
    }

    private fun advance(ms: Long) { time += ms; page.tick() }
    private fun finish() {
        page.rendered(requireNotNull(page.candidate), ok)
        page.tick()
        assertTrue(page.selectable)
        assertEquals(setOf(host.input), host.live)
    }
    private fun overview() { page.submit(next(10f, area = Coverage.MIXED)); finish() }
    private fun street() { page.submit(next()); advance(200); finish() }

    @Test fun ordinaryPagesResumeWithoutNavigationPrivilegesAndRejectOldInput() {
        for (scene in listOf(Scene.DISCOVERY, Scene.WALK_PREVIEW, Scene.DRIVE, Scene.CYCLE, Scene.TRANSIT)) {
            val request = next().let { it.copy(snapshot = it.snapshot.copy(scene = scene)) }
            page.submit(request)
            advance(200)
            finish()
            val old = requireNotNull(page.active)
            val count = host.commands.size
            assertTrue(page.press(old))
            page.background(old.view)
            assertFalse(page.lift(old))
            advance(70_000)
            assertEquals(count, host.commands.size)
            host.applied = {}
            page.submit(request)
            val resumed = requireNotNull(page.active)
            assertSame(old.view, resumed.view)
            assertFalse(host.commands.last().second.navigating)
            assertFalse(host.commands.last().second.canTurnStreet)
            page.rendered(old, ok)
            page.rendered(resumed, ok.copy(overlays = false))
            assertFalse(page.selectable)
            page.rendered(resumed, ok)
            assertTrue(page.accepts(resumed))
            assertFalse(page.accepts(old))
            page.background()
            assertTrue(host.live.isEmpty())
        }
    }

    @Test fun aNewPageInheritsNoProofOrLeaseEvenWithEqualCommandAndLayoutNumbers() {
        val old = next()
        page.submit(old)
        advance(200)
        finish()
        val retired = requireNotNull(page.active)
        page.background(retired.view)
        val incoming = SwitchCoordinator(host) { time }
        val request = old.copy(snapshot = old.snapshot.copy(scene = Scene.WALK_PREVIEW),
            coverage = old.coverage.copy(permittedPrevious = retired.version))
        val intent = incoming.interrupt()
        assertTrue(incoming.inheritStreet(request, intent, old.snapshot.camera) {
            host.live.add(it.view)
        })
        assertFalse(incoming.selectable)
        incoming.submit(request, intent)
        val current = requireNotNull(incoming.active)
        assertNotSame(retired.view, current.view)
        assertEquals(retired.version, current.version)
        assertEquals(1, host.mounts.size)
        assertEquals(2, host.commands.size)
        assertFalse(host.commands.last().second.navigating)
        page.close()
        page.close()
        incoming.rendered(retired, ok)
        incoming.fail(retired)
        incoming.rendered(current, ok.copy(renderedAfterCommand = false))
        incoming.rendered(current, ok.copy(cameraMatches = false))
        incoming.rendered(current, ok.copy(laidOut = false))
        assertFalse(incoming.selectable)
        assertEquals(setOf(current.view), host.live)
        incoming.rendered(current, ok)
        assertTrue(incoming.accepts(current))
        incoming.close()
        assertTrue(host.live.isEmpty())
    }

    @Test fun inheritanceRequiresBothTheActualOldCameraAndTheWholeSweptViewport() {
        val old = next().snapshot.camera
        val fresh = next().let { it.copy(coverage = it.coverage.copy(permittedPrevious = old.version)) }
        val intent = page.interrupt()
        val stale = page.interrupt()
        val bad = listOf(
            fresh.copy(coverage = fresh.coverage.copy(keep = Coverage.MIXED)),
            fresh.copy(coverage = fresh.coverage.copy(keep = Coverage.UNKNOWN)),
            fresh.copy(coverage = fresh.coverage.copy(version = old.version)),
            fresh.copy(coverage = fresh.coverage.copy(permittedPrevious = null)),
            fresh.copy(coverage = fresh.coverage.copy(permittedPrevious = fresh.snapshot.camera.version)),
            fresh.copy(interaction = Interaction(forceGlobal = true)),
            fresh.copy(snapshot = fresh.snapshot.copy(scene = Scene.PICK_EMPTY)),
            next(area = Coverage.EXCLUDED, centre = GeoPoint(35.68, 139.69)),
        ) + listOf(grants.copy(enabled = false), grants.copy(hasMaps = true), grants.copy(online = false),
            grants.copy(consent = false), grants.copy(consent = null), grants.copy(requestsBounded = false),
            grants.copy(sdkAvailable = false), grants.copy(keyBound = false), grants.copy(channelAllowed = false),
            grants.copy(scenes = emptySet())).map { fresh.copy(access = it) }
        assertFalse(page.inheritStreet(fresh, intent, old) { error("Superseded camera") })
        bad.forEach { rejected ->
            assertFalse(page.inheritStreet(rejected, stale, old) { error("Unverified texture") })
        }
        assertFalse(page.inheritStreet(fresh, stale, old) { false })
        assertNull(page.active)
        assertTrue(host.commands.isEmpty())
        page.close()
        assertFalse(page.inheritStreet(fresh, stale, old) { error("Disposed page") })
    }

    @Test fun pausingNavigationDropsInputUntilANewAuthorizedFrameResumesTheSameLease() {
        val request = next().let { it.copy(snapshot = it.snapshot.copy(scene = Scene.WALK_FOLLOW, navigating = true)) }
        page.submit(request)
        advance(200)
        finish()
        val old = requireNotNull(page.active)
        val count = host.commands.size
        page.background(old.view)
        page.rendered(old, ok)
        advance(10_000)
        assertFalse(page.selectable)
        assertFalse(page.accepts(old))
        assertEquals(count, host.commands.size)
        host.applied = {}
        page.submit(request)
        val resumed = requireNotNull(page.active)
        assertSame(old.view, resumed.view)
        assertNotEquals(old.command, resumed.command)
        page.rendered(old, ok)
        assertFalse(page.selectable)
        page.rendered(resumed, ok)
        assertTrue(page.accepts(resumed))
        assertEquals(1, host.mounts.size)
        assertEquals(count + 1, host.commands.size)
        page.background(resumed.view)
        page.close()
        page.close()
        assertEquals(setOf(old.view), host.releases)
        assertTrue(host.live.isEmpty())
    }

    @Test fun aPausedMapCannotReceiveACommandAfterRevocationOrAnOverseasJump() {
        val request = next().let { it.copy(snapshot = it.snapshot.copy(scene = Scene.WALK_FOLLOW, navigating = true)) }
        page.submit(request)
        advance(200)
        finish()
        val old = requireNotNull(page.active)
        page.background(old.view)
        val count = host.commands.size
        val foreign = next(area = Coverage.EXCLUDED, centre = GeoPoint(35.68, 139.69))
        page.submit(foreign.copy(coverage = foreign.coverage.copy(permittedPrevious = old.version)))
        assertTrue(old.view in host.releases)
        assertFalse(page.holdingPrevious)
        assertTrue(host.commands.drop(count).none { it.first == Engine.MAINLAND })
        finish()
        val global = requireNotNull(page.active)
        page.background(global.view)
        assertTrue(global.view in host.releases)
        val second = next().let { it.copy(snapshot = it.snapshot.copy(scene = Scene.WALK_FOLLOW, navigating = true)) }
        page.submit(second)
        advance(200)
        finish()
        val street = requireNotNull(page.active)
        page.background(street.view)
        page.submit(second.copy(access = grants.copy(consent = false)))
        assertTrue(street.view in host.releases)
        assertEquals(2, host.commands.count { it.first == Engine.MAINLAND })
        page.rendered(street, ok)
        assertFalse(page.accepts(street))
    }

    @Test fun aJumpAcrossExcludedWaterNeverMovesTheOldMapAndReopensAtTheEligibleEndpoint() {
        street()
        val old = requireNotNull(page.active)
        val request = next(10f, centre = GeoPoint(34.26, 108.94))
        val cross = request.copy(coverage = request.coverage.copy(keep = Coverage.MIXED))
        val before = host.commands.size
        page.submit(cross, page.interrupt())
        assertEquals(before, host.commands.size)
        assertTrue(old.view in host.releases)
        assertNull(host.input)
        page.rendered(old, ok)
        advance(200)
        finish()
        assertNotSame(old.view, host.input)
        assertEquals(Engine.MAINLAND, host.input?.engine)
        assertEquals(listOf(Engine.MAINLAND), host.commands.drop(before).map { it.first })
        assertEquals(request.snapshot.camera.position, host.commands.last().second.camera.position)
    }

    @Test fun aSearchWhileTheCardClosesKeepsTheVerifiedViewAndInvalidatesItsClicks() {
        street()
        val old = requireNotNull(page.active)
        val before = host.commands.size
        val target = next(12f, centre = GeoPoint(35.68, 139.69), layout = 2, area = Coverage.EXCLUDED)
        val camera = target.snapshot.camera
        val room = camera.layout.copy(padding = camera.layout.padding.copy(bottom = 300))
        val jump = target.copy(
            snapshot = camera.copy(layout = room).snapshot(),
            coverage = target.coverage.copy(keep = Coverage.MIXED, permittedPrevious = old.version),
        )
        page.submit(jump.copy(interaction = Interaction(cardMoving = true)), page.interrupt())
        advance(300)
        assertSame(old.view, host.input)
        assertFalse(page.accepts(old))
        assertNull(page.candidate)
        page.submit(jump, page.interrupt())
        advance(200)
        val fresh = requireNotNull(page.candidate)
        assertEquals(listOf(Engine.GLOBAL), host.commands.drop(before).map { it.first })
        assertSame(old.view, host.input)
        page.rendered(old, ok)
        assertFalse(page.selectable)
        assertEquals(fresh, page.candidate)
        finish()
        assertTrue(old.view in host.releases)
        assertEquals(Engine.GLOBAL, host.input?.engine)
    }

    @Test fun aVerifiedJumpNeverMovesOrReleasesTheOldSurfaceUntilTheDestinationIsReady() {
        street()
        val source = requireNotNull(page.active)
        val arrival = next(11f, centre = GeoPoint(31.14, 121.43))
        val before = host.commands.size
        val cross = arrival.copy(coverage = arrival.coverage.copy(keep = Coverage.MIXED, permittedPrevious = source.version))
        page.submit(cross, page.interrupt())
        advance(200)
        assertTrue(page.holdingPrevious)
        assertTrue(page.switching)
        assertSame(source.view, host.input)
        assertFalse(page.selectable)
        assertEquals(listOf(Engine.MAINLAND), host.commands.drop(before).map { it.first })
        assertNotSame(source.view, requireNotNull(page.candidate).view)
        finish()
        assertFalse(page.holdingPrevious)
        assertTrue(source.view in host.releases)
        assertEquals(Engine.MAINLAND, host.input?.engine)
    }

    @Test fun aGuidedOverviewKeepsOneViewAcrossZoomAndRechecksTheNextAreaBeforeDispatch() {
        val real = grants.copy(concurrentViewsAllowed = false)
        fun guided(zoom: Float, area: Coverage = Coverage.INSIDE, access: Access = real): ViewRequest {
            val request = next(zoom, access = access, area = area)
            return request.copy(snapshot = request.snapshot.camera.snapshot(scene = Scene.TRANSIT))
        }
        page.submit(guided(16f))
        advance(200)
        finish()
        val street = host.input
        for (zoom in listOf(12f, 11f, 10f, 9f, 11.5f, 16f)) {
            page.submit(guided(zoom), page.interrupt())
            advance(250)
            assertSame(street, host.input)
            assertEquals(zoom, host.commands.last().second.camera.position.zoom)
            assertTrue(page.selectable)
        }
        assertEquals(1, host.mounts.size)
        assertTrue(host.releases.isEmpty())
        val before = host.commands.size
        page.submit(guided(8f, Coverage.MIXED), page.interrupt())
        assertFalse(street in host.live)
        assertEquals(listOf(Engine.GLOBAL), host.commands.drop(before).map { it.first })
        finish()
        page.submit(guided(10f), page.interrupt())
        advance(200)
        finish()
        assertEquals(Engine.MAINLAND, host.input?.engine)
        val old = requireNotNull(page.active)
        page.submit(guided(10f, access = real.copy(consent = false)), page.interrupt())
        assertFalse(old.view in host.live)
        page.rendered(old, ok)
        finish()
        assertEquals(Engine.GLOBAL, host.input?.engine)
    }

    @Test fun firstGlobalTextureAfterPermissionOrBackgroundNeedsColdStartTimeAndProof() {
        val opening = SwitchCoordinator(host, firstGlobalMs = SwitchCoordinator.COLD_GLOBAL_MS) { time }
        host.applied = { opening.rendered(it, ok) }
        opening.submit(next(9f, area = Coverage.MIXED))
        val first = requireNotNull(opening.candidate)
        time += 3_000
        opening.tick()
        assertEquals(7_000L, opening.remainingMs)
        assertFalse(opening.selectable)
        opening.rendered(first, ok)
        opening.tick()
        assertTrue(opening.selectable)
        opening.submit(next())
        time += 200
        opening.tick()
        assertEquals(Engine.MAINLAND, opening.candidate?.view?.engine)
        assertEquals(3_000L, opening.remainingMs)
        time += 3_000
        opening.tick()
        assertEquals(Reason.TIMEOUT, opening.reason)
        assertSame(first.view, opening.active?.view)
        opening.background()
        opening.submit(next(9f, area = Coverage.MIXED))
        assertEquals(10_000L, opening.remainingMs)
        time += 3_500L
        opening.tick()
        assertFalse(opening.selectable)
        opening.rendered(requireNotNull(opening.candidate), ok)
        opening.tick()
        assertTrue(opening.selectable)
        opening.close()
    }

    @Test fun anUnmovedTapDoesNotReapplyCameraOrWaitForNewTilesAndRevocationCancelsIt() {
        street()
        val started = requireNotNull(page.active)
        val commands = host.commands.size
        assertTrue(page.press(started))
        assertFalse(page.selectable)
        advance(300)
        assertTrue(page.lift(started))
        assertTrue(page.selectable)
        assertEquals(commands, host.commands.size)
        assertFalse(page.lift(started))
        assertTrue(page.press(started))
        page.interrupt()
        page.submit(next(access = grants.copy(consent = false)))
        assertFalse(page.lift(started))
        assertFalse(started.view in host.live)
    }

    @Test fun openingGlobalSurvivesACardMeasurementButNeverAcceptsTheEarlierFrame() {
        page.submit(next(9f, area = Coverage.MIXED))
        val original = requireNotNull(page.candidate)
        assertFalse(page.press(original))
        assertFalse(page.lift(original))
        val intent = page.interrupt()
        page.rendered(original, ok)
        page.tick()
        assertNull(host.input)
        page.submit(next(10f, area = Coverage.MIXED, layout = 2), intent)
        assertSame(original.view, page.candidate?.view)
        assertNotEquals(original, page.candidate)
        page.rendered(original, ok)
        page.tick()
        assertFalse(page.selectable)
        finish()
        assertEquals(1, host.mounts.size)
        assertEquals(2, host.commands.size)
        page.close()
        assertEquals(1, host.releases.size)
    }

    @Test fun unplacedGlobalIsReleasedOnPermissionChangeOrBackground() {
        page.submit(next(9f, area = Coverage.MIXED))
        page.interrupt()
        page.submit(next(9f, area = Coverage.MIXED, access = grants.copy(globalAllowed = false)))
        assertTrue(host.live.isEmpty())
        page.submit(next(9f, area = Coverage.MIXED))
        page.interrupt()
        page.background()
        assertTrue(host.live.isEmpty())
        page.close()
        assertEquals(host.mounts.size, host.releases.size)
    }

    @Test fun aRecreatedStreetHostCanScheduleTheRemainderAfterAnEarlyTimer() {
        page.submit(next())
        advance(199)
        assertNull(page.candidate)
        assertEquals(1L, page.idleRemainingMs)
        advance(page.idleRemainingMs)
        assertEquals(0L, page.idleRemainingMs)
        finish()
        assertEquals(Engine.MAINLAND, host.input?.engine)
        assertEquals(1, host.mounts.size)
    }

    @Test fun aSingleCommitAfterTheLastStableIntentAndOnlyAfterACompleteMatchingFrame() {
        overview()
        val global = host.input
        for (busy in listOf(Interaction(touching = true), Interaction(animating = true), Interaction(cardMoving = true))) {
            page.submit(next(interaction = busy))
            advance(500)
            assertNull(page.candidate)
            assertFalse(page.selectable)
        }
        for (z in listOf(13f, 12f, 14f, 12.99f, 13.01f)) {
            page.submit(next(z))
            advance(199)
            assertNull(page.candidate)
        }
        advance(1)
        val candidate = requireNotNull(page.candidate)
        val old = requireNotNull(page.active)
        page.rendered(old, ok)
        assertTrue(page.accepts(old))
        assertFalse(page.accepts(candidate))
        for (partial in listOf(ok.copy(loaded = false), ok.copy(laidOut = false), ok.copy(overlays = false),
            ok.copy(cameraMatches = false), ok.copy(renderedAfterCommand = false))) {
            page.rendered(candidate, partial)
            page.tick()
            assertSame(global, host.input)
        }
        finish()
        assertFalse(page.accepts(old))
        assertTrue(page.accepts(candidate))
        for (z in listOf(11.2f, 12f, 12.9f, 12.1f)) { page.submit(next(z)); advance(500) }
        assertEquals(listOf(Engine.GLOBAL, Engine.MAINLAND), host.commits.map { it.engine })
    }

    @Test fun newTouchSameFrameDenialThemeLayoutBackgroundAndDestructionRetireLateWork() {
        overview()
        page.submit(next()); advance(200)
        val first = requireNotNull(page.candidate)
        val stale = page.interrupt()
        assertFalse(page.selectable)
        page.rendered(first, ok)
        page.fail(first)
        assertEquals(1, host.live.size)
        page.interrupt()
        page.submit(next(), stale)
        advance(200)
        assertNull(page.candidate)
        page.submit(next()); advance(200)
        val second = requireNotNull(page.candidate)
        page.rendered(second, ok)
        page.submit(next(access = grants.copy(consent = false, revision = 1)))
        advance(1)
        assertEquals(Engine.GLOBAL, host.input?.engine)
        page.submit(next()); advance(200)
        val third = requireNotNull(page.candidate)
        page.submit(next(layout = 2)); advance(200)
        page.rendered(third, ok)
        page.submit(next(theme = 1, layout = 2)); advance(200)
        val fourth = requireNotNull(page.candidate)
        page.background()
        page.rendered(fourth, ok)
        assertTrue(host.live.isEmpty())
        overview()
        page.close()
        page.close()
        page.submit(next())
        page.rendered(first, ok)
        advance(500)
        assertEquals(host.mounts.size, host.releases.size)
        assertTrue(host.live.isEmpty())
        assertEquals(Reason.CLOSED, page.reason)
    }

    @Test fun consentCanPrepareStreetWithoutWaitingForAnotherGlobalFrameOrATouch() {
        val globalOnly = grants.copy(consent = null)
        val city = next(access = globalOnly)
        page.submit(city)
        finish()
        val old = requireNotNull(page.active)
        host.applied = { error("An unchanged global camera needs no second frame") }
        page.submit(city.copy(access = grants.copy(revision = 1)), page.interrupt())
        advance(200)
        val street = requireNotNull(page.candidate)
        assertEquals(Engine.MAINLAND, street.view.engine)
        assertSame(old.view, host.input)
        assertEquals(2, host.live.size)
        page.rendered(street, ok.copy(overlays = false))
        advance(200)
        assertSame(old.view, host.input)
        finish()
        page.rendered(old, ok)
        assertSame(street.view, host.input)
        assertEquals(1, host.live.size)
    }

    @Test fun timeoutOffersOneRecheckAtRestButNoLoopAfterASecondFailure() {
        overview()
        val global = host.input
        page.submit(next())
        advance(200)
        advance(3000)
        assertSame(global, host.input)
        assertEquals(30_000L, page.retryDelayMs)
        advance(29_999)
        assertFalse(page.takeStreetRetry())
        time++
        assertTrue(page.takeStreetRetry())
        assertFalse(page.takeStreetRetry())
        page.submit(next(), page.interrupt())
        advance(200)
        advance(3000)
        assertSame(global, host.input)
        assertNull(page.retryDelayMs)
        page.submit(next(access = grants.copy(consent = false)))
        assertNull(page.retryDelayMs)
        page.close()
        assertFalse(page.takeStreetRetry())
    }

    @Test fun invalidTilesGetOneFreshCheckButAnAuthOrAlignmentFailureDoesNotRetryItself() {
        overview()
        val original = page.active?.view
        for (cause in listOf(Reason.FAILED, Reason.ALIGNMENT, Reason.TILES)) {
            page.submit(next())
            page.retry()
            advance(200)
            page.fail(requireNotNull(page.candidate), cause)
            assertSame(original, page.active?.view)
            if (cause != Reason.TILES) assertNull(page.retryDelayMs)
        }
        assertEquals(30_000L, page.retryDelayMs)
        time += 30_000
        assertTrue(page.takeStreetRetry())
        page.submit(next(), page.interrupt())
        advance(200)
        page.fail(requireNotNull(page.candidate), Reason.TILES)
        assertNull(page.retryDelayMs)
        assertTrue(page.selectable)
        assertSame(original, page.active?.view)
    }

    @Test fun anInterruptedPinchCanKeepOnlyTheLastCheckedStreetCameraWhileGlobalLoads() {
        street()
        val visible = requireNotNull(host.input)
        host.applied = {}
        page.submit(next(interaction = Interaction(touching = true)))
        val checked = requireNotNull(page.active)
        val before = host.commands.size
        val outside = next(area = Coverage.MIXED)
        page.submit(outside.copy(coverage = outside.coverage.copy(permittedPrevious = checked.version)))
        advance(200)
        assertTrue(page.holdingPrevious)
        assertSame(visible, host.input)
        assertEquals(listOf(Engine.GLOBAL), host.commands.drop(before).map { it.first })
        assertFalse(page.selectable)
        finish()
        assertEquals(Engine.GLOBAL, host.input?.engine)
        assertTrue(visible in host.releases)
    }

    @Test fun timeoutCooldownRetryFailedAlignmentAndNativeLoadFailureNeverLoop() {
        overview()
        page.submit(next()); advance(200)
        val old = host.input
        val late = requireNotNull(page.candidate)
        advance(2999)
        assertNotNull(page.candidate)
        advance(1)
        assertSame(old, host.input)
        assertEquals(Reason.TIMEOUT, page.reason)
        page.rendered(late, ok)
        page.submit(next())
        advance(29999)
        assertNull(page.candidate)
        advance(1)
        repeat(3) {
            val frame = requireNotNull(page.candidate)
            assertEquals(it, frame.correction)
            page.rendered(frame, ok.copy(alignment = ok.alignment!!.copy(maxControlDp = 20f)))
            page.rendered(frame, ok)
        }
        assertNull(page.candidate)
        assertSame(old, host.input)
        assertEquals(Reason.ALIGNMENT, page.reason)
        host.failMount = true
        page.retry()
        assertEquals(Reason.FAILED, page.reason)
        assertEquals(1, host.live.size)
        host.failMount = false
        page.submit(next(access = grants.copy(revision = 2)))
        advance(200)
        finish()
    }

    @Test fun aWiderUnapprovedCameraIsHeldBackOnlyWhileTheShownFrameIsStillPermitted() {
        overview()
        street()
        val street = requireNotNull(page.active)
        val prior = host.commands.size
        fun wider() = next(10.5f, area = Coverage.MIXED).let {
            it.copy(coverage = it.coverage.copy(permittedPrevious = street.version))
        }
        page.interrupt()
        page.submit(wider())
        assertTrue(page.holdingPrevious)
        assertFalse(page.selectable)
        assertFalse(page.waitingForFrame)
        advance(200)
        assertSame(street.view, host.input)
        assertEquals(listOf(Engine.GLOBAL), host.commands.drop(prior).map { it.first })
        val retired = requireNotNull(page.candidate)
        page.interrupt()
        page.rendered(retired, ok)
        page.submit(wider())
        advance(200)
        assertSame(street.view, host.input)
        val candidate = requireNotNull(page.candidate)
        page.rendered(candidate, ok)
        page.submit(wider().copy(access = grants.copy(consent = false, revision = 4)))
        assertFalse(page.holdingPrevious)
        assertTrue(street.view in host.releases)
        assertNull(host.input)
        assertTrue(candidate.view in host.releases)
        finish()
        assertEquals(Engine.GLOBAL, host.input?.engine)
    }

    @Test fun predictedForeignTargetNeverReachesTheRestrictedSourceAndReentryRequiresFreshApproval() {
        overview()
        street()
        val before = host.commands.size
        val abroad = next(18f, area = Coverage.EXCLUDED, interaction = Interaction(forceGlobal = true),
            centre = GeoPoint(35.66, 139.67))
        page.submit(abroad.copy(coverage = abroad.coverage.copy(version = ViewVersion(-1, -1))))
        assertEquals(before, host.commands.size)
        page.submit(abroad)
        assertNull(host.input)
        assertEquals(listOf(Engine.GLOBAL), host.commands.drop(before).map { it.first })
        finish()
        page.submit(next(area = Coverage.MIXED)); advance(1000)
        assertNull(page.candidate)
        street()
        page.submit(next(access = grants.copy(requestsBounded = false, globalAllowed = false)))
        assertTrue(host.live.isEmpty())
        assertNull(page.active)
    }

    @Test fun fallbackKeepsFailureVisibleAndUserRetryCanReturnToNative() {
        val sequential = grants.copy(concurrentViewsAllowed = false)
        page.submit(next(access = sequential))
        advance(200)
        val failed = requireNotNull(page.candidate)
        advance(3000)
        assertEquals(Engine.GLOBAL, page.candidate?.view?.engine)
        finish()
        assertEquals(Reason.TIMEOUT, page.reason)
        page.rendered(failed, ok)
        page.submit(next(access = sequential))
        advance(200)
        assertEquals(Reason.TIMEOUT, page.reason)
        assertEquals(Engine.GLOBAL, page.active?.view?.engine)
        assertNull(page.candidate)
        page.retry()
        finish()
        assertEquals(Engine.MAINLAND, page.active?.view?.engine)
        assertEquals(Reason.STREET, page.reason)
    }

    @Test fun sequentialMountAndLossOfEligibilityDuringLoadNeverKeepTwoViewsOrRetryAnIneligibleSource() {
        overview()
        val sequential = grants.copy(concurrentViewsAllowed = false)
        page.submit(next(access = sequential)); advance(200)
        assertNull(host.input)
        assertEquals(1, host.live.size)
        page.fail(requireNotNull(page.candidate))
        assertEquals(Engine.GLOBAL, page.candidate?.view?.engine)
        finish()
        page.submit(next(access = sequential.copy(revision = 2))); advance(200); finish()
        page.submit(next(access = sequential.copy(enabled = false)))
        assertTrue(host.live.none { it.engine == Engine.MAINLAND })
        finish()
        page.submit(next(access = grants.copy(online = false)))
        assertTrue(host.live.isEmpty())
    }

    @Test fun independentPagesRejectEachOthersFramesAndFiftyRoundTripsRetainOnlyOneOwner() {
        val other = SwitchCoordinator(FakeHost()) { time }
        other.submit(next(10f, area = Coverage.MIXED))
        overview()
        repeat(50) {
            street()
            val shifted = GeoPoint(31.21, 121.47 + it * .001)
            page.submit(next(14f, centre = shifted))
            val permitted = requireNotNull(page.active).version
            val wide = next(10f, centre = shifted, area = Coverage.MIXED)
            page.submit(wide.copy(coverage = wide.coverage.copy(permittedPrevious = permitted)))
            assertTrue(page.holdingPrevious)
            advance(200)
            val attempt = requireNotNull(page.candidate)
            assertEquals(shifted, host.commands.last().second.camera.position.center)
            page.rendered(attempt.copy(view = other.candidate!!.view), ok)
            advance(1)
            assertEquals(Engine.MAINLAND, host.input?.engine)
            finish()
            assertEquals(1, host.live.size)
        }
        page.close()
        other.close()
        assertEquals(101, host.mounts.size)
        assertEquals(host.mounts.size, host.releases.size)
    }

    private fun startDiscoveryHandoff(): Frame {
        val request = next()
        page.submit(request.copy(snapshot = request.snapshot.copy(scene = Scene.DISCOVERY)))
        advance(200)
        return requireNotNull(page.candidate)
    }

    @Test fun coldGuidanceMapCanWaitForARealRenderAndKeepsTheLatestHeading() {
        val shot = next()
        val camera = shot.snapshot.camera
        val turned = camera.copy(position = camera.position.copy(bearing = 90f))
        page.submit(shot.copy(snapshot = turned.snapshot(scene = Scene.WALK_FOLLOW, navigating = true)))
        advance(200)
        val cold = requireNotNull(page.candidate)
        advance(1_000)
        page.streetLaidOut(cold)
        advance(2_000)
        assertNull(host.input)
        page.awaitingRender(cold)
        advance(3_000)
        assertEquals(4_000L, page.remainingMs)
        assertFalse(page.selectable)
        finish()
        assertEquals(90f, host.commands.last().second.camera.position.bearing)
        assertEquals(Engine.MAINLAND, host.input?.engine)
    }

    @Test fun previewAndSampleTimeoutsStayAtThreeSecondsWithoutProgress() {
        overview()
        val request = next()
        page.submit(request.copy(snapshot = request.snapshot.copy(scene = Scene.WALK_PREVIEW)))
        advance(200)
        val route = requireNotNull(page.candidate)
        advance(3_000)
        page.awaitingRender(route)
        assertEquals(Reason.TIMEOUT, page.reason)
        assertEquals(Engine.GLOBAL, host.input?.engine)
        page.retry()
        page.submit(next())
        advance(200)
        val sample = requireNotNull(page.candidate)
        page.streetLaidOut(route)
        page.awaitingRender(route)
        assertEquals(3_000L, page.remainingMs)
        advance(3_000)
        assertTrue(sample.view in host.releases)
        assertEquals(Reason.TIMEOUT, page.reason)
        assertEquals(Engine.GLOBAL, host.input?.engine)
    }

    @Test fun coldPreviewKeepsTheOldMapUntilTheStreetTilesHaveActuallyRendered() {
        overview()
        val old = requireNotNull(host.input)
        val request = next()
        page.submit(request.copy(snapshot = request.snapshot.copy(scene = Scene.WALK_PREVIEW)))
        advance(200)
        val route = requireNotNull(page.candidate)
        advance(1_860)
        page.awaitingRender(route)
        advance(1_141)
        page.rendered(route, ok.copy(renderedAfterCommand = false))
        page.tick()
        assertSame(old, host.input)
        assertTrue(page.selectable)
        assertSame(route, page.candidate)
        advance(800)
        finish()
        assertSame(route.view, host.input)
        assertEquals(3_801L, page.lastElapsedMs)
    }

    @Test fun aLoadedSampleCannotExtendTheDeadlineForeverOrCommitAfterIt() {
        overview()
        val old = requireNotNull(host.input)
        page.submit(next())
        advance(200)
        val sample = requireNotNull(page.candidate)
        page.streetLaidOut(sample)
        advance(4_000)
        page.awaitingRender(sample)
        advance(5_999)
        page.awaitingRender(sample)
        assertEquals(1L, page.remainingMs)
        advance(1)
        page.rendered(sample, ok)
        page.tick()
        assertEquals(Reason.TIMEOUT, page.reason)
        assertSame(old, host.input)
        assertEquals(setOf(old), host.live)
    }

    @Test fun slowStreetTextureCanFinishAfterARealLayoutAndLateFirstTile() {
        overview()
        val old = requireNotNull(page.active).view
        val incoming = startDiscoveryHandoff()
        advance(125)
        page.streetLaidOut(incoming)
        advance(3_233)
        assertSame(old, host.input)
        assertEquals(2_642L, page.remainingMs)
        page.awaitingRender(incoming)
        advance(5_541)
        page.streetLaidOut(incoming)
        assertEquals(1_101L, page.remainingMs)
        assertTrue(page.selectable)
        assertSame(old, host.input)
        finish()
        assertSame(incoming.view, host.input)
        assertEquals(8_899L, page.lastElapsedMs)
    }

    @Test fun layoutAloneExpiresAndANewTouchOrLateDrawCannotReviveIt() {
        overview()
        val old = requireNotNull(page.active).view
        val incoming = startDiscoveryHandoff()
        page.streetLaidOut(incoming)
        advance(4_000)
        page.interrupt()
        page.rendered(incoming, ok)
        assertEquals(setOf(old), host.live)
        val fresh = startDiscoveryHandoff()
        page.streetLaidOut(incoming)
        assertEquals(3_000L, page.remainingMs)
        page.streetLaidOut(fresh)
        advance(5_999)
        page.streetLaidOut(fresh)
        time++
        page.awaitingRender(fresh)
        page.tick()
        assertEquals(Reason.TIMEOUT, page.reason)
        assertTrue(page.selectable)
        assertSame(old, host.input)
        assertEquals(setOf(old), host.live)
    }

    @Test fun dataForTheStreetCommandBuysTimeForTheActualFinishButNeverReplacesIt() {
        overview()
        val old = requireNotNull(page.active).view
        val incoming = startDiscoveryHandoff()
        advance(1_500)
        page.awaitingRender(incoming)
        assertEquals(8_500L, page.remainingMs)
        advance(2_000)
        page.awaitingRender(incoming)
        page.rendered(incoming, ok.copy(renderedAfterCommand = false))
        assertEquals(6_500L, page.remainingMs)
        assertSame(old, host.input)
        assertTrue(page.selectable)
        finish()
        assertEquals(3_500L, page.lastElapsedMs)
        assertSame(incoming.view, host.input)
    }

    @Test fun redrawingAnExistingStreetMapForSearchDoesNotDiscardItOrEnableStaleTaps() {
        overview()
        startDiscoveryHandoff()
        finish()
        val displayed = requireNotNull(page.active)
        host.applied = {}
        val resized = next(layout = 2)
        page.submit(resized.copy(snapshot = resized.snapshot.copy(scene = Scene.DISCOVERY)))
        val update = requireNotNull(page.active)
        page.awaitingRender(displayed)
        assertEquals(3_000L, page.remainingMs)
        page.awaitingRender(update)
        advance(8_000)
        assertFalse(page.selectable)
        assertSame(displayed.view, host.input)
        page.rendered(update, ok)
        assertTrue(page.accepts(update))
        val moved = next(layout = 3)
        page.submit(moved.copy(snapshot = moved.snapshot.copy(scene = Scene.DISCOVERY)))
        assertEquals(3_000L, page.remainingMs)
        time += 3_000
        page.awaitingRender(requireNotNull(page.active))
        page.tick()
        assertFalse(displayed.view in host.live)
        assertEquals(Engine.GLOBAL, page.candidate?.view?.engine)
    }

    @Test fun aColdGlobalTextureKeepsTheOldStreetFixedUntilTheFullFrame() {
        street()
        val previous = requireNotNull(page.active)
        val overseas = next(area = Coverage.MIXED)
        val issued = host.commands.size
        page.submit(overseas.copy(
            snapshot = overseas.snapshot.copy(scene = Scene.DISCOVERY),
            coverage = overseas.coverage.copy(permittedPrevious = previous.version),
        ))
        advance(200)
        val global = requireNotNull(page.candidate)
        assertEquals(Engine.GLOBAL, global.view.engine)
        advance(8_300)
        assertEquals(1_700L, page.remainingMs)
        assertSame(previous.view, host.input)
        assertTrue(page.holdingPrevious)
        assertFalse(page.selectable)
        assertEquals(listOf(Engine.GLOBAL), host.commands.drop(issued).map { it.first })
        finish()
        assertSame(global.view, host.input)
    }

    @Test fun staleLayoutAndLateDataCannotExtendTheDeadline() {
        overview()
        val stale = startDiscoveryHandoff()
        val fresh = startDiscoveryHandoff()
        page.awaitingRender(stale)
        assertEquals(3_000L, page.remainingMs)
        time += 3_000
        page.awaitingRender(fresh)
        page.tick()
        assertNull(page.candidate)
        assertTrue(page.selectable)
        assertEquals(Reason.TIMEOUT, page.reason)
        page.retry()
        val request = next(access = grants.copy(concurrentViewsAllowed = false))
        page.submit(request.copy(snapshot = request.snapshot.copy(scene = Scene.DISCOVERY)))
        advance(200)
        val sequential = requireNotNull(page.candidate)
        assertNull(page.active)
        page.streetLaidOut(sequential)
        page.awaitingRender(sequential)
        assertEquals(3_000L, page.remainingMs)
    }

    @Test fun coldShanghaiCanStartDirectlyOnStreetEvenAfterAnInterruptedGlobalMount() {
        page.submit(next(area = Coverage.UNKNOWN))
        val stale = requireNotNull(page.candidate)
        page.interrupt()
        val incoming = startDiscoveryHandoff()
        page.rendered(stale, ok)
        advance(1_100)
        page.streetLaidOut(incoming)
        advance(2_900)
        assertNull(page.active)
        assertFalse(page.selectable)
        assertEquals(2_000L, page.remainingMs)
        page.awaitingRender(incoming)
        advance(4_900)
        assertNull(host.input)
        finish()
        assertEquals(8_900L, page.lastElapsedMs)
        assertEquals(Engine.MAINLAND, host.input?.engine)
        assertNull(page.retryDelayMs)
        page.background()
        val restored = startDiscoveryHandoff()
        page.streetLaidOut(restored)
        advance(4_000)
        finish()
        assertEquals(Engine.MAINLAND, host.input?.engine)
    }

    @Test fun coldStartWithNoProgressFallsBackAndRevocationNeverWaitsForTheTimeout() {
        val cold = startDiscoveryHandoff()
        advance(3_000)
        page.rendered(cold, ok)
        assertTrue(cold.view in host.releases)
        assertEquals(Engine.GLOBAL, page.candidate?.view?.engine)
        page.background()
        page.retry()
        val opening = startDiscoveryHandoff()
        page.streetLaidOut(opening)
        advance(3_200)
        page.awaitingRender(opening)
        page.submit(next(access = grants.copy(consent = false)))
        page.rendered(opening, ok)
        assertTrue(opening.view in host.releases)
        assertEquals(Engine.GLOBAL, page.candidate?.view?.engine)
        assertNull(host.input)
    }

    @Test fun renderGraceIsBoundedEvenWithRepeatedDrawsAndRevocationIsImmediate() {
        overview()
        val incoming = startDiscoveryHandoff()
        repeat(10) {
            page.awaitingRender(incoming)
            advance(1_000)
        }
        assertEquals(Reason.TIMEOUT, page.reason)
        assertNull(page.candidate)
        assertTrue(page.selectable)
        page.interrupt()
        page.retry()
        val replacement = startDiscoveryHandoff()
        page.awaitingRender(replacement)
        advance(8_500)
        page.submit(next(access = grants.copy(consent = false)))
        page.rendered(replacement, ok)
        advance(50)
        assertEquals(Engine.GLOBAL, host.input?.engine)
        assertEquals(1, host.live.size)
    }

    @Test fun visibleGlobalPoseCanPrepareStreetWhileLocationLayersKeepRendering() {
        overview()
        val stale = requireNotNull(page.active)
        host.applied = {}
        val request = next()
        page.submit(request)
        val global = requireNotNull(page.active)
        assertFalse(page.observeGlobal(stale, ok.alignment))
        assertFalse(page.observeGlobal(global, null))
        assertFalse(page.observeGlobal(global, ok.alignment!!.copy(anchorDp = 9f)))
        assertTrue(page.observeGlobal(global, ok.alignment.copy(dx = -2f, dy = 3f)))
        advance(199)
        assertNull(page.candidate)
        advance(1)
        val street = requireNotNull(page.candidate)
        assertEquals(Engine.MAINLAND, street.view.engine)
        assertEquals(request.snapshot.pixel.x + 2f, host.commands.last().second.pixel.x)
        assertFalse(page.selectable)
        assertFalse(page.observeGlobal(street, ok.alignment))
        page.rendered(street, ok.copy(renderedAfterCommand = false))
        advance(500)
        assertSame(global.view, host.input)
        assertFalse(page.selectable)
        finish()
        assertSame(street.view, host.input)
        assertFalse(page.observeGlobal(global, ok.alignment))
        assertEquals(1, host.live.size)
    }

    @Test fun globalPoseCannotPromoteUnreadyViewsOrSurviveAChangeInIntent() {
        page.submit(next(area = Coverage.EXCLUDED))
        assertFalse(page.observeGlobal(requireNotNull(page.candidate), ok.alignment))
        finish()
        host.applied = {}
        page.submit(next())
        assertTrue(page.observeGlobal(requireNotNull(page.active), ok.alignment))
        page.submit(next(access = grants.copy(consent = false)), page.interrupt())
        val current = requireNotNull(page.active)
        assertFalse(page.observeGlobal(current, ok.alignment))
        advance(500)
        assertFalse(page.selectable)
        assertNull(page.candidate)
        page.submit(next(access = grants.copy(concurrentViewsAllowed = false)))
        assertFalse(page.observeGlobal(requireNotNull(page.active), ok.alignment))
        advance(500)
        assertNull(page.candidate)
        assertEquals(1, host.mounts.size)
    }

    @Test fun waitForTheLatestActiveFrameAndUseItsMeasuredPixelInsteadOfTheModelPixel() {
        overview()
        host.applied = {}
        val next = next()
        page.submit(next)
        advance(201)
        assertNull(page.candidate)
        val result = ok.alignment!!.copy(dx = -3f, dy = 6f, anchorDp = 2.24f, zoomCorrection = .01f)
        page.rendered(page.active!!, ok.copy(alignment = result))
        page.tick()
        val target = host.commands.last().second
        assertEquals(next.snapshot.pixel.x + 3f, target.pixel.x)
        assertEquals(next.snapshot.pixel.y - 6f, target.pixel.y)
        assertTrue(target.metresPerPixel > next.snapshot.metresPerPixel)
        assertEquals(next.snapshot.camera.position, target.camera.position)
    }

    @Test fun aBrokenOldFrameAndTwoUnavailableEnginesCanEndInTheListWithoutRecursiveRetries() {
        overview()
        host.applied = {}
        host.failMount = true
        page.submit(next())
        advance(3000)
        assertNull(page.active)
        assertNull(page.candidate)
        assertTrue(host.live.isEmpty())
        repeat(100) { page.tick() }
        assertEquals(2, host.mounts.size)
        host.failMount = false
        page.retry()
        finish()
    }
}
