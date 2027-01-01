package cn.anitabi.navigator.ui.basemap

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.KeyService
import cn.anitabi.navigator.ui.baidu.BaiduStreetQuestion
import cn.anitabi.navigator.ui.copy.MapCopy
import cn.anitabi.navigator.ui.discovery.map.MapLibreDiscoveryMapAdapter
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.map.LocalApiKeys
import cn.anitabi.navigator.ui.map.MapCredits
import cn.anitabi.navigator.ui.map.collectKeys
import cn.anitabi.navigator.ui.map.mapSourceLinks
import cn.anitabi.navigator.ui.settings.SourcesDialog

internal val appRouteMaps = RoutePages
internal val appDiscoveryMaps = DiscoveryPages

/** Each call site owns its hosts. No global camera, selected ID, gesture or navigation session. */
@Composable
internal fun pageControls(): PageControls? {
    val container = (LocalContext.current.applicationContext as AnitabiApplication).container
    val consent = container.baiduStreetConsent
    val accepted by consent.agreed.collectAsStateWithLifecycle()
    val routeQuestion by container.baiduRouteConsent.pending.collectAsStateWithLifecycle()
    val keys by LocalApiKeys.current.collectKeys()
    val loaded = keys ?: return null // Never request a different style while the keystore is opening.
    val token = loaded[KeyService.MAPBOX] ?: BuildConfig.MAPBOX_PUBLIC_TOKEN.takeIf(String::isNotBlank)?.let(::ApiKey)
    val controls = remember(token, container) {
        PageControls(token = token, decoration = { host, settings, status, obstacles ->
            PageNotice(host, settings, status, token != null, obstacles)
        }).apply {
            switch(BuildConfig.APP_STREETS)
            agree(accepted)
        }
    }
    SideEffect { if (controls.consent != accepted) controls.agree(accepted) }
    if (controls.privacy && BuildConfig.APP_STREETS && accepted == null && routeQuestion == null) {
        BaiduStreetQuestion { allow ->
            controls.privacy = false
            if (consent.agreed.value == null && !consent.change(allow)) controls.agree(false)
        }
    }
    if (controls.sources) {
        val status = controls.status
        val camera = controls.current?.takeIf {
            status.engine == Engine.GLOBAL && token != null && !it.usingOfflineMaps
        }?.position
        val links = mapSourceLinks(camera?.center, camera?.zoom?.minus(MapLibreDiscoveryMapAdapter.ZOOM_OFFSET)?.toDouble()) +
            listOfNotNull(status.approval, status.copyright).filter(String::isNotBlank).map {
                it to "https://lbsyun.baidu.com/"
            }
        SourcesDialog(MapCopy.SOURCES, links) { controls.sources = false }
    }
    return controls
}

/** Credit the visible renderer only, above the card and below system chrome. */
@Composable
private fun BoxScope.PageNotice(
    host: SampleController,
    settings: SampleSettings,
    status: SampleStatus,
    hasToken: Boolean,
    obstacles: List<ScreenRect>,
) {
    val safe = with(LocalDensity.current) {
        with(settings.padding) { Modifier.absolutePadding(left.toDp(), top.toDp(), right.toDp(), bottom.toDp()) }
    }
    Box(Modifier.fillMaxSize().then(safe)) {
        if (status.engine != null) {
            MapCredits(
                mapbox = status.engine == Engine.GLOBAL && hasToken && !host.usingOfflineMaps,
                baidu = status.engine == Engine.MAINLAND,
                approval = status.approval,
                onOpen = host::openSources,
                // Move credits around the actual trip and scope buttons. These are
                // decoration insets, so a changing count never pans or restarts the map.
                modifier = Modifier.align(Alignment.BottomStart).layout { measurable, constraints ->
                    val child = measurable.measure(constraints)
                    val p = settings.padding
                    val lift = creditLift(p.left, p.top + constraints.maxHeight, child.width, child.height, obstacles)
                        .coerceAtMost(constraints.maxHeight - child.height)
                    layout(child.width, child.height + lift) { child.place(0, 0) }
                },
            )
        }
        if (!status.loading && status.reason in setOf(Reason.FAILED, Reason.TIMEOUT, Reason.ALIGNMENT, Reason.OFFLINE)) {
            val place = if (status.engine == null) Modifier.align(Alignment.Center).offset(y = 38.dp)
                else Modifier.align(Alignment.TopEnd)
            TextButton(onClick = host::retry, modifier = place.testTag("street-map-retry")) {
                Text(if (status.engine == null) "重新载入地图" else "重试街道图")
            }
        }
    }
}
