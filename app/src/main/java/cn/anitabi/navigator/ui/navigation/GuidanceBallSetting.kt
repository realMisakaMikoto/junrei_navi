package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.navigation.allowsGuidanceBall
import cn.anitabi.navigator.navigation.hasPromotedNavigation
import cn.anitabi.navigator.navigation.setGuidanceBall
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.planner.overlaySettingsIntent

@Composable
internal fun GuidanceBallSetting() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(false) }
    var promoted by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(allowsGuidanceBall(context)) }
    var failed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        allowed = NavigationControlAvailability.canShowOverlay(context)
        promoted = hasPromotedNavigation(context)
        onPauseOrDispose { }
    }
    if (promoted) {
        Notice("切换应用后，下一步会显示在系统顶部。")
        return
    }
    if (failed) Notice("请在系统设置中允许巡礼手帳显示在其他应用上层。")
    val on = enabled && allowed
    TextAction(
        if (on) "关闭贴边导航球" else "切换应用后显示导航球",
        {
            enabled = !on
            setGuidanceBall(context, enabled)
            if (enabled && !allowed) {
                failed = runCatching { context.startActivity(overlaySettingsIntent(context)) }.isFailure
            }
        },
        Modifier.fillMaxWidth(),
    )
}
