package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.sheet.LocalBackgroundMemory

/** What a map without guidance looks at: the [whole] route, until the user moves the map to look closer. */
@Stable
internal class FreeLook(private val whole: RouteAim.Frame, isMoved: Boolean = false) {
    var isMoved by mutableStateOf(isMoved)
        private set

    val aim: RouteAim get() = if (isMoved) RouteAim.Leave(whole) else whole

    fun moved() {
        isMoved = true
    }

    fun showAll() {
        isMoved = false
    }
}

/**
 * What the user has moved the map to stays while the card moves, when the phone is turned and in a window
 * of another size; another route is shown whole.
 */
@Composable
internal fun rememberFreeLook(whole: RouteAim.Frame): FreeLook =
    rememberByName("route-map-look", freeLookSaver(whole), whole) { FreeLook(whole) }

/** Of the route only a number is saved that tells it from another one. */
private fun freeLookSaver(whole: RouteAim.Frame): Saver<FreeLook, Any> = Saver(
    save = { look -> whole.places.hashCode().takeIf { look.isMoved } },
    restore = { places -> FreeLook(whole, isMoved = places == whole.places.hashCode()) },
)

/** Where the map of a page has looked last since it was shown. */
internal class LastCamera(var position: RoutePose? = null)

/**
 * Turning the phone makes a new map, and one that the user [has moved][isMoved] goes on where the old
 * one was. Otherwise nothing is saved: a map that follows them tells where they are.
 */
@Composable
internal fun rememberLastCamera(isMoved: Boolean): LastCamera =
    rememberByName("route-map-camera", lastCameraSaver, isSaved = isMoved) { LastCamera() }

/** What covers the new map is not what covered the old one, so the padding is left out. */
private const val ROUTE_CAMERA_VERSION = 1.0

private val lastCameraSaver: Saver<LastCamera, Any> = listSaver<LastCamera, Double>(
    save = { last ->
        last.position?.let { at ->
            listOf(ROUTE_CAMERA_VERSION, at.center.latitude, at.center.longitude, at.zoom, at.bearing, at.tilt)
        }.orEmpty()
    },
    restore = { values ->
        // Until v0.6.12 the five doubles were written without a version, at the same scale.
        val fields = when {
            values.size == 5 -> values
            values.size == 6 && values.first() == ROUTE_CAMERA_VERSION -> values.drop(1)
            else -> emptyList()
        }
        LastCamera(fields.takeIf { it.size == 5 && it.all(Double::isFinite) }?.let { (lat, lon, zoom, bearing, tilt) ->
            if (lat in -90.0..90.0 && lon in -180.0..180.0 && zoom in 0.0..25.0 && tilt in 0.0..85.0) {
                RoutePose(GeoPoint(lat, lon), zoom, bearing, tilt)
            } else null
        })
    },
)

/** Whether the list of who made the map is open. */
internal class SourcesList(isOpen: Boolean = false) {
    var isOpen by mutableStateOf(isOpen)
}

/** Turning the phone neither closes the open list nor brings back one that was closed. */
@Composable
internal fun rememberSourcesList(): SourcesList = rememberByName("map-sources", sourcesListSaver) { SourcesList() }

private val sourcesListSaver = Saver<SourcesList, Any>(save = { it.isOpen }, restore = { SourcesList(it as Boolean) })

/**
 * Remembers and saves a value like `rememberSaveable`, but finds it again by its [name]. A page has one
 * route map, and when the phone is turned that moves from behind the card to a place beside it, where
 * what is saved by the place in the page is not found. Without a turn the page stays when its window
 * gets wider, and the value itself goes on at the new place.
 */
@Composable
private inline fun <reified T : Any> rememberByName(
    name: String,
    saver: Saver<T, Any>,
    key: Any? = null,
    isSaved: Boolean = true,
    crossinline create: () -> T,
): T {
    val registry = LocalSaveableStateRegistry.current
    val living = LocalBackgroundMemory.current
    val value = remember(registry, key) {
        registry?.consumeRestored(name)?.let(saver::restore) ?: living?.find(name, key) as? T ?: create()
    }
    SideEffect { living?.keep(name, key, value) }
    DisposableEffect(registry, value, isSaved) {
        val entry = registry?.takeIf { isSaved }?.registerProvider(name) {
            with(saver) { SaverScope(registry::canBeSaved).save(value) }
        }
        onDispose { entry?.unregister() }
    }
    return value
}
