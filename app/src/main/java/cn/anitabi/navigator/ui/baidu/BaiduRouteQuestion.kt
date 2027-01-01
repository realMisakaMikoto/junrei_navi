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
internal fun BaiduConsentDetails(message: String) {
    Column {
        Text(message)
        LinkRow("百度地图开放平台隐私政策", "https://lbsyun.baidu.com/docs/pcsa/compliance/openprivacy")
    }
}
