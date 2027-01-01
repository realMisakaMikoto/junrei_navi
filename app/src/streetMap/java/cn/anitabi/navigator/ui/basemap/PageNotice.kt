package cn.anitabi.navigator.ui.basemap

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.map.MapCredits
import cn.anitabi.navigator.ui.map.creditLift

/** Credit the visible renderer only, above the card and below system chrome. */
@Composable
internal fun BoxScope.PageNotice(
    host: SampleController,
    settings: SampleSettings,
    status: SampleStatus,
    hasToken: Boolean,
    obstacles: List<ScreenRect>,
) {
    val safe = with(LocalDensity.current) {
        with(settings.padding) { Modifier.absolutePadding(left.toDp(), top.toDp(), right.toDp(), bottom.toDp()) }
    }
    Box(Modifier.fillMaxSize().then(safe)) {
        if (status.engine != null) {
            MapCredits(
                mapbox = status.engine == Engine.GLOBAL && hasToken && !host.usingOfflineMaps,
                customCredit = if (status.engine == Engine.MAINLAND) {
                    listOfNotNull("百度地图", status.approval?.takeIf(String::isNotBlank)).joinToString(" · ")
                } else null,
                onOpen = host::openSources,
                // Move credits around the actual trip and scope buttons. These are
                // decoration insets, so a changing count never pans or restarts the map.
                modifier = Modifier.align(Alignment.BottomStart).layout { measurable, constraints ->
                    val child = measurable.measure(constraints)
                    val p = settings.padding
                    val lift = creditLift(p.left, p.top + constraints.maxHeight, child.width, child.height, obstacles)
                        .coerceAtMost(constraints.maxHeight - child.height)
                    layout(child.width, child.height + lift) { child.place(0, 0) }
                },
            )
        }
        if (!status.loading && status.reason in setOf(Reason.FAILED, Reason.TIMEOUT, Reason.TILES, Reason.ALIGNMENT, Reason.OFFLINE)) {
            val place = if (status.engine == null) Modifier.align(Alignment.Center).offset(y = 38.dp)
                else Modifier.align(Alignment.TopEnd)
            TextButton(onClick = host::retry, modifier = place.testTag("street-map-retry")) {
                Text(when (status.engine) {
                    null -> "重新载入地图"
                    Engine.GLOBAL -> "重试街道图"
                    Engine.MAINLAND -> "重试地图切换"
                })
            }
        }
    }
}
