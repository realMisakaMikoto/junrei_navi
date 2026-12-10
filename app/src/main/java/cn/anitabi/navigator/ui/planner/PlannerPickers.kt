package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PointPickerSheet(
    title: String,
    points: List<PilgrimagePoint>,
    selectedId: String?,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filteredPoints = remember(points, query) {
        val normalizedQuery = query.trim()
        if (normalizedQuery.isEmpty()) points
        else points.filter { it.name.contains(normalizedQuery, ignoreCase = true) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "共 ${points.size} 个已选巡礼点",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 2.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 14.dp, bottom = 8.dp),
                placeholder = { Text("搜索巡礼点") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (query.isNotEmpty()) {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "清除搜索")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
            )
            if (filteredPoints.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("没有匹配的巡礼点", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    items(filteredPoints, key = PilgrimagePoint::id) { point ->
                        SettingsSelectionRow(
                            title = point.name,
                            subtitle = "%.5f, %.5f".format(
                                point.coordinate.latitude,
                                point.coordinate.longitude,
                            ),
                            selected = point.id == selectedId,
                            enabled = true,
                            onClick = { onSelect(point.id) },
                            leadingIcon = Icons.Rounded.Place,
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TransitSettingRow(
    icon: ImageVector,
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        color = Color.Transparent,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            ) {
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                Text(
                    value,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Icon(
                Icons.Rounded.ArrowDropDown,
                contentDescription = "展开$label",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun TransitSheetChoice(
    title: String,
    subtitle: String,
    selected: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.surface,
        ),
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            if (selected) {
                Icon(Icons.Rounded.Check, contentDescription = "已选择", tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun TransitPreferenceSheetChoice(
    preference: TransitRoutingPreference,
    subtitle: String,
    selected: Boolean,
    onSelect: (TransitRoutingPreference) -> Unit,
) {
    TransitSheetChoice(
        title = transitPreferenceLabel(preference),
        subtitle = subtitle,
        selected = selected,
        onClick = { onSelect(preference) },
    )
}

internal fun transitScheduleLabel(
    mode: TransitTimeMode,
    date: LocalDate,
    time: LocalTime,
    today: LocalDate,
): String {
    if (mode == TransitTimeMode.NOW) return "现在出发"
    val dateLabel = when {
        date == today -> "今天"
        date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
        else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
    }
    val timeLabel = time.format(DateTimeFormatter.ofPattern("HH:mm"))
    val action = if (mode == TransitTimeMode.ARRIVE_BY) "前到达" else "出发"
    return "$dateLabel $timeLabel $action"
}

internal fun transitPreferenceLabel(preference: TransitRoutingPreference): String = when (preference) {
    TransitRoutingPreference.RECOMMENDED -> "最佳路线"
    TransitRoutingPreference.LESS_WALKING -> "少步行"
    TransitRoutingPreference.FEWER_TRANSFERS -> "少换乘"
}

internal fun transitTravelModeLabel(mode: TransitTravelMode): String = when (mode) {
    TransitTravelMode.BUS -> "公交"
    TransitTravelMode.SUBWAY -> "地铁"
    TransitTravelMode.TRAIN -> "火车"
    TransitTravelMode.LIGHT_RAIL -> "轻轨"
}

internal fun transitTravelModesLabel(storedModes: Set<TransitTravelMode>): String {
    if (storedModes.isEmpty()) return "全部方式"
    return allTransitTravelModes
        .filter(storedModes::contains)
        .joinToString("、", transform = ::transitTravelModeLabel)
}

internal fun transitOptionsSummaryLabel(
    preference: TransitRoutingPreference,
    storedModes: Set<TransitTravelMode>,
): String = "${transitPreferenceLabel(preference)} · ${transitTravelModesLabel(storedModes)}"

internal fun loadingRouteLabel(state: PlannerUiState): String {
    if (state.transitExecutionStrategy == TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN) {
        return "正在生成分段行程"
    }
    if (state.mode != TravelMode.TRANSIT || state.totalTransitSegments <= 0) return "正在生成路线"
    val completed = state.plannedTransitSegments.coerceIn(0, state.totalTransitSegments)
    return if (completed < state.totalTransitSegments) {
        "正在查询第 ${completed + 1}/${state.totalTransitSegments} 段"
    } else {
        "正在整理完整路线"
    }
}
