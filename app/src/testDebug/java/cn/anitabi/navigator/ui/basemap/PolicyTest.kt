package cn.anitabi.navigator.ui.basemap

import org.junit.Assert.*
import org.junit.Test

internal val grants = Access(
    enabled = true, scenes = Scene.entries.toSet(), globalAllowed = true, online = true,
    consent = true, channelAllowed = true, keyBound = true, sdkAvailable = true, requestsBounded = true,
    concurrentViewsAllowed = true,
)

class PolicyTest {
    private val global = Engine.GLOBAL
    private val street = Engine.MAINLAND

    @Test fun audienceRightsDoNotFollowTheViewportOrSwitchToAnotherOnlineSourceImplicitly() {
        val onlyStreet = GlobalRights(openFreeMapForAudience = true)
        assertFalse(onlyStreet.permits(hasToken = true, hasMaps = false, online = true))
        assertTrue(onlyStreet.permits(hasToken = false, hasMaps = false, online = true))
        val offline = GlobalRights(downloadedMaps = true)
        assertTrue(offline.permits(hasToken = true, hasMaps = true, online = false))
        assertFalse(offline.permits(hasToken = false, hasMaps = true, online = true))
        assertFalse(GlobalRights().permits(hasToken = true, hasMaps = true, online = false))
        val authorized = GlobalRights(mapboxForAudience = true)
        assertTrue(authorized.permits(hasToken = true, hasMaps = false, online = true))
        assertFalse(authorized.permits(hasToken = false, hasMaps = false, online = true))
        for (region in Coverage.entries) {
            assertNull(decide(global, grants.copy(globalAllowed = false, channelAllowed = false),
                zoom = 17.0, coverage = region).target)
        }
    }
    private fun decide(
        engine: Engine? = street, access: Access = grants, zoom: Double = 15.0,
        coverage: Coverage = Coverage.INSIDE, scene: Scene = Scene.SAMPLE,
        interaction: Interaction = Interaction(),
    ) = BasemapPolicy.decide(scene, access, coverage, engine, zoom, interaction)

    @Test fun onlyStrictInteriorAndAllIndependentGrantsAllowTheStreetMap() {
        val blocked = listOf(
            grants.copy(enabled = false) to Reason.DISABLED, grants.copy(consent = null) to Reason.CONSENT,
            grants.copy(consent = false) to Reason.CONSENT, grants.copy(channelAllowed = false) to Reason.CHANNEL,
            grants.copy(keyBound = false) to Reason.KEY, grants.copy(sdkAvailable = false) to Reason.SDK,
            grants.copy(requestsBounded = false) to Reason.COST, grants.copy(hasMaps = true) to Reason.OFFLINE_MAP,
            grants.copy(online = false, hasMaps = true) to Reason.OFFLINE_MAP,
            grants.copy(scenes = emptySet()) to Reason.UNSUPPORTED,
        )
        for ((access, reason) in blocked) {
            for (zoom in listOf(10.0, 12.0, 18.0)) {
                assertEquals(Decision(global, true, reason), decide(access = access, zoom = zoom))
                assertEquals(Decision(global, false, reason), decide(global, access, zoom))
            }
        }
        assertEquals(Decision(null, true, Reason.OFFLINE), decide(access = grants.copy(online = false)))
        assertNull(decide(access = grants.copy(globalAllowed = false, consent = false)).target)
        assertEquals(Decision(global, true, Reason.UNSUPPORTED), decide(scene = Scene.PICK_EMPTY))
        for (area in listOf(Coverage.EXCLUDED, Coverage.MIXED, Coverage.UNKNOWN)) {
            assertEquals(Decision(global, true, Reason.AREA), decide(coverage = area))
        }
        assertEquals(Decision(null, true, Reason.SPECIAL), decide(coverage = Coverage.SPECIAL))
        assertEquals(global, decide(access = grants.copy(specialGlobalAllowed = true), coverage = Coverage.SPECIAL).target)
        assertTrue(decide(zoom = Double.NaN).stopCurrent)
    }

    @Test fun baiduRoutePrefersEligibleStreetInHoldBandButCannotOverrideSafeguards() {
        val route = Interaction(baiduRoute = true)
        fun at(access: Access = grants, area: Coverage = Coverage.INSIDE, zoom: Double = 12.0) =
            decide(global, access, zoom, area, Scene.WALK_PREVIEW, route).target
        assertEquals(street, at())
        assertEquals(global, at(zoom = 11.0))
        assertEquals(global, at(grants.copy(enabled = false)))
        assertEquals(global, at(grants.copy(consent = null)))
        assertEquals(global, at(grants.copy(requestsBounded = false)))
        assertEquals(global, at(grants.copy(hasMaps = true)))
        assertEquals(global, at(area = Coverage.MIXED))
        assertEquals(global, at(area = Coverage.UNKNOWN))
        assertNull(at(area = Coverage.SPECIAL))
        assertEquals(global, decide(global, zoom = 12.0, scene = Scene.DISCOVERY, interaction = route).target)
        assertEquals(global, decide(global, zoom = 16.0, scene = Scene.WALK_FOLLOW,
            interaction = route.copy(forceGlobal = true, sameFollowLeg = true)).target)
    }

    @Test fun thresholdsHaveAHistoryBandAndFollowNeverOutranksPermissionOrArea() {
        for (value in listOf(11.001, 12.0, 12.999)) {
            assertEquals(street, decide(zoom = value).target)
            assertEquals(global, decide(global, zoom = value).target)
            assertEquals(global, decide(null, zoom = value).target)
        }
        assertEquals(Decision(street, false, Reason.STREET), decide(global, zoom = 13.0))
        assertEquals(Decision(global, false, Reason.WIDE), decide(zoom = 11.0))
        val locked = Interaction(sameFollowLeg = true)
        for (scene in listOf(Scene.WALK_FOLLOW, Scene.CYCLE, Scene.DRIVE, Scene.TRANSIT)) {
            assertEquals(street, decide(zoom = 9.0, scene = scene, interaction = locked).target)
            assertTrue(decide(scene = scene, coverage = Coverage.MIXED, interaction = locked).stopCurrent)
        }
        assertEquals(global, decide(scene = Scene.WALK_PREVIEW, interaction = locked, zoom = 9.0).target)
        assertEquals(global, decide(global, scene = Scene.WALK_FOLLOW, interaction = locked).target)
        assertEquals(street, decide(global, scene = Scene.WALK_FOLLOW).target)
        assertTrue(decide(coverage = Coverage.UNKNOWN, scene = Scene.WALK_FOLLOW, interaction = locked).stopCurrent)
        assertTrue(decide(access = grants.copy(requestsBounded = false), scene = Scene.WALK_FOLLOW, interaction = locked).stopCurrent)
        assertTrue(decide(interaction = locked.copy(forceGlobal = true)).stopCurrent)
        assertTrue(decide(global, access = grants.copy(globalAllowed = false)).stopCurrent)
    }
}
