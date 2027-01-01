package cn.anitabi.navigator.ui.basemap

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.ui.map.MemoryShortage

internal val LocalMapWindow = staticCompositionLocalOf<MapWindow?> { null }

/** Keep the SDK's TextureView attached across NavHost transitions. The transparent page deck
 * above it owns the gestures, page artwork and credits. Nothing survives this composition. */
@Composable
internal fun SharedMapWindow(content: @Composable () -> Unit) {
    if (!BuildConfig.ONLINE_STREETS) return content()
    val context = LocalContext.current
    val root = LocalView.current
    val window = remember(context, root) { MapWindow(context, root) }
    val container = (context.applicationContext as AnitabiApplication).container
    DisposableEffect(window) {
        val memory = MemoryShortage(window::trim)
        context.registerComponentCallbacks(memory)
        onDispose {
            context.unregisterComponentCallbacks(memory)
            window.close()
        }
    }
    // A destination can be completely gone while Settings is on top. This collector must
    // also run when the Activity itself is stopped and Compose's UI collectors are suspended.
    LaunchedEffect(window) {
        container.baiduStreetConsent.agreed.collect { allowed -> if (allowed != true) window.withdraw() }
    }
    LaunchedEffect(window) {
        container.offlineLibrary.revision.collect { version ->
            if (window.parked?.offlineRevision != version) window.discard()
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { window }, modifier = Modifier.matchParentSize())
        CompositionLocalProvider(LocalMapWindow provides window, content = content)
    }
}

/** Temporary blank-point pickers have their own window, and tilted maps bypass the deck.
 * Neither may keep another renderer running behind it. */
@Composable
internal fun PauseWindowMap(window: MapWindow) {
    DisposableEffect(window) {
        window.block()
        onDispose { window.unblock() }
    }
}

internal class ParkedStreet(
    val surface: BaiduStreetSurface,
    val camera: BusinessCamera,
    val offlineRevision: Int,
    val dark: Boolean,
)

@SuppressLint("ViewConstructor")
internal class MapWindow(context: Context, val root: View) : FrameLayout(context) {
    private var owner: SampleController? = null
    private var blockers = 0
    private var closed = false
    var parked: ParkedStreet? = null
        private set

    // The deck above is the only gesture target, even when two textures briefly coexist.
    override fun dispatchTouchEvent(ev: MotionEvent) = false

    fun claim(page: SampleController): Boolean {
        if (closed) return false
        if (owner !== page) {
            owner?.yieldMap()
            owner = page
        }
        return blockers == 0
    }

    fun park(page: SampleController, street: ParkedStreet) {
        check(owner === page && parked == null)
        parked = street
    }

    fun leave(page: SampleController) {
        if (owner === page) owner = null
    }

    fun take(page: SampleController, street: ParkedStreet): Boolean {
        if (owner !== page || parked !== street || closed || blockers > 0) return false
        parked = null
        return true
    }

    fun discard() {
        val old = parked ?: return
        parked = null
        removeView(old.surface.view)
        runCatching { old.surface.destroy() }
    }

    fun trim() {
        discard()
        owner?.trim()
    }

    fun withdraw() {
        discard()
        owner?.withdraw()
    }

    fun block() {
        if (++blockers != 1) return
        discard()
        owner?.pause(keepStreet = false)
    }

    fun unblock() {
        if (--blockers == 0) owner?.resumeIfVisible()
    }

    fun close() {
        if (closed) return
        closed = true
        owner?.close()
        owner = null
        discard()
    }
}
