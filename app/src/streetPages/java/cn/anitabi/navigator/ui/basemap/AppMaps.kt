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
        val summary = status.mapExplanation(controls.current?.position?.bearing ?: 0f, accepted)
        SourcesDialog(MapCopy.SOURCES, links, mapStatus = summary) { controls.sources = false }
    }
    return controls
}

/** Only in the source sheet the user opened. Never include fixes, coordinates or SDK responses. */
private fun SampleStatus.mapExplanation(bearing: Float, consent: Boolean?): String? = when {
    engine == Engine.MAINLAND && reason in setOf(Reason.TIMEOUT, Reason.FAILED, Reason.ALIGNMENT, Reason.TILES) ->
        "目标地图未能就绪，继续显示百度地图。"
    engine == Engine.MAINLAND -> "当前使用百度地图。"
    engine != Engine.GLOBAL -> null
    else -> when (reason) {
        Reason.CONSENT -> if (consent == false) "百度底图已关闭。可在设置的隐私选项中开启。"
            else "尚未同意使用百度底图。底图和定位分别授权。"
        Reason.OFFLINE_MAP -> "优先使用已下载的离线地图。"
        Reason.OFFLINE -> "网络不可用，恢复连接后会重新检查。"
        Reason.AREA, Reason.SPECIAL -> "当前画面和地图边缘未完全落在可用范围内，使用全球地图。"
        Reason.SDK -> if (bearing != 0f) "地图已旋转。轻点指南针回正后会重新检查。"
            else "此设备暂时无法使用百度底图。"
        Reason.TIMEOUT -> "百度地图未及时就绪，继续显示全球地图。"
        Reason.TILES -> "百度地图暂时没有可用图块，继续显示全球地图。"
        Reason.ALIGNMENT -> "两张地图的位置或比例未能对齐，继续显示全球地图。"
        Reason.FAILED -> if (auth != null && auth != 0) "百度地图授权验证失败，继续显示全球地图。"
            else "百度地图未能打开，继续显示全球地图。"
        Reason.KEY, Reason.COST, Reason.CHANNEL -> "当前版本未启用百度底图。"
        Reason.UNSUPPORTED -> "此操作使用全球地图。"
        else -> "当前使用全球地图。"
    }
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
        if (!status.loading && status.reason in setOf(Reason.FAILED, Reason.TIMEOUT, Reason.TILES, Reason.ALIGNMENT, Reason.OFFLINE)) {
            val place = if (status.engine == null) Modifier.align(Alignment.Center).offset(y = 38.dp)
                else Modifier.align(Alignment.TopEnd)
            TextButton(onClick = host::retry, modifier = place.testTag("street-map-retry")) {
                Text(when (status.engine) {
                    null -> "重新载入地图"
                    Engine.GLOBAL -> "重试街道图"
                    Engine.MAINLAND -> "重试地图切换"
                })
            }
        }
    }
}
