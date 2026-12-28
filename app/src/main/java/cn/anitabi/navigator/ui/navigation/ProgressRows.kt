package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.navigation.RideProgress
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.planner.RailRow
import cn.anitabi.navigator.ui.planner.plainLine
import cn.anitabi.navigator.ui.planner.walkCursor

@Composable
internal fun WalkTimeline(legs: List<TourLeg>, current: NavigationRuntimeState?, modifier: Modifier = Modifier) {
    val meters = legs.sumOf { it.distanceMeters }
    val time = legs.sumOf { it.durationSeconds }
    val position = current?.routePosition
    val fraction = current?.let {
        if (position != null && position.lengthMeters > 0 && meters > 0) {
            (legs.first().distanceMeters / meters * (position.alongMeters / position.lengthMeters)).toFloat()
        } else 0f
    }
    val line = plainLine()
    RailRow(line, line, markDrop = 0.dp, modifier = modifier.heightIn(min = 58.dp)
        .walkCursor(fraction, stale = position == null || current.isLocationStale)) {
        val duration = if (time in 0.0..<60.0) "不到 1 分钟" else CommonCopy.travelTime(time)
        Text(
            "步行 " + CommonCopy.walkingDistance(meters) + " · " + duration,
            Modifier.padding(vertical = Space.l),
            color = LocalAppColors.current.ink,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
internal fun RideCorrection(
    ride: TransitLegDetails,
    progress: RideProgress,
    key: String,
    onConfirm: (String, Int) -> Unit,
) {
    var correction by remember(key) { mutableStateOf(false) }
    val total = progress.total
    Column(Modifier.padding(top = Space.s)) {
        Text(progress.label, Modifier.clearAndSetSemantics { contentDescription = progress.spokenPosition },
            color = LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyMedium)
        if (!progress.onBoard) {
            TextAction("我已上车", { onConfirm(key, 0) }, Modifier.fillMaxWidth())
        }
        if (total != null && total > 1) {
            TextAction("校正当前站", { correction = true }, Modifier.fillMaxWidth())
        }
    }
    if (correction && total != null) InkDialog(
        onDismissRequest = { correction = false },
        title = { Text("刚经过哪一站？") },
        confirmButton = { DialogAction("取消", { correction = false }) },
        textScrollsItself = true,
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(total) { index ->
                    val stop = if (index == 0) ride.departureStop ?: "上车站"
                    else if (ride.intermediateStops.size == total - 1) ride.intermediateStops[index - 1].name
                    else "已过 $index 站"
                    TextAction("$stop · 还剩 ${total - index} 站", {
                        correction = false
                        onConfirm(key, index)
                    }, Modifier.fillMaxWidth())
                }
            }
        },
    )
}
