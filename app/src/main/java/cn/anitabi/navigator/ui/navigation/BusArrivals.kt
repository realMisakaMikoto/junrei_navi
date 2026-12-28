package cn.anitabi.navigator.ui.navigation

import android.os.SystemClock
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Modifier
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
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.planner.CLOCK
import java.time.Instant
import kotlinx.coroutines.delay

/**
 * In how many minutes the [bus] comes, where [live] tells, and the way to see it in AMap, which stays
 * for all other cases. The trip here goes on meanwhile.
 */
@Composable
internal fun BusArrivals(bus: TourLeg, live: LiveBusArrivalUi? = null, clock: PlaceClock = PlaceClock()) {
    if (live != null) LiveBusArrival(live, clock)
    else Text("暂无实时到站预测", Modifier.padding(top = Space.m), color = LocalAppColors.current.inkMuted,
        style = MaterialTheme.typography.bodyMedium)
    val context = LocalContext.current
    var hasFailed by remember(bus) { mutableStateOf(false) }
    OutlineButton(
        NavigationCopy.BUS_ARRIVALS,
        onClick = { hasFailed = !openInExternalMap(context, ExternalMapApp.AMAP, amapRideUrl(bus, context.packageName)) },
        modifier = Modifier.fillMaxWidth().padding(top = Space.s),
    )
    if (hasFailed) Notice(ExternalMapCopy.failed(ExternalMapApp.AMAP), warning = true)
}

/** No live region: it changes every half a minute, and TalkBack would talk over everything else. */
@Composable
private fun LiveBusArrival(live: LiveBusArrivalUi, clock: PlaceClock) {
    fun minutesLeft() = minutesUntilBus(live.secondsLeft(SystemClock.elapsedRealtime()))
    val minutes by produceState(minutesLeft(), live) {
        value = minutesLeft()
        while (value != null) {
            delay(1_000)
            value = minutesLeft()
        }
    }
    val updatedAt = remember(live, clock) { live.observedAt?.let { observedTime(it, clock) } }
    Column(
        Modifier.fillMaxWidth().padding(top = Space.m).testTag(TestTags.NAVIGATION_BUS_ARRIVAL_LIVE)
            .semantics(mergeDescendants = true) {},
    ) {
        Text(
            NavigationCopy.busArrival(minutes),
            color = LocalAppColors.current.ink,
            style = MaterialTheme.typography.titleMedium,
        )
        updatedAt?.let {
            Text(NavigationCopy.updatedAt(it), color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Null where the server gave no time that can be read; the minutes are good without it. */
private fun observedTime(observedAt: String, clock: PlaceClock): String? =
    runCatching { Instant.parse(observedAt) }.getOrNull()?.let { clock.timeAt(it).format(CLOCK) }
