package cn.anitabi.navigator.ui.navigation

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.navigation.LiveBusArrivalUi
import cn.anitabi.navigator.navigation.amapRideUrl
import cn.anitabi.navigator.navigation.minutesUntilBus
import cn.anitabi.navigator.navigation.openInExternalMap
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.planner.CLOCK
import java.time.Instant
import kotlinx.coroutines.delay

/** Keep the external map action available, independently of the forecast. */
@Composable
internal fun BusArrivalAction(bus: TourLeg) {
    val context = LocalContext.current
    var hasFailed by remember(bus) { mutableStateOf(false) }
    OutlineButton(
        NavigationCopy.BUS_ARRIVALS,
        onClick = { hasFailed = !openInExternalMap(context, ExternalMapApp.AMAP, amapRideUrl(bus, context.packageName)) },
        modifier = Modifier.fillMaxWidth().padding(top = Space.s),
    )
    if (hasFailed) Notice(ExternalMapCopy.failed(ExternalMapApp.AMAP), warning = true)
}

/** The countdown is read on demand so that updates do not interrupt TalkBack. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BusForecast(live: LiveBusArrivalUi?, clock: PlaceClock) {
    val colors = LocalAppColors.current
    val box = Modifier.fillMaxWidth().background(colors.surfaceStrong, Shapes.row)
        .padding(horizontal = Space.m, vertical = Space.s)
    if (live == null) {
        Text(NavigationCopy.NO_BUS_FORECAST, box, color = colors.inkMuted, style = MaterialTheme.typography.bodyMedium)
        return
    }
    fun minutesLeft() = minutesUntilBus(live.secondsLeft(SystemClock.elapsedRealtime()))
    val minutes by produceState(minutesLeft(), live) {
        value = minutesLeft()
        while (value != null) {
            delay(1_000)
            value = minutesLeft()
        }
    }
    val updatedAt = remember(live, clock) { live.observedAt?.let { observedTime(it, clock) } }
    Column(box.testTag(TestTags.NAVIGATION_BUS_ARRIVAL_LIVE).semantics(mergeDescendants = true) {}) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(NavigationCopy.NEXT_BUS, color = colors.inkMuted, style = MaterialTheme.typography.bodyMedium)
            Text(
                NavigationCopy.busArrival(minutes, live.stopsAway),
                color = if (colors.isDark) Color(0xFF86DAD5) else Color(0xFF006B67),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            Text(NavigationCopy.BUS_ARRIVAL_SOURCE, color = colors.inkMuted, style = MaterialTheme.typography.bodySmall)
            updatedAt?.let {
                Text(NavigationCopy.updatedAt(it), color = colors.inkMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Null where the server gave no time that can be read; the minutes are good without it. */
private fun observedTime(observedAt: String, clock: PlaceClock): String? =
    runCatching { Instant.parse(observedAt) }.getOrNull()?.let { clock.timeAt(it).format(CLOCK) }
