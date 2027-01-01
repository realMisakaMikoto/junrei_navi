package cn.anitabi.navigator.ui.basemap

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.settings.LinkRow

internal val isLiveMap = BuildConfig.BUILD_TYPE == "basemapLive"

@Composable
internal fun pageControls(): PageControls? = LocalPageControls.current

internal const val STREET_QUESTION =
    "整幅地图和必要的边距都在中国大陆范围内时，是否自动使用百度地图？同意后，百度地图 SDK 会接收浏览范围、设备与网络信息，并在本机缓存地图。" +
        "仅用于底图，不申请定位或授权算路。可以随时在「隐私」中撤回，切回全球图。"

@Composable
internal fun TrialAttribution(status: SampleStatus, open: () -> Unit) {
    val text = when (status.engine) {
        Engine.GLOBAL -> "OpenFreeMap · © OpenMapTiles · © OpenStreetMap"
        Engine.MAINLAND -> listOfNotNull("百度地图", status.approval?.takeIf(String::isNotBlank)).joinToString(" · ")
        null -> if (status.loading) "载入地图…" else "地图来源"
    }
    val font = MaterialTheme.typography.labelSmall
    // Keep the map viewport fixed when the source changes or the loading state wraps.
    val lines = with(LocalDensity.current) { font.lineHeight.toDp() * 2 } + 4.dp
    Text(text, Modifier.height(lines).clickable(onClick = open).testTag("live-attribution"),
        style = font, maxLines = 2, color = LocalAppColors.current.inkMuted)
}

@Composable
internal fun LiveSources(status: SampleStatus) {
    Column {
        status.approval?.takeIf(String::isNotBlank)?.let { Text(it) }
        status.copyright?.takeIf(String::isNotBlank)?.let { Text(it) }
        Text("全球概览由 MapLibre 绘制。符合条件的大陆街道使用百度地图。镜头和示例路线为自建数据。主动试算的百度路线只在百度地图上显示。")
        LinkRow("OpenFreeMap", "https://openfreemap.org/")
        LinkRow("OpenMapTiles", "https://openmaptiles.org/")
        LinkRow("© OpenStreetMap contributors", "https://www.openstreetmap.org/copyright")
        LinkRow("百度地图开放平台", "https://lbsyun.baidu.com/")
    }
}

internal fun SampleStatus.message() = when {
    auth != null && auth != 0 -> "百度鉴权未通过（$auth），请核对测试应用的包名和签名后重试。"
    reason == Reason.OFFLINE -> "网络不可用，恢复连接后会重新检查。"
    reason == Reason.OFFLINE_MAP -> "优先使用已下载的街区。"
    reason == Reason.KEY -> "缺少独立测试应用的 Android AK。"
    reason == Reason.CHANNEL || reason == Reason.COST -> "未核实本次联网测试的服务范围和计费限制。"
    reason == Reason.ALIGNMENT -> "两图比例或位置未对齐，已中止切换。"
    reason == Reason.TIMEOUT || reason == Reason.TILES || reason == Reason.FAILED -> "底图未能加载，可点重试。"
    reason == Reason.SPECIAL -> "当前范围未获准显示底图。"
    engine == Engine.MAINLAND -> "正在显示百度街道图。可拖动地图、缩小或搜索其他地区。"
    loading -> "正在切换底图…"
    else -> "整幅地图进入中国大陆的可用范围后自动切换。可搜索城市或输入 WGS-84 纬度、经度。"
}
