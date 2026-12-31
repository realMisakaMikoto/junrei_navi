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

    @Test fun eachEligibleSceneUsesCoverageRegardlessOfZoomOrPreviousEngine() {
        for (scene in Scene.entries - Scene.PICK_EMPTY) {
            for (current in listOf(null, global, street)) {
                for (zoom in listOf(5.0, 9.5, 10.99, 11.0, 11.01, 12.0, 12.99, 13.0, 18.0)) {
                    val inland = decide(current, zoom = zoom, scene = scene)
                    assertEquals(Decision(street, false, Reason.STREET), inland)
                    for (area in listOf(Coverage.EXCLUDED, Coverage.MIXED, Coverage.UNKNOWN)) {
                        val outside = decide(current, zoom = zoom, coverage = area, scene = scene)
                        assertEquals(Decision(global, current == street, Reason.AREA), outside)
                    }
                }
            }
            val command = decide(zoom = 10.0, scene = scene, interaction = Interaction(forceGlobal = true))
            assertEquals(Decision(global, true, Reason.COMMAND), command)
        }
    }

    @Test fun neitherOverviewNorGuidanceCanOverrideRightsOrARestrictedArea() {
        for (scene in listOf(Scene.DISCOVERY, Scene.WALK_PREVIEW, Scene.WALK_FOLLOW, Scene.CYCLE, Scene.DRIVE, Scene.TRANSIT)) {
            fun at(access: Access = grants, area: Coverage = Coverage.INSIDE) =
                decide(street, access, 9.5, area, scene)
            for (blocked in listOf(grants.copy(enabled = false), grants.copy(consent = null), grants.copy(consent = false),
                grants.copy(channelAllowed = false), grants.copy(keyBound = false), grants.copy(sdkAvailable = false),
                grants.copy(requestsBounded = false), grants.copy(hasMaps = true), grants.copy(scenes = setOf(Scene.SAMPLE)))) {
                assertTrue(at(blocked).stopCurrent)
                assertEquals(global, at(blocked).target)
            }
            assertEquals(Decision(null, true, Reason.OFFLINE), at(grants.copy(online = false)))
            assertEquals(Decision(null, true, Reason.SPECIAL), at(area = Coverage.SPECIAL))
        }
    }
}
