package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.effectsTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng

/** What is left of a look at a route map when the phone is turned: the page is made anew, and its map with it. */
class RouteLookTest {
    private val whole = RouteAim.Frame(listOf(GeoPoint(1.0, 1.0), GeoPoint(2.0, 2.0)), MapInsetsPx(9, 9, 9, 9))
    private val closeUp = CameraPosition.Builder().target(LatLng(1.5, 1.6)).zoom(15.5).bearing(40.0).tilt(45.0).build()
    private val furtherOut = CameraPosition.Builder().target(LatLng(1.4, 1.7)).zoom(12.5).bearing(0.0).tilt(0.0).build()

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
