package cn.anitabi.navigator.ui.home

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.LocalAppColors

internal const val AMAP_LOCATION_CONSENT_TAG = "amap-location-consent"

/**
 * Asks once, the first time the user is found in mainland China, whether AMap may locate them.
 * AMap gets the position and the Wi-Fi and cell surroundings, so nothing is sent before a yes.
 * Closing the question without an answer counts as no; the switch in settings changes it later.
 */
@Composable
internal fun AmapLocationConsentPrompt() {
    val context = LocalContext.current.applicationContext
    val controller = remember(context) { (context as? AnitabiApplication)?.container?.liveLocation?.amap } ?: return
    val needed by controller.consentNeeded.collectAsStateWithLifecycle()
    if (!needed) return
    val c = LocalAppColors.current
    AlertDialog(
        onDismissRequest = { controller.answer(false) },
        title = { Text(SettingsCopy.AMAP_LOCATION_TITLE) },
        text = { Text(SettingsCopy.AMAP_LOCATION_BODY) },
        confirmButton = {
            TextButton(onClick = { controller.answer(true) }) { Text(SettingsCopy.AMAP_LOCATION_AGREE, color = c.ink) }
        },
        dismissButton = {
            TextButton(onClick = { controller.answer(false) }) { Text(SettingsCopy.AMAP_LOCATION_DECLINE, color = c.ink) }
        },
        modifier = Modifier.testTag(AMAP_LOCATION_CONSENT_TAG),
    )
}
