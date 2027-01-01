package cn.anitabi.navigator.ui.basemap

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.map.routeColors
import cn.anitabi.navigator.ui.map.stopBitmap

/** One control set per visible application page. Only the isolated activity supplies an example. */
internal class PageControls(
    val example: MapExample? = null,
    val token: cn.anitabi.navigator.security.ApiKey? = null,
    val decoration: (@Composable BoxScope.(SampleController, SampleSettings, SampleStatus, List<ScreenRect>) -> Unit)? = null,
) {
    val allowed = BuildConfig.BASEMAP_SCENES.split(',').filter(String::isNotEmpty).mapTo(mutableSetOf(), Scene::valueOf)
    var master by mutableStateOf(false)
        private set
    var scenes by mutableStateOf(if (example == null) allowed.toSet()
        else allowed.intersect(setOf(Scene.WALK_PREVIEW, Scene.WALK_FOLLOW, Scene.DISCOVERY)))
        private set
    var consent by mutableStateOf<Boolean?>(null)
        private set
    var slow by mutableStateOf(false)
    var privacy by mutableStateOf(false)
    var sources by mutableStateOf(false)
    var options by mutableStateOf(false)
    var status by mutableStateOf(SampleStatus())
    private val pages = mutableSetOf<SampleController>()
    val current get() = pages.lastOrNull()

    fun bind(host: SampleController) { pages += host }
    fun unbind(host: SampleController) { pages -= host }
    fun switch(on: Boolean) {
        if (!on) pages.forEach { it.disable() }
        master = on
    }
    fun agree(value: Boolean?) {
        if (value != true) pages.forEach { it.disable() }
        consent = value
    }
    fun toggle(scene: Scene) {
        if (scene !in allowed) return
        if (scene in scenes) {
            pages.filter { it.scene == scene }.forEach { it.disable() }
            scenes = scenes - scene
        } else scenes = scenes + scene
    }

    companion object {
        fun saver(example: MapExample) = androidx.compose.runtime.saveable.listSaver<PageControls, String>(
            save = { listOf(it.master.toString()) + it.scenes.map(Scene::name) },
            restore = { values ->
                PageControls(example).apply {
                    master = values.firstOrNull() == "true"
                    scenes = allowed.filterTo(mutableSetOf()) { it.name in values.drop(1) }
                }
            },
        )
    }

    fun settings(scene: Scene, padding: DiscoveryMapPadding) =
        SampleSettings(padding, master && scene in scenes, consent, slow, scene)
}

internal val LocalPageControls = staticCompositionLocalOf<PageControls> { error("Map page controls missing") }

@Composable
internal fun rememberPage(
    controls: PageControls,
    overlay: PageOverlay,
    initial: DiscoveryCameraPosition,
    onPosition: (DiscoveryCameraPosition) -> Unit,
    onStatus: (SampleStatus) -> Unit,
): SampleController {
    val context = LocalContext.current
    val container = (context.applicationContext as AnitabiApplication).container
    val shared = LocalMapWindow.current
    val root = LocalView.current
    val window = shared?.takeIf { it.root === root }
    if (shared != null && window == null) PauseWindowMap(shared)
    val density = LocalDensity.current
    val colors = routeColors()
    val moved by rememberUpdatedState(onPosition)
    val changed by rememberUpdatedState(onStatus)
    val host = remember(context, density.density, overlay, controls, window) {
        val art = SampleArt(colors.isDark, colors, stopBitmap(1, density, colors), overlay, controls.example)
        lateinit var page: SampleController
        page = SampleController(context, container, art, initial,
            onPosition = { if (controls.current === page) moved(it) },
            onStatus = { status ->
                if (controls.current === page) {
                    controls.status = status
                    changed(status)
                }
            },
            prompt = { if (controls.consent == null) controls.privacy = true },
            showSources = { controls.sources = true },
            token = controls.token,
            window = window,
        )
        page
    }
    DisposableEffect(host) {
        controls.bind(host)
        onDispose {
            controls.unbind(host)
            host.close()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(host, lifecycle) {
        // A foreground page can change LifecycleOwner without ever leaving the foreground.
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> host.visible(true)
                Lifecycle.Event.ON_PAUSE -> host.visible(false)
                else -> Unit
            }
        }
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.visible(false)
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return host
}

@Composable
internal fun PageSurface(
    controls: PageControls,
    host: SampleController,
    settings: SampleSettings?,
    modifier: Modifier,
    creditObstacles: List<ScreenRect> = emptyList(),
    onSize: (IntSize) -> Unit,
) {
    SideEffect { if (settings != null) host.configure(settings) else host.awaitLayout() }
    Box(modifier.onSizeChanged(onSize)) {
        key(host) {
            AndroidView(factory = { host.deck }, modifier = Modifier.matchParentSize().testTag("page-map"))
        }
        if (settings != null) controls.decoration?.invoke(this, host, settings, controls.status, creditObstacles)
    }
}
