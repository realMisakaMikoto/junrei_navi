package cn.anitabi.navigator.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.ValueRow
import cn.anitabi.navigator.update.UpdateState

internal const val REPOSITORY_URL = "https://github.com/realMisakaMikoto/junrei_navi/blob/main"
private const val LICENSE_URL = "$REPOSITORY_URL/LICENSE"
private const val PRIVACY_URL = "$REPOSITORY_URL/PRIVACY.md"

/** Where each data source's terms live; the anitabi licence needs its attribution kept visible. */
private val Sources = listOf(
    SettingsCopy.SOURCE_ANITABI to "https://github.com/anitabi/anitabi.cn-document/blob/main/api.md",
    SettingsCopy.SOURCE_BANGUMI to "https://bangumi.github.io/api/",
    SettingsCopy.SOURCE_MAPBOX to "https://www.mapbox.com/about/maps/",
    SettingsCopy.SOURCE_OSM to "https://www.openstreetmap.org/copyright",
    SettingsCopy.SOURCE_GOOGLE to "https://developers.google.com/maps/documentation/routes",
    SettingsCopy.SOURCE_AMAP to "https://lbs.amap.com/api/webservice/summary",
    SettingsCopy.SOURCE_TRANSITOUS to "https://transitous.org/sources/",
    SettingsCopy.SOURCE_FIREBASE to "https://firebase.google.com/",
)

/** Which release this is, whether there is a newer one, and whose data and terms it stands on. */
@Composable
internal fun AboutSection(update: UpdateState, onUpdate: (() -> Unit)?) {
    var sourcesOpen by rememberSaveable { mutableStateOf(false) }
    SectionTitle(SettingsCopy.ABOUT)
    RowGroup {
        ValueRow(SettingsCopy.version(BuildConfig.VERSION_NAME))
        if (onUpdate != null) UpdateRow(update, onUpdate)
        SettingRow(SettingsCopy.SOURCES, onClick = { sourcesOpen = true }, value = SettingsCopy.SOURCES_VALUE)
        LinkRow(SettingsCopy.LICENSES, LICENSE_URL)
        LinkRow(SettingsCopy.PRIVACY_POLICY, PRIVACY_URL)
    }
    if (sourcesOpen) SourcesDialog(onClose = { sourcesOpen = false })
}

@Composable
private fun SourcesDialog(onClose: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    InkDialog(
        onDismissRequest = onClose,
        title = { Text(SettingsCopy.SOURCES) },
        text = {
            // Eight links are taller than a small screen at a large font size.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                Sources.forEach { (label, url) -> SourceLink(label, open = { uriHandler.tryOpen(url) }) }
            }
        },
        confirmButton = { DialogAction(CommonCopy.CLOSE, onClose) },
    )
}

/** One source, which leads to its terms. [open] returns false when no app could show them. */
@Composable
private fun SourceLink(label: String, open: () -> Boolean) {
    val c = LocalAppColors.current
    var isStuck by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Size.touch)
            .clip(Shapes.badge)
            .clickable(role = Role.Button) { isStuck = !open() }
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink)
            if (isStuck) Text(SettingsCopy.NO_WEB_APP, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
        }
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = c.inkFaint, modifier = Modifier.size(18.dp))
    }
}
