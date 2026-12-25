package cn.anitabi.navigator.ui.map

import androidx.lifecycle.Lifecycle
import org.maplibre.android.maps.MapView

/** Leads [view] through the steps of a page, each of them once and in their order, up to its end. */
internal class MapViewSteps(private val view: MapView) {
    private var isStarted = false
    private var isResumed = false
    private var isDestroyed = false

    fun follow(event: Lifecycle.Event) {
        if (isDestroyed) return
        when (event) {
            Lifecycle.Event.ON_START -> start()
            Lifecycle.Event.ON_RESUME -> resume()
            Lifecycle.Event.ON_PAUSE -> pause()
            Lifecycle.Event.ON_STOP -> stop()
            else -> Unit
        }
    }

    /** A view that has come to its end can not be used again. */
    fun destroy() {
        if (isDestroyed) return
        stop()
        isDestroyed = true
        view.onDestroy()
    }

    private fun start() {
        if (isStarted) return
        view.onStart()
        isStarted = true
    }

    private fun resume() {
        if (isResumed) return
        view.onResume()
        isResumed = true
    }

    private fun pause() {
        if (!isResumed) return
        view.onPause()
        isResumed = false
    }

    private fun stop() {
        pause()
        if (!isStarted) return
        view.onStop()
        isStarted = false
    }
}
