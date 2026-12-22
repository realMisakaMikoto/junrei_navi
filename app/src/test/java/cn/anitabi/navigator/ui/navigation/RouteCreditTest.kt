package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import org.junit.Assert.assertEquals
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
    fun `a transit trip that is only walked names who planned the walk`() {
        val walk = fixtures.walk(to = fixtures.a).copy(provider = MapProvider.GOOGLE)
        assertEquals(listOf(NavigationCopy.SOURCE_GOOGLE), credits(transitousTrip(walk)))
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

    private fun ride(): TourLeg = fixtures.ride(TransitLegDetails("SUBWAY")).copy(provider = MapProvider.TRANSITOUS)

    private fun transitousTrip(vararg legs: TourLeg): TourPlan =
        fixtures.plan(mode = TravelMode.TRANSIT, provider = MapProvider.TRANSITOUS).copy(legs = legs.toList())
}
