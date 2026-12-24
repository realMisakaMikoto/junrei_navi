package cn.anitabi.navigator.ui.sheet

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What the background of a page remembers beyond its place there. The card below the map and the one
 * beside it draw the map at two places, and a window that gets wider or narrower without a turn of the
 * phone moves it from one to the other. Nothing is saved then, and at the new place it would begin
 * anew. A value is found by its name, and only for the same key, such as the route it belongs to.
 */
internal class BackgroundMemory {
    private var kept = emptyMap<String, Pair<Any?, Any>>()

    fun keep(name: String, key: Any?, value: Any) {
        kept = kept + (name to (key to value))
    }

    fun find(name: String, key: Any?): Any? = kept[name]?.takeIf { (itsKey) -> itsKey == key }?.second
}

/** Null where nothing moves the background, so that a map there needs no memory beyond its place. */
internal val LocalBackgroundMemory = staticCompositionLocalOf<BackgroundMemory?> { null }

/** Draws [page] with one memory for its background, wherever in it that is drawn. */
@Composable
internal fun KeepingTheBackground(page: @Composable () -> Unit) {
    val memory = remember { BackgroundMemory() }
    CompositionLocalProvider(LocalBackgroundMemory provides memory, page)
}
