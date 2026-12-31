package cn.anitabi.navigator.ui.basemap

import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.map.routeColors
import cn.anitabi.navigator.ui.map.stopBitmap

/** UI state scoped to the lab activity. No preference, remote config or trial can enable ordinary APKs. */
internal class PageControls {
    val allowed = BuildConfig.BASEMAP_SCENES.split(',').filter(String::isNotEmpty).mapTo(mutableSetOf(), Scene::valueOf)
    var master by mutableStateOf(false)
        private set
    var scenes by mutableStateOf(allowed.intersect(setOf(Scene.WALK_PREVIEW, Scene.WALK_FOLLOW, Scene.DISCOVERY)))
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
        val Saver = androidx.compose.runtime.saveable.listSaver<PageControls, String>(
            save = { listOf(it.master.toString()) + it.scenes.map(Scene::name) },
            restore = { values ->
                PageControls().apply {
                    master = values.firstOrNull() == "true"
                    scenes = allowed.filterTo(mutableSetOf()) { it.name in values.drop(1) }
                }
            },
        )
    }

    fun settings(scene: Scene, padding: DiscoveryMapPadding) =
        SampleSettings(padding, master && scene in scenes, consent, false, slow, scene)
}

internal val LocalPageControls = staticCompositionLocalOf<PageControls> { error("Offline page controls missing") }

@Composable
internal fun rememberPage(
    overlay: PageOverlay,
    initial: DiscoveryCameraPosition,
    onPosition: (DiscoveryCameraPosition) -> Unit,
    onStatus: (SampleStatus) -> Unit,
): SampleController {
    val controls = LocalPageControls.current
    val context = LocalContext.current
    val container = (context.applicationContext as AnitabiApplication).container
    val density = LocalDensity.current
    val colors = routeColors()
    val moved by rememberUpdatedState(onPosition)
    val changed by rememberUpdatedState(onStatus)
    val host = remember(context, colors, density, overlay) {
        val art = SampleArt(colors.isDark, colors, stopBitmap(1, density, colors), overlay)
        SampleController(context, container, art, initial,
            onPosition = { moved(it) },
            onStatus = { status ->
                controls.status = status
                changed(status)
            },
            prompt = { if (controls.consent == null) controls.privacy = true },
            showSources = { controls.sources = true },
        )
    }
    DisposableEffect(host) {
        controls.bind(host)
        onDispose {
            controls.unbind(host)
            host.close()
        }
    }
    LifecycleResumeEffect(host) {
        host.resume()
        onPauseOrDispose { host.pause() }
    }
    return host
}

@Composable
internal fun PageSurface(
    host: SampleController,
    settings: SampleSettings?,
    modifier: Modifier,
    onSize: (IntSize) -> Unit,
) {
    SideEffect { if (settings != null) host.configure(settings) }
    key(host) {
        AndroidView(factory = { host.deck }, modifier = modifier.onSizeChanged(onSize).testTag("page-map"))
    }
}
