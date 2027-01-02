package cn.anitabi.navigator.ui.map

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.anitabi.navigator.R
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.settings.MapSources
import cn.anitabi.navigator.ui.settings.PlaceSources

/** Entering the source list does not open an external site. Feedback is an explicit link. */
internal fun mapSourceLinks(center: GeoPoint?, nativeZoom: Double?): List<Pair<String, String>> {
    val target = if (center != null && nativeZoom != null && nativeZoom.isFinite())
        "#/${center.longitude}/${center.latitude}/$nativeZoom" else ""
    return MapSources + listOfNotNull(
        if (target.isNotEmpty()) "Improve this map · 改进地图" to "https://apps.mapbox.com/feedback/$target" else null,
        "MapLibre" to "https://maplibre.org/",
    ) + PlaceSources
}

@Composable
internal fun MapCredits(
    mapbox: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    customCredit: String? = null,
) {
    val colors = LocalAppColors.current
    val shape = MaterialTheme.shapes.extraSmall
    val label = MaterialTheme.typography.labelSmall
    FlowRow(
        // Reserve the full touch target above map controls, but paint only the compact label.
        modifier.padding(horizontal = Space.xs).clip(shape)
            .clickable(role = Role.Button, onClickLabel = "查看地图来源", onClick = onOpen)
            .testTag("map-credits").heightIn(min = Size.touch)
            .padding(vertical = Space.xxs).wrapContentHeight()
            .background(colors.surface.copy(alpha = .92f), shape)
            .padding(horizontal = Space.xs, vertical = 2.dp),
        // On a narrow screen give enlarged text a full line below the logo.
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (mapbox && customCredit == null) {
            val logo = if (colors.isDark) R.drawable.mapbox_logo_white else R.drawable.mapbox_logo_black
            val logoHeight = with(LocalDensity.current) { maxOf(12.dp, 30.toDp()) }
            Image(painterResource(logo), contentDescription = "Mapbox",
                modifier = Modifier.height(logoHeight).width(logoHeight * (800f / 180f)))
        }
        val text = when {
            customCredit != null -> customCredit
            mapbox -> "© Mapbox · 改进地图\n© OpenStreetMap"
            else -> "OpenFreeMap · © OpenMapTiles\n© OpenStreetMap"
        }
        val style = if (customCredit == null) label.copy(fontSize = 10.sp, lineHeight = 12.sp) else label
        Text(text, style = style, color = colors.ink)
    }
}
