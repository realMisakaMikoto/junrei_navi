package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cn.anitabi.navigator.AnitabiApplication
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.navigation.LineBadge
import cn.anitabi.navigator.ui.navigation.LinePaint
import cn.anitabi.navigator.ui.navigation.rideName
import cn.anitabi.navigator.ui.navigation.towards
import cn.anitabi.navigator.ui.theme.NumericTextStyle
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun TransitLegDetails.departures(extra: List<String> = emptyList()): List<ZonedDateTime> {
    val current = departureTime?.let { timeAtStopOrNull(it, departureTimeZone) }
    val later = (laterDepartures + extra).mapNotNull { timeAtStopOrNull(it, departureTimeZone) }
        .filter { current == null || it.isAfter(current) }
    return (listOfNotNull(current) + later).distinctBy { it.toInstant() }.sortedBy { it.toInstant() }
}

internal fun TransitLegDetails.canQueryDepartures(): Boolean =
    !line.isNullOrBlank() && !departureStop.isNullOrBlank() && !arrivalStop.isNullOrBlank()

/** An untimed bus can still be looked up. Its service hours refer to the first stop only. */
internal fun TransitLegDetails.boardDay(now: Instant, provider: MapProvider?): ZonedDateTime {
    val zone = departureTimeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: when (provider) {
        MapProvider.AMAP, MapProvider.BAIDU -> ZoneId.of("Asia/Shanghai")
        else -> ZoneId.systemDefault()
    }
    return departures().firstOrNull() ?: now.atZone(zone)
}

@Composable
internal fun DepartureLink(
    ride: TransitLegDetails,
    paint: LinePaint?,
    now: Instant,
    plan: TourPlan?,
    arrival: (@Composable () -> Unit)?,
) {
    if (ride.departures().isEmpty() && ride.hoursInWords() == null && !ride.canQueryDepartures() && arrival == null) return
    var open by rememberSaveable(ride.line, ride.departureStop, ride.arrivalStop) { mutableStateOf(false) }
    val c = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "查看发车时刻表") { open = true }
            .heightIn(min = Size.touch),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("发车时刻表", color = c.ink, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            ride.laterInWords(now)?.let { MutedLine(it) }
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = c.inkMuted)
    }
    if (open) {
        val close = { open = false }
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            DepartureBoard(ride, paint, now, plan, arrival, close)
        }
    }
}

@Composable
private fun DepartureBoard(
    ride: TransitLegDetails,
    paint: LinePaint?,
    now: Instant,
    plan: TourPlan?,
    arrival: (@Composable () -> Unit)?,
    close: () -> Unit,
) {
    val c = LocalAppColors.current
    val app = LocalContext.current.applicationContext as? AnitabiApplication
    val scope = rememberCoroutineScope()
    val index = plan?.legs?.indexOfFirst { it.transit == ride } ?: -1
    var extra by remember(ride) { mutableStateOf(emptyList<String>()) }
    var busy by remember(ride) { mutableStateOf(false) }
    var result by remember(ride) { mutableStateOf<String?>(null) }
    var requested by remember(ride) { mutableStateOf(emptySet<Boolean>()) }
    val departures = ride.departures(extra)
    val firstDay = remember(ride, plan?.mapProvider) { ride.boardDay(now, plan?.mapProvider) }
    val current = ride.departureTime?.let { timeAtStopOrNull(it, ride.departureTimeZone) }
    Column(Modifier.fillMaxSize().background(c.surface).safeDrawingPadding().padding(horizontal = Space.xl)) {
        Row(Modifier.fillMaxWidth().padding(vertical = Space.m), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("出发", style = MaterialTheme.typography.headlineSmall, color = c.ink)
                val caption = if (departures.isEmpty()) "车站当地时间" else "已知班次 · 车站当地时间"
                MutedLine(listOfNotNull(ride.departureStop, caption).joinToString("  "))
            }
            IconAction(Icons.Rounded.Close, CommonCopy.BACK, close)
        }
        LazyColumn(Modifier.weight(1f)) {
            if (arrival != null) item { arrival() }
            if (current == null) item {
                Column(Modifier.fillMaxWidth().padding(vertical = Space.m), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    LineBadge(ride.rideName(), paint)
                    ride.towards()?.let { MutedLine(it) }
                    ride.hoursInWords()?.let { MutedLine("始发站 · $it") }
                    if (departures.isEmpty()) MutedLine("暂未查到本站的具体发车时间")
                }
            }
            departures.groupBy { it.toLocalDate() }.forEach { (day, rows) ->
                item {
                    Text(CommonCopy.day(day, now.atZone(rows.first().zone).toLocalDate()),
                        Modifier.padding(vertical = Space.s), color = c.inkMuted, style = MaterialTheme.typography.labelLarge)
                }
                items(rows) { at ->
                    val selected = at == current
                    Row(Modifier.fillMaxWidth().padding(vertical = Space.l), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = Space.m), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                            LineBadge(ride.rideName(), paint)
                            ride.towards()?.let { MutedLine(it) }
                            MutedLine(when {
                                !selected -> "其他班次"
                                ride.cancelled -> "已取消"
                                ride.realtime -> "当前行程 · 实时预计"
                                else -> "当前行程 · 计划发车"
                            })
                        }
                        Text(CLOCK.format(at), color = if (selected && ride.cancelled) c.warning else c.ink,
                            style = MaterialTheme.typography.titleLarge.merge(NumericTextStyle))
                    }
                    HorizontalDivider(color = c.hairline)
                }
            }
            item {
                result?.let { MutedLine(it, Modifier.padding(vertical = Space.m)) }
                if (app != null && plan != null && index >= 0 && ride.canQueryDepartures()) {
                    val tomorrow = firstDay.toLocalDate().plusDays(1).atStartOfDay(firstDay.zone)
                    listOf(false, true).filterNot { it in requested }.forEach { nextDay ->
                        val label = if (nextDay) "查询次日班次" else "查询后续班次"
                        TextAction(label, {
                            busy = true
                            result = "正在查询…"
                            scope.launch {
                                try {
                                    val after = if (nextDay) tomorrow.toInstant() else {
                                        departures.lastOrNull { it.isBefore(tomorrow) }?.plusSeconds(1)?.toInstant() ?: now
                                    }
                                    val more = app.container.tourPlanner.departuresFrom(plan, index, after)
                                    extra = extra + more
                                    requested = requested + nextDay
                                    result = if (ride.departures(extra).size > departures.size) "已更新可查班次" else "没有查到更多同方向班次"
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    result = "暂时无法查询，请稍后重试"
                                } finally {
                                    busy = false
                                }
                            }
                        }, Modifier.fillMaxWidth(), enabled = !busy)
                    }
                }
            }
        }
    }
}
