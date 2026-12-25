package cn.anitabi.navigator.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.SettingRow

/** Shows a web page in whatever app the phone has for that. Returns false when it has none. */
internal fun UriHandler.tryOpen(url: String): Boolean = runCatching { openUri(url) }.isSuccess

/** A row that leads to a web page. Without an app to show it in, the row itself says so where it was tapped. */
@Composable
internal fun LinkRow(label: String, url: String) {
    val uriHandler = LocalUriHandler.current
    var isStuck by rememberSaveable(url) { mutableStateOf(false) }
    SettingRow(
        label,
        onClick = { isStuck = !uriHandler.tryOpen(url) },
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        value = SettingsCopy.NO_WEB_APP.takeIf { isStuck },
    )
}
