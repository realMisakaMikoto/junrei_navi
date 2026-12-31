package cn.anitabi.navigator.ui.baidu

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.network.baidu.BaiduRouteConsent
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.settings.LinkRow

@Composable
internal fun BaiduRouteConsentHost(consent: BaiduRouteConsent) {
    LifecycleResumeEffect(consent) {
        consent.canAsk = true
        onPauseOrDispose { consent.canAsk = false }
    }
    val pending by consent.pending.collectAsStateWithLifecycle()
    pending?.let { prompt -> BaiduRouteQuestion { prompt.complete(it) } }
}

@Composable
internal fun BaiduRouteQuestion(answer: (Boolean) -> Unit) = InkDialog(
    onDismissRequest = { answer(false) },
    title = { Text("使用百度规划国内路线吗") },
    text = {
        BaiduConsentDetails(
            "规划和重算时，百度地图会接收起点、途经点、目的地、出行方式和必要的设备及网络信息。" +
                "百度定位需另行同意。可随时在设置的隐私选项中关闭，关闭后仍可选择外部地图",
        )
    },
    confirmButton = { DialogAction("同意并规划", { answer(true) }, primary = true) },
    dismissButton = { DialogAction("不用", { answer(false) }) },
    modifier = Modifier.testTag("baidu-route-consent"),
    dismissOnClickOutside = false,
)

@Composable
internal fun BaiduStreetQuestion(answer: (Boolean) -> Unit) = InkDialog(
    onDismissRequest = { answer(false) },
    title = { Text("自动显示中国大陆的百度地图吗") },
    text = {
        BaiduConsentDetails(
            "浏览、预览路线或导航时，只要整幅地图和必要的边距都在中国大陆范围内，就会自动使用百度地图。" +
                "缩小后仍符合条件，也会继续使用。已下载的离线地图优先。" +
                "百度地图 SDK 将接收浏览范围和必要的设备、网络信息，并在本机缓存地图。" +
                "只授权底图，无需定位。算路和网络定位需分别同意。百度路线仅在百度底图上显示。" +
                "随时可在设置的隐私选项中关闭。",
        )
    },
    confirmButton = { DialogAction("同意使用", { answer(true) }, primary = true) },
    dismissButton = { DialogAction("不用", { answer(false) }) },
    modifier = Modifier.testTag("baidu-street-consent"),
    dismissOnClickOutside = false,
)

@Composable
internal fun BaiduConsentDetails(message: String) {
    Column {
        Text(message)
        LinkRow("百度地图开放平台隐私政策", "https://lbsyun.baidu.com/docs/pcsa/compliance/openprivacy")
    }
}
