package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.effectsTest
import cn.anitabi.navigator.ui.sheet.KeepingTheBackground
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is left of a look at a route map when the phone is turned: the page is made anew, and its map with it. */
class RouteLookTest {
    private val whole = RouteAim.Frame(listOf(GeoPoint(1.0, 1.0), GeoPoint(2.0, 2.0)), MapInsetsPx(9, 9, 9, 9))
    private val closeUp = RoutePose(GeoPoint(1.5, 1.6), 15.5, 40.0, 45.0)
    private val furtherOut = RoutePose(GeoPoint(1.4, 1.7), 12.5, 0.0, 0.0)

    @Composable
    private fun BehindTheCard(map: @Composable () -> Unit) = map()

    @Composable
    private fun BesideTheCard(map: @Composable () -> Unit) = map()

    /** Shows the page with what was [saved] of it, and returns what is saved of it after [use]. */
    private fun page(
        isOnItsSide: Boolean,
        saved: Map<String, List<Any?>>? = null,
        route: RouteAim.Frame = whole,
        use: (FreeLook, LastCamera) -> Unit = { _, _ -> },
    ): Map<String, List<Any?>> {
        // All that a phone would take of it.
        val registry = SaveableStateRegistry(saved) { it is Int || it is Double || it is ArrayList<*> }
        lateinit var look: FreeLook
        lateinit var last: LastCamera
        val map = @Composable {
            look = rememberFreeLook(route)
            last = rememberLastCamera(isMoved = look.isMoved)
        }
        var kept = emptyMap<String, List<Any?>>()
        effectsTest(content = {
            CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                if (isOnItsSide) BesideTheCard(map) else BehindTheCard(map)
            }
        }) { frame ->
            use(look, last)
            frame()
            kept = registry.performSave()
        }
        return kept
    }

    @Test
    fun oldFreeCameraSurvivesUpgradeAndUnknownOrBrokenRecordsAreIgnored() {
        fun restored(vararg fields: Double): RoutePose? {
            var pose: RoutePose? = null
            page(isOnItsSide = true, saved = mapOf("route-map-camera" to listOf(fields.toList()))) { _, last ->
                pose = last.position
            }
            return pose
        }
        assertEquals(closeUp, restored(1.5, 1.6, 15.5, 40.0, 45.0))
        assertNull(restored(9.0, 1.5, 1.6, 15.5, 40.0, 45.0))
        assertNull(restored(Double.NaN, 1.6, 15.5, 40.0, 45.0))
        assertNull(restored(1.5, 1.6))
    }

    @Test
    fun whatTheUserHasMovedTheMapToIsStillThereWhenThePhoneIsTurned() {
        val upright = page(isOnItsSide = false) { look, last ->
            look.moved()
            last.position = closeUp
        }
        val onItsSide = page(isOnItsSide = true, saved = upright) { look, last ->
            assertEquals(RouteAim.Leave(whole), look.aim)
            assertEquals(closeUp, last.position)
            last.position = furtherOut
        }
        page(isOnItsSide = false, saved = onItsSide) { look, last ->
            assertEquals(RouteAim.Leave(whole), look.aim)
            assertEquals("The last look counts, not the last one in this position", furtherOut, last.position)
        }
    }

    @Test
    fun theListOfTheMapsSourcesIsAsTheUserLeftItWhenThePhoneIsTurned() {
        fun anyMap(isOnItsSide: Boolean, saved: Map<String, List<Any?>>?, use: (SourcesList) -> Unit): Map<String, List<Any?>> {
            val registry = SaveableStateRegistry(saved) { it is Boolean }
            lateinit var list: SourcesList
            val map = @Composable { list = rememberSourcesList() }
            var kept = emptyMap<String, List<Any?>>()
            effectsTest(content = {
                CompositionLocalProvider(LocalSaveableStateRegistry provides registry) {
                    if (isOnItsSide) BesideTheCard(map) else BehindTheCard(map)
                }
            }) { frame ->
                use(list)
                frame()
                kept = registry.performSave()
            }
            return kept
        }

        val upright = anyMap(isOnItsSide = false, saved = null) { it.isOpen = true }
        val onItsSide = anyMap(isOnItsSide = true, saved = upright) {
            assertTrue("the list closed when the phone was turned", it.isOpen)
            it.isOpen = false
        }
        anyMap(isOnItsSide = false, saved = onItsSide) { assertFalse("the list came back by itself", it.isOpen) }
    }

    /** The window gets wider or narrower and the page stays, as in split screen or on a tablet. */
    @Test
    fun whatTheUserHasMovedTheMapToIsStillThereInAWindowOfAnotherSize() {
        var isWide by mutableStateOf(false)
        var route by mutableStateOf(whole)
        lateinit var look: FreeLook
        lateinit var last: LastCamera
        val map = @Composable {
            look = rememberFreeLook(route)
            last = rememberLastCamera(isMoved = look.isMoved)
        }
        effectsTest(content = {
            KeepingTheBackground { if (isWide) BesideTheCard(map) else BehindTheCard(map) }
        }) { frame ->
            look.moved()
            last.position = closeUp
            listOf(true, false).forEach {
                isWide = it
                frame()
                assertEquals("wide: $it", RouteAim.Leave(whole), look.aim)
                assertEquals("wide: $it", closeUp, last.position)
            }
            look.showAll()
            isWide = true
            frame()
            assertEquals(whole, look.aim)

            look.moved()
            route = whole.copy(places = whole.places.reversed())
            isWide = false
            frame()
            assertEquals("another route is shown whole", route, look.aim)
        }
    }

    @Test
    fun aMapThatWasLeftAloneOrBroughtBackShowsTheWholeRoute() {
        val untouched = page(isOnItsSide = false) { _, last -> last.position = closeUp }
        val broughtBack = page(isOnItsSide = true, saved = untouched) { look, last ->
            assertEquals(whole, look.aim)
            assertNull("A map that follows the user would tell where they are", last.position)
            look.moved()
            look.showAll()
        }
        page(isOnItsSide = false, saved = broughtBack) { look, _ -> assertEquals(whole, look.aim) }
    }

    @Test
    fun anotherRouteIsShownWholeAlsoAfterThePhoneWasTurned() {
        val upright = page(isOnItsSide = false) { look, _ -> look.moved() }
        val other = whole.copy(places = whole.places.reversed())
        page(isOnItsSide = true, saved = upright, route = other) { look, _ -> assertEquals(other, look.aim) }
    }

    @Test
    fun aMapThatHasNeverShownAnythingLeavesNoPlaceToGoBackTo() {
        val upright = page(isOnItsSide = false) { look, _ -> look.moved() }
        page(isOnItsSide = true, saved = upright) { _, last -> assertNull(last.position) }
    }
}
