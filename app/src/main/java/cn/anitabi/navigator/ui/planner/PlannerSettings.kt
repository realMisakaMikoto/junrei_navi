package cn.anitabi.navigator.ui.planner

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.navigation.GoogleMapsTransitLauncher
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TransitTravelMode
import cn.anitabi.navigator.core.model.TravelMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

internal enum class PlannerWidthClass {
    Compact,
    Medium,
    Expanded,
}

internal fun plannerWidthClass(width: Dp): PlannerWidthClass = when {
    width < 600.dp -> PlannerWidthClass.Compact
    width < 840.dp -> PlannerWidthClass.Medium
    else -> PlannerWidthClass.Expanded
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlannerSettingsScreen(
    state: PlannerUiState,
    onBack: () -> Unit,
    onModeChange: (TravelMode) -> Unit,
    onObjectiveChange: (RouteObjective) -> Unit,
    onEndPolicyChange: (EndPolicy) -> Unit,
    onStartChange: (String) -> Unit,
    onUseCurrentLocation: () -> Unit,
    onFixedEndChange: (String) -> Unit,
    onTransitScheduleChange: (TransitTimeMode, LocalDate, LocalTime) -> Unit,
    onTransitPreferenceChange: (TransitRoutingPreference) -> Unit,
    onTransitTravelModeToggle: (TransitTravelMode) -> Unit,
    onDwellChange: (String) -> Unit,
    onGenerate: () -> Unit,
    onUseAmapExternalFallback: () -> Unit = {},
    onOpenGoogleMaps: ((UnavailableRouteSegment) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val googleMapsLauncher = remember(context) { GoogleMapsTransitLauncher(context) }
    var googleMapsLaunchFailed by remember(state.unavailableRouteSegment) { mutableStateOf(false) }
    val openGoogleMaps = onOpenGoogleMaps ?: { segment: UnavailableRouteSegment ->
        googleMapsLauncher.launch(segment.origin.coordinate, segment.destination.coordinate)
    }
    val zoneId = remember(state.transitZoneId) {
        runCatching { ZoneId.of(state.transitZoneId) }.getOrDefault(ZoneOffset.UTC)
    }
    val now = LocalDateTime.now(zoneId)
    val today = now.toLocalDate()
    val selectableTransitDates = remember(today) {
        val firstDate = today.minusDays(7)
        val firstDateMillis = firstDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val lastDateMillis = today.plusDays(100).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                utcTimeMillis in firstDateMillis..lastDateMillis

            override fun isSelectableYear(year: Int): Boolean = year in firstDate.year..today.plusDays(100).year
        }
    }
    var showScheduleSheet by remember { mutableStateOf(false) }
    var showTransitOptionsSheet by remember { mutableStateOf(false) }
    var showStartPointSheet by remember { mutableStateOf(false) }
    var showEndPointSheet by remember { mutableStateOf(false) }
    var showUnavailableRouteDetails by remember(state.unavailableRouteSegment) { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var pendingTimeMode by remember { mutableStateOf(TransitTimeMode.DEPART_AT) }
    var pendingDate by remember(state.transitDate) { mutableStateOf(state.transitDate) }
    var pendingTime by remember(state.transitTime) { mutableStateOf(state.transitTime) }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize().testTag("planner-settings-screen"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            PlannerTopBar(title = "编排一日路线", onBack = onBack)
            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val widthClass = plannerWidthClass(maxWidth)
                val useTwoPane = widthClass != PlannerWidthClass.Compact || maxWidth > maxHeight
                if (useTwoPane) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(
                                horizontal = if (widthClass == PlannerWidthClass.Expanded) 32.dp else 20.dp,
                                vertical = 20.dp,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(
                            if (widthClass == PlannerWidthClass.Expanded) 28.dp else 20.dp,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            PlannerCoreSettings(
                                state = state,
                                onModeChange = onModeChange,
                                onUseCurrentLocation = onUseCurrentLocation,
                                onChooseStartPoint = { showStartPointSheet = true },
                                onEndPolicyChange = onEndPolicyChange,
                                onChooseEndPoint = { showEndPointSheet = true },
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 520.dp)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            PlannerRouteOptions(
                                state = state,
                                today = today,
                                zoneId = zoneId,
                                onObjectiveChange = onObjectiveChange,
                                onShowSchedule = { showScheduleSheet = true },
                                onShowTransitOptions = { showTransitOptionsSheet = true },
                                onDwellChange = onDwellChange,
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        PlannerCoreSettings(
                            state = state,
                            onModeChange = onModeChange,
                            onUseCurrentLocation = onUseCurrentLocation,
                            onChooseStartPoint = { showStartPointSheet = true },
                            onEndPolicyChange = onEndPolicyChange,
                            onChooseEndPoint = { showEndPointSheet = true },
                        )
                        PlannerRouteOptions(
                            state = state,
                            today = today,
                            zoneId = zoneId,
                            onObjectiveChange = onObjectiveChange,
                            onShowSchedule = { showScheduleSheet = true },
                            onShowTransitOptions = { showTransitOptionsSheet = true },
                            onDwellChange = onDwellChange,
                        )
                    }
                }
            }
            state.errorMessage?.let {
                PlannerErrorCard(
                    message = it,
                    unavailableRouteSegment = state.unavailableRouteSegment,
                    onShowDetails = { showUnavailableRouteDetails = true },
                    showAmapExternalFallback = state.amapExternalFallbackAvailable,
                    onUseAmapExternalFallback = onUseAmapExternalFallback,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            PlannerBottomAction(
                onClick = onGenerate,
                enabled = state.canGenerate,
                label = if (state.isLoading) loadingRouteLabel(state) else "生成路线",
                isLoading = state.isLoading,
                icon = Icons.Rounded.Route,
            )
        }
    }

    if (showStartPointSheet) {
        PointPickerSheet(
            title = "选择起点",
            points = state.selectedPoints,
            selectedId = if (state.useCurrentLocation) null else state.startPointId,
            onDismiss = { showStartPointSheet = false },
            onSelect = { pointId ->
                onStartChange(pointId)
                showStartPointSheet = false
            },
        )
    }

    if (showEndPointSheet) {
        PointPickerSheet(
            title = "选择终点",
            points = state.selectedPoints.filterNot { it.id == state.startPointId },
            selectedId = state.fixedEndPointId,
            onDismiss = { showEndPointSheet = false },
            onSelect = { pointId ->
                onFixedEndChange(pointId)
                showEndPointSheet = false
            },
        )
    }

    if (showScheduleSheet) {
        val amapTransit = state.transitExecutionStrategy == TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND
        ModalBottomSheet(onDismissRequest = { showScheduleSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("选择公交时间", style = MaterialTheme.typography.titleLarge)
                Text(
                    "查询会按每个巡礼点的到达时间和停留时间继续衔接。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                TransitSheetChoice(
                    title = "现在出发",
                    subtitle = "查询时使用当前时间",
                    selected = state.transitTimeMode == TransitTimeMode.NOW,
                    onClick = {
                        val current = LocalDateTime.now(zoneId).withSecond(0).withNano(0)
                        onTransitScheduleChange(TransitTimeMode.NOW, current.toLocalDate(), current.toLocalTime())
                        showScheduleSheet = false
                    },
                )
                TransitSheetChoice(
                    title = "选择出发时间",
                    subtitle = "从指定日期和时间开始行程",
                    selected = state.transitTimeMode == TransitTimeMode.DEPART_AT,
                    onClick = {
                        val current = LocalDateTime.now(zoneId).withSecond(0).withNano(0)
                        pendingTimeMode = TransitTimeMode.DEPART_AT
                        pendingDate = if (state.transitTimeMode == TransitTimeMode.NOW) current.toLocalDate() else state.transitDate
                        pendingTime = if (state.transitTimeMode == TransitTimeMode.NOW) current.toLocalTime() else state.transitTime
                        showScheduleSheet = false
                        showDatePicker = true
                    },
                )
                TransitSheetChoice(
                    title = "选择到达时间",
                    subtitle = if (amapTransit) "高德公交暂不支持按到达时间查询" else "寻找在指定时间前到达的行程",
                    selected = state.transitTimeMode == TransitTimeMode.ARRIVE_BY,
                    enabled = !amapTransit,
                    onClick = {
                        val current = LocalDateTime.now(zoneId).withSecond(0).withNano(0)
                        pendingTimeMode = TransitTimeMode.ARRIVE_BY
                        pendingDate = if (state.transitTimeMode == TransitTimeMode.NOW) current.toLocalDate() else state.transitDate
                        pendingTime = if (state.transitTimeMode == TransitTimeMode.NOW) current.toLocalTime() else state.transitTime
                        showScheduleSheet = false
                        showDatePicker = true
                    },
                )
            }
        }
    }

    if (showTransitOptionsSheet) {
        val amapTransit = state.transitExecutionStrategy == TransitExecutionStrategy.EXTERNAL_AMAP_MAINLAND
        val selectedTravelModes = selectedTransitTravelModes(state.transitTravelModes)
        ModalBottomSheet(onDismissRequest = { showTransitOptionsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("公交选项", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (amapTransit) {
                        "高德公交支持少步行和少换乘偏好，但暂不支持按交通方式筛选。"
                    } else {
                        "路线服务会尽量遵循这些偏好，必要时仍可能返回其他交通方式。"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "交通方式（可多选）",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    allTransitTravelModes.forEach { mode ->
                        val selected = mode in selectedTravelModes
                        FilterChip(
                            selected = selected,
                            onClick = { onTransitTravelModeToggle(mode) },
                            enabled = !amapTransit && !state.isLoading && (!selected || selectedTravelModes.size > 1),
                            label = { Text(transitTravelModeLabel(mode)) },
                            leadingIcon = if (selected) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                            } else {
                                null
                            },
                        )
                    }
                }
                Text(
                    "至少保留一种交通方式。四项全选等同于不限制。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "路线偏好",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 6.dp),
                )
                TransitPreferenceSheetChoice(
                    preference = TransitRoutingPreference.RECOMMENDED,
                    subtitle = "综合时间、步行和换乘",
                    selected = state.transitRoutingPreference == TransitRoutingPreference.RECOMMENDED,
                    onSelect = onTransitPreferenceChange,
                )
                TransitPreferenceSheetChoice(
                    preference = TransitRoutingPreference.LESS_WALKING,
                    subtitle = "优先减少步行接驳",
                    selected = state.transitRoutingPreference == TransitRoutingPreference.LESS_WALKING,
                    onSelect = onTransitPreferenceChange,
                )
                TransitPreferenceSheetChoice(
                    preference = TransitRoutingPreference.FEWER_TRANSFERS,
                    subtitle = "优先减少换乘次数",
                    selected = state.transitRoutingPreference == TransitRoutingPreference.FEWER_TRANSFERS,
                    onSelect = onTransitPreferenceChange,
                )
                Button(
                    onClick = { showTransitOptionsSheet = false },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                    Text("完成")
                }
            }
        }
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = pendingDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = selectableTransitDates,
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    enabled = datePickerState.selectedDateMillis != null,
                    onClick = {
                        pendingDate = Instant.ofEpochMilli(requireNotNull(datePickerState.selectedDateMillis))
                            .atZone(ZoneOffset.UTC)
                            .toLocalDate()
                        showDatePicker = false
                        showTimePicker = true
                    },
                ) {
                    Text("下一步")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showTimePicker) {
        val timePickerState = rememberTimePickerState(
            initialHour = pendingTime.hour,
            initialMinute = pendingTime.minute,
            is24Hour = DateFormat.is24HourFormat(context),
        )
        AlertDialog(
            onDismissRequest = { showTimePicker = false },
            title = { Text(if (pendingTimeMode == TransitTimeMode.ARRIVE_BY) "选择到达时间" else "选择出发时间") },
            text = { TimePicker(state = timePickerState) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingTime = LocalTime.of(timePickerState.hour, timePickerState.minute)
                        onTransitScheduleChange(pendingTimeMode, pendingDate, pendingTime)
                        showTimePicker = false
                    },
                ) {
                    Text("确定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = false }) { Text("取消") }
            },
        )
    }

    if (showUnavailableRouteDetails) {
        state.unavailableRouteSegment?.let { segment ->
            UnavailableRouteDetailsSheet(
                segment = segment,
                onDismiss = { showUnavailableRouteDetails = false },
                googleMapsLaunchFailed = googleMapsLaunchFailed,
                onOpenGoogleMaps = {
                    googleMapsLaunchFailed = !openGoogleMaps(segment)
                },
            )
        }
    }
}

@Composable
internal fun PlannerCoreSettings(
    state: PlannerUiState,
    onModeChange: (TravelMode) -> Unit,
    onUseCurrentLocation: () -> Unit,
    onChooseStartPoint: () -> Unit,
    onEndPolicyChange: (EndPolicy) -> Unit,
    onChooseEndPoint: () -> Unit,
) {
    val selectedStart = state.selectedPoints.firstOrNull { it.id == state.startPointId }
    val selectedEnd = state.selectedPoints.firstOrNull { it.id == state.fixedEndPointId }
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        SettingsSection(
            title = "出行方式",
            subtitle = "选择整段巡礼主要使用的交通方式",
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeChip(
                        mode = TravelMode.DRIVE,
                        selected = state.mode,
                        label = "驾车",
                        onSelect = onModeChange,
                        enabled = !state.isLoading,
                        modifier = Modifier.weight(1f),
                    )
                    ModeChip(
                        mode = TravelMode.BIKE,
                        selected = state.mode,
                        label = "骑行",
                        onSelect = onModeChange,
                        enabled = !state.isLoading,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModeChip(
                        mode = TravelMode.WALK,
                        selected = state.mode,
                        label = "步行",
                        onSelect = onModeChange,
                        enabled = !state.isLoading,
                        modifier = Modifier.weight(1f),
                    )
                    ModeChip(
                        mode = TravelMode.TRANSIT,
                        selected = state.mode,
                        label = "公交",
                        onSelect = onModeChange,
                        enabled = !state.isLoading,
                        modifier = Modifier.weight(1f),
                    )
                }
                googleRouteBetaNotice(state.mode)?.let { notice ->
                    Text(
                        notice,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        SettingsSection(
            title = "起点",
            subtitle = "从当前位置，或一个已选巡礼点出发",
        ) {
            SettingsSelectionRow(
                title = "当前位置",
                subtitle = "开始时使用设备位置",
                selected = state.useCurrentLocation,
                enabled = !state.isLoading,
                onClick = onUseCurrentLocation,
                leadingIcon = Icons.Rounded.LocationOn,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PointSelectionRow(
                title = selectedStart?.name ?: "选择巡礼点",
                subtitle = if (selectedStart == null) "从已选点中选择" else "从这个巡礼点出发",
                selected = !state.useCurrentLocation && selectedStart != null,
                enabled = !state.isLoading,
                onClick = onChooseStartPoint,
            )
        }

        SettingsSection(
            title = "终点",
            subtitle = "决定完成最后一个巡礼点后的去向",
        ) {
            SettingsSelectionRow(
                title = "自由结束",
                subtitle = "在最后一个巡礼点结束",
                selected = state.endPolicy == EndPolicy.OPEN,
                enabled = !state.isLoading,
                onClick = { onEndPolicyChange(EndPolicy.OPEN) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSelectionRow(
                title = "指定终点",
                subtitle = "选择一个巡礼点作为终点",
                selected = state.endPolicy == EndPolicy.FIXED,
                enabled = !state.isLoading,
                onClick = { onEndPolicyChange(EndPolicy.FIXED) },
            )
            if (state.endPolicy == EndPolicy.FIXED) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                PointSelectionRow(
                    title = selectedEnd?.name ?: "选择终点",
                    subtitle = if (selectedEnd == null) "从可用巡礼点中选择" else "当前指定终点",
                    selected = selectedEnd != null,
                    enabled = !state.isLoading,
                    onClick = onChooseEndPoint,
                    inset = true,
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsSelectionRow(
                title = "返回起点",
                subtitle = "完成后回到出发位置",
                selected = state.endPolicy == EndPolicy.RETURN_TO_START,
                enabled = !state.isLoading,
                onClick = { onEndPolicyChange(EndPolicy.RETURN_TO_START) },
            )
        }
    }
}
