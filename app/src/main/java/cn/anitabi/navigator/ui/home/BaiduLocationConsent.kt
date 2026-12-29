package cn.anitabi.navigator.ui.home

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.ui.baidu.BaiduConsentDetails
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog

internal const val BAIDU_LOCATION_CONSENT_TAG = "baidu-location-consent"

/**
 * Asks once, the first time the user is found in mainland China, whether Baidu may locate them.
 * Baidu gets the position and the Wi-Fi and cell surroundings, so nothing is sent before a yes.
 */
@Composable
internal fun BaiduLocationConsentPrompt() {
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { (context as? AnitabiApplication)?.container?.liveLocation?.baidu } ?: return
    val needed by controller.consentNeeded.collectAsStateWithLifecycle()
    if (needed) BaiduLocationQuestion(controller::answer)
}

/**
 * The question itself. It comes up on its own, over a map that may just be tapped, and its answer is
 * kept, so a tap beside it is none. Back counts as no; the switch in settings changes it later.
 */
@Composable
internal fun BaiduLocationQuestion(onAnswer: (Boolean) -> Unit) = InkDialog(
    onDismissRequest = { onAnswer(false) },
    title = { Text(SettingsCopy.BAIDU_LOCATION_TITLE) },
    text = { BaiduConsentDetails(SettingsCopy.BAIDU_LOCATION_BODY) },
    confirmButton = { DialogAction(SettingsCopy.BAIDU_LOCATION_AGREE, { onAnswer(true) }, primary = true) },
    dismissButton = { DialogAction(SettingsCopy.BAIDU_LOCATION_DECLINE, { onAnswer(false) }) },
    modifier = Modifier.testTag(BAIDU_LOCATION_CONSENT_TAG),
    dismissOnClickOutside = false,
)
