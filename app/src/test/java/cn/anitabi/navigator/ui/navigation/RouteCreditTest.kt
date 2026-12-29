package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Everybody a route comes from is named under it, once, with the links their licences ask for. */
class RouteCreditTest {
    private val fixtures = NavigationFixtures
    private val transitous = listOf(NavigationCopy.SOURCE_TRANSITOUS, SettingsCopy.SOURCE_OSM)

    @Test
    fun `every service is named once`() {
        assertEquals(listOf(NavigationCopy.SOURCE_GOOGLE), credits(fixtures.plan(provider = MapProvider.GOOGLE)))
        val byAmap = fixtures.plan(provider = MapProvider.AMAP)
        val amapLegs = byAmap.legs.map { it.copy(provider = MapProvider.AMAP) }
        assertEquals(listOf(NavigationCopy.SOURCE_AMAP), credits(byAmap.copy(legs = amapLegs)))
        assertEquals("open timetables on an open map", transitous, credits(transitousTrip(ride())))
        assertEquals(
            "the lines a saved plan carries are not repeated",
            listOf(NavigationCopy.SOURCE_GOOGLE),
            credits(fixtures.plan().copy(attribution = listOf("Google Routes API", "Google"))),
        )
    }

    @Test
    fun `a route from Baidu says so, and mixed AMap and Baidu legs name both once`() {
        val byAmap = fixtures.plan(provider = MapProvider.AMAP)
        val amapLegs = byAmap.legs.map { it.copy(provider = MapProvider.AMAP) }
        val baiduLegs = amapLegs.map { it.copy(provider = MapProvider.BAIDU) }

        assertEquals("路线来自百度地图", NavigationCopy.SOURCE_BAIDU)
        assertEquals(listOf(NavigationCopy.SOURCE_BAIDU), credits(byAmap.copy(legs = baiduLegs)))
        assertEquals(
            listOf(NavigationCopy.SOURCE_AMAP, NavigationCopy.SOURCE_BAIDU),
            credits(byAmap.copy(legs = listOf(amapLegs.first(), baiduLegs.last()))),
        )
    }

    @Test
    fun `Google is named as it asks to be`() {
        val credit = NavigationCopy.SOURCE_GOOGLE
        assertTrue("its name is written out and not translated: $credit", credit.endsWith(" Google Maps"))
        // Twice the ordinary size makes 28 dp of every Chinese character and about half of that of
        // a Latin one, and a card on a phone 360 dp wide has 320 dp.
        val width = credit.sumOf { if (it.code > LAST_LATIN) 28 else 15 }
        assertTrue("one line has to hold it in the largest text: $width dp", width <= 320)
    }

    @Test
    fun `the closed card on the road names its source too`() {
        val plan = fixtures.plan()
        val driving = fixtures.running(plan, NavigationState.NAVIGATING)
        assertTrue(showsHeaderOnly(plan, driving, CardPlace.BELOW_MAP))
        assertFalse("a panel is never closed", showsHeaderOnly(plan, driving, CardPlace.BESIDE_MAP))
        assertFalse("a trip that waits opens its card", showsHeaderOnly(plan, driving.copy(isRunning = false), CardPlace.BELOW_MAP))
        val over = fixtures.running(plan, NavigationState.COMPLETED)
        assertFalse("so does one that is over", showsHeaderOnly(plan, over, CardPlace.BELOW_MAP))
        val riding = transitousTrip(ride())
        assertFalse(
            "a timetable is open anyway",
            showsHeaderOnly(riding, fixtures.running(riding, NavigationState.NAVIGATING), CardPlace.BELOW_MAP),
        )
    }

    @Test
    fun `Transitous and OpenStreetMap are links, as their licences ask`() {
        val links = routeCredits(transitousTrip(ride())).associate { it.text to it.url }
        assertEquals("https://transitous.org/sources/", links[NavigationCopy.SOURCE_TRANSITOUS])
        assertEquals("https://www.openstreetmap.org/copyright", links[SettingsCopy.SOURCE_OSM])
        assertNull(routeCredits(fixtures.plan()).single().url)
    }

    @Test
    fun `whoever planned the walks between the rides is named as well`() {
        val byGoogle = fixtures.walk(to = fixtures.b).copy(provider = MapProvider.GOOGLE)
        assertEquals(transitous + NavigationCopy.SOURCE_GOOGLE, credits(transitousTrip(ride(), byGoogle)))
        val noWalkAtAll = byGoogle.copy(to = byGoogle.from)
        assertEquals("two places at one spot need no route", transitous, credits(transitousTrip(ride(), noWalkAtAll)))
    }

    @Test
    fun `Transitous is not named for rides that Google planned`() {
        val byGoogle = ride().copy(provider = MapProvider.GOOGLE)
        val walk = fixtures.walk(to = fixtures.b).copy(provider = MapProvider.GOOGLE)
        assertEquals(listOf(NavigationCopy.SOURCE_GOOGLE), credits(transitousTrip(byGoogle, walk)))
        assertEquals(
            "each planned a ride, and the order of the rides does not matter",
            transitous + NavigationCopy.SOURCE_GOOGLE,
            credits(transitousTrip(byGoogle, ride())),
        )
    }

    @Test
    fun `a transit trip that is only walked names who planned the walk`() {
        val walk = fixtures.walk(to = fixtures.a).copy(provider = MapProvider.GOOGLE)
        assertEquals(listOf(NavigationCopy.SOURCE_GOOGLE), credits(transitousTrip(walk)))
    }

    @Test
    fun `walking instead of riding still credits both providers but never a stationary visit`() {
        val baidu = fixtures.walk(to = fixtures.a).copy(provider = MapProvider.BAIDU)
        val amap = fixtures.walk(to = fixtures.b).copy(provider = MapProvider.AMAP)
        val plan = fixtures.transitPlan(baidu, amap).copy(mapProvider = MapProvider.AMAP)
        assertEquals(listOf(NavigationCopy.SOURCE_AMAP, NavigationCopy.SOURCE_BAIDU), credits(plan))
        val local = baidu.copy(distanceMeters = 0.0, durationSeconds = 0.0, geometry = emptyList())
        assertEquals(listOf(NavigationCopy.SOURCE_AMAP), credits(plan.copy(legs = listOf(local, amap))))
    }

    @Test
    fun `a map app plans the way itself`() {
        ExternalMapApp.entries.forEach { app ->
            assertEquals(listOf(ExternalMapCopy.plannedBy(app)), credits(fixtures.plan().forExternalMap(app)))
        }
    }

    @Test
    fun `a trip whose route is gone still names its service`() {
        MapProvider.entries.forEach { provider ->
            assertTrue("$provider", credits(fixtures.plan(legs = emptyList(), provider = provider)).isNotEmpty())
        }
    }

    private fun credits(plan: TourPlan): List<String> = routeCredits(plan).map(RouteCredit::text)

    private companion object {
        const val LAST_LATIN = 0x7F
    }

    private fun ride(): TourLeg = fixtures.ride(TransitLegDetails("SUBWAY")).copy(provider = MapProvider.TRANSITOUS)

    private fun transitousTrip(vararg legs: TourLeg): TourPlan =
        fixtures.plan(mode = TravelMode.TRANSIT, provider = MapProvider.TRANSITOUS).copy(legs = legs.toList())
}
