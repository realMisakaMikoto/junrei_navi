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
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space

/** Whose map the app shows, with the page that says so. */
internal val MapSources = listOf(
    SettingsCopy.SOURCE_MAPBOX to "https://www.mapbox.com/about/maps/",
    "OpenFreeMap · 离线街道" to "https://openfreemap.org/",
    "© OpenMapTiles" to "https://openmaptiles.org/",
    SettingsCopy.SOURCE_OSM to "https://www.openstreetmap.org/copyright",
)

internal val PlaceSources = listOf(
    "日本地点资料 · ODbL 1.0 · Geofabrik" to "https://download.geofabrik.de/asia/japan.html",
    "GeoNames · 附近地名与车站住宿 · CC BY 4.0" to "https://www.geonames.org/",
    "地点数据日期、匹配方法和许可" to "https://github.com/realMisakaMikoto/junrei_navi/blob/main/docs/PLACE_GUIDE.md",
)

/** Lists whose data is shown: [sources] are names with the page each one leads to. */
@Composable
internal fun SourcesDialog(
    title: String, sources: List<Pair<String, String>>, mapStatus: String? = null, onClose: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    InkDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        textScrollsItself = true,
        text = {
            // The links together are taller than a small screen at a large font size.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.xxs)) {
                if (mapStatus != null) Text(mapStatus, style = MaterialTheme.typography.bodyMedium)
                sources.forEach { (label, url) -> SourceLink(label, open = { uriHandler.tryOpen(url) }) }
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
