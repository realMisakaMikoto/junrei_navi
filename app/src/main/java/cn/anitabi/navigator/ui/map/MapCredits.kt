package cn.anitabi.navigator.ui.map

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.R
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.settings.MapSources
import cn.anitabi.navigator.ui.settings.PlaceSources

/** Entering the source list does not open an external site. Feedback is an explicit link. */
internal fun mapSourceLinks(center: GeoPoint?, nativeZoom: Double?): List<Pair<String, String>> {
    val target = if (center != null && nativeZoom != null && nativeZoom.isFinite())
        "#/${center.longitude}/${center.latitude}/$nativeZoom" else ""
    return MapSources + listOfNotNull(
        if (target.isNotEmpty()) "Improve this map · 改进地图" to "https://apps.mapbox.com/feedback/$target" else null,
        "百度地图开放平台" to "https://lbsyun.baidu.com/",
        "MapLibre" to "https://maplibre.org/",
    ) + PlaceSources
}

@Composable
internal fun MapCredits(
    mapbox: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    baidu: Boolean = false,
    approval: String? = null,
) {
    val logoHeight = with(LocalDensity.current) { maxOf(18.dp, 30.toDp()) }
    Row(
        modifier.padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color.White)
            .clickable(role = Role.Button, onClickLabel = "查看地图来源", onClick = onOpen)
            .testTag("map-credits").padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (mapbox && !baidu) {
            Image(painterResource(R.drawable.mapbox_logo_black), contentDescription = "Mapbox",
                modifier = Modifier.height(logoHeight).width(logoHeight * (800f / 180f)))
            Spacer(Modifier.width(6.dp))
        }
        val text = when {
            baidu -> listOfNotNull("百度地图", approval?.takeIf(String::isNotBlank)).joinToString(" · ")
            mapbox -> "© Mapbox · © OpenStreetMap\n改进地图"
            else -> "OpenFreeMap · © OpenMapTiles\n© OpenStreetMap"
        }
        Text(text, style = MaterialTheme.typography.labelSmall, color = Color(0xff20272b))
    }
}
