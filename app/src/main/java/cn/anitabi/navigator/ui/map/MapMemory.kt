package cn.anitabi.navigator.ui.map

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import org.maplibre.android.maps.MapView

/** A map keeps the tiles it has shown. It lets go of those out of sight when the system needs the memory. */
@Composable
internal fun ReleaseMapMemory(mapView: MapView) {
    val context = LocalContext.current
    DisposableEffect(context, mapView) {
        val shortage = MemoryShortage(mapView::onLowMemory)
        context.registerComponentCallbacks(shortage)
        onDispose { context.unregisterComponentCallbacks(shortage) }
    }
}

/** Calls [release] when memory is short, not merely because the app has left the screen. */
internal class MemoryShortage(private val release: () -> Unit) : ComponentCallbacks2 {
    override fun onTrimMemory(level: Int) {
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) release()
    }

    // This is how Android before 14 tells an app that is on the screen.
    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() = release()

    override fun onConfigurationChanged(newConfig: Configuration) = Unit
}
