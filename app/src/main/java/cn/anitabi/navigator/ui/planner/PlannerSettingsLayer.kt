package cn.anitabi.navigator.ui.planner

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.design.ChoiceRow
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.ToggleChip
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.modeLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

private val MODES = listOf(TravelMode.WALK, TravelMode.BIKE, TravelMode.DRIVE, TravelMode.TRANSIT)
private val STAY_OPTIONS = listOf(0, 15, 30, 45, 60)

/** Google limits transit queries to the past 7 days and the next 100 days. */
private const val TRANSIT_PAST_DAYS = 7L
private const val TRANSIT_FUTURE_DAYS = 100L

/** The settings card and its option layers. Choosing an option returns to the settings card. */
internal fun settingsLayers(
    state: PlannerUiState,
    layer: PlannerLayer,
    actions: PlannerActions,
    open: (PlannerLayer) -> Unit,
    back: () -> Unit,
): LayerSlots = when (layer) {
    PlannerLayer.SETTINGS -> LayerSlots(
        header = {
            SheetHeader(
                PlannerCopy.TITLE,
                subtitle = CommonCopy.points(state.selectedPoints.size),
                closeLabel = CommonCopy.CLOSE,
                onClose = actions.onBack,
            )
        },
        body = { SettingsBody(state, actions, open) },
        footer = { GenerateButton(state, actions.onGenerate) },
    )
    PlannerLayer.START -> optionLayer(PlannerCopy.START, back) { StartChoices(state, actions, back) }
    PlannerLayer.END -> optionLayer(PlannerCopy.END, back) { EndChoices(state, actions, back) }
    PlannerLayer.STAY -> optionLayer(PlannerCopy.STAY_QUESTION, back) { StayChoices(state, actions, back) }
    PlannerLayer.TIME -> optionLayer(PlannerCopy.TIME, back) { TimeChoices(state, actions, back) }
    PlannerLayer.PREFS -> optionLayer(PlannerCopy.PREFS, back) { PreferenceChoices(state, actions, back) }
}

private fun optionLayer(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) = LayerSlots(
    header = { SheetHeader(title, actions = { TextAction(CommonCopy.DONE, back) }) },
    body = { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), content = content) },
)

@Composable
private fun SettingsBody(state: PlannerUiState, actions: PlannerActions, open: (PlannerLayer) -> Unit) {
    val presentation = plannerTransitPresentation(state.mode)
    val zone = transitZone(state.transitZoneId)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag(TestTags.PLANNER_SETTINGS)) {
        Segmented(
            options = MODES.map(::modeLabel),
            selected = MODES.indexOf(state.mode),
            onSelect = { actions.onModeChange(MODES[it]) },
            enabled = !state.isLoading,
            optionTag = { TestTags.plannerMode(MODES[it].name) },
        )
        if (googleRouteBetaNotice(state.mode) != null) Notice(PlannerCopy.BETA)
        RowGroup(Modifier.padding(top = Space.m)) {
            SettingRow(PlannerCopy.START, { open(PlannerLayer.START) }, value = startLabel(state))
            SettingRow(PlannerCopy.END, { open(PlannerLayer.END) }, value = endLabel(state))
            if (state.mode == TravelMode.TRANSIT) {
                SettingRow(PlannerCopy.STAY, { open(PlannerLayer.STAY) }, value = PlannerCopy.stay(state.dwellMinutesInput.toIntOrNull() ?: 0))
            }
            if (presentation.showTransitSchedule) {
                val today = LocalDate.now(zone)
                SettingRow(
                    PlannerCopy.TIME,
                    { open(PlannerLayer.TIME) },
                    value = transitScheduleLabel(state.transitTimeMode, state.transitDate, state.transitTime, today),
                )
            }
            when {
                state.mode != TravelMode.TRANSIT ->
                    SettingRow(PlannerCopy.PREFS, { open(PlannerLayer.PREFS) }, value = objectiveLabel(state.objective))
                presentation.showTransitFilters -> SettingRow(
                    PlannerCopy.PREFS,
                    { open(PlannerLayer.PREFS) },
                    value = transitOptionsSummaryLabel(state.transitRoutingPreference, state.transitTravelModes),
                )
            }
        }
        // The card is below the fold of the half open sheet, where a failure would go unnoticed.
        val errorInView = remember { BringIntoViewRequester() }
        LaunchedEffect(state.errorMessage) { if (state.errorMessage != null) errorInView.bringIntoView() }
        PlannerRouteError(
            state,
            actions.onUseExternalMap,
            Modifier.bringIntoViewRequester(errorInView).padding(vertical = Space.m),
        )
    }
}

@Composable
private fun GenerateButton(state: PlannerUiState, onGenerate: () -> Unit) {
    val loading = state.isLoading
    InkButton(
        text = if (loading) loadingRouteLabel(state) else PlannerCopy.GENERATE,
        onClick = onGenerate,
        enabled = state.canGenerate,
        icon = Icons.Rounded.Route,
        modifier = Modifier.fillMaxWidth().semantics { if (loading) liveRegion = LiveRegionMode.Polite },
    )
}

/** The route error with its optional details sheet and the way out to a map app; nothing when there is no error. */
@Composable
internal fun PlannerRouteError(state: PlannerUiState, onUseExternalMap: () -> Unit, modifier: Modifier = Modifier) {
    val message = state.errorMessage ?: return
    var showDetails by remember(state.unavailableRouteSegment) { mutableStateOf(false) }
    PlannerErrorCard(
        message = message,
        unavailableRouteSegment = state.unavailableRouteSegment,
        onShowDetails = { showDetails = true },
        modifier = modifier,
        onUseExternalMap = onUseExternalMap.takeIf { state.externalMapPlan != null },
    )
    val segment = state.unavailableRouteSegment
    if (showDetails && segment != null) {
        UnavailableRouteDetailsSheet(segment = segment, onDismiss = { showDetails = false })
    }
}

@Composable
private fun StartChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val enabled = !state.isLoading
    ChoiceRow(PlannerCopy.START_CURRENT, state.useCurrentLocation, { actions.onUseCurrentLocation(); back() }, enabled = enabled)
    state.selectedPoints.forEach { point ->
        ChoiceRow(
            point.name,
            selected = !state.useCurrentLocation && state.startPointId == point.id,
            onClick = { actions.onStartChange(point.id); back() },
            enabled = enabled,
        )
    }
}

@Composable
private fun EndChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val enabled = !state.isLoading
    ChoiceRow(PlannerCopy.END_FREE, state.endPolicy == EndPolicy.OPEN, { actions.onEndPolicyChange(EndPolicy.OPEN); back() }, enabled = enabled)
    ChoiceRow(
        PlannerCopy.END_BACK,
        state.endPolicy == EndPolicy.RETURN_TO_START,
        { actions.onEndPolicyChange(EndPolicy.RETURN_TO_START); back() },
        enabled = enabled,
    )
    SectionTitle(PlannerCopy.END_AT)
    state.selectedPoints.filterNot { it.id == state.startPointId }.forEach { point ->
        ChoiceRow(
            point.name,
            selected = state.endPolicy == EndPolicy.FIXED && state.fixedEndPointId == point.id,
            onClick = {
                actions.onEndPolicyChange(EndPolicy.FIXED)
                actions.onFixedEndChange(point.id)
                back()
            },
            enabled = enabled,
        )
    }
}

@Composable
private fun StayChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val current = state.dwellMinutesInput.toIntOrNull()
    (STAY_OPTIONS + listOfNotNull(current)).distinct().sorted().forEach { minutes ->
        ChoiceRow(
            PlannerCopy.stay(minutes),
            selected = current == minutes,
            onClick = { actions.onDwellChange(minutes.toString()); back() },
            enabled = !state.isLoading,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val context = LocalContext.current
    val zone = transitZone(state.transitZoneId)
    val enabled = !state.isLoading
    val amapTransit = state.transitProvider == MapProvider.AMAP
    var pendingMode by remember { mutableStateOf<TransitTimeMode?>(null) }
    var pendingDate by remember { mutableStateOf(state.transitDate) }
    var showTime by remember { mutableStateOf(false) }

    fun pick(mode: TransitTimeMode) {
        val now = LocalDateTime.now(zone).withSecond(0).withNano(0)
        if (mode == TransitTimeMode.NOW) {
            actions.onTransitScheduleChange(TransitTimeMode.NOW, now.toLocalDate(), now.toLocalTime())
            back()
        } else {
            pendingDate = if (state.transitTimeMode == TransitTimeMode.NOW) now.toLocalDate() else state.transitDate
            pendingMode = mode
        }
    }

    ChoiceRow(PlannerCopy.NOW, state.transitTimeMode == TransitTimeMode.NOW, { pick(TransitTimeMode.NOW) }, enabled = enabled)
    ChoiceRow(PlannerCopy.DEPART_AT, state.transitTimeMode == TransitTimeMode.DEPART_AT, { pick(TransitTimeMode.DEPART_AT) }, enabled = enabled)
    ChoiceRow(
        PlannerCopy.ARRIVE_BY,
        state.transitTimeMode == TransitTimeMode.ARRIVE_BY,
        { pick(TransitTimeMode.ARRIVE_BY) },
        subtitle = if (amapTransit) PlannerCopy.ARRIVE_BY_UNAVAILABLE else null,
        enabled = enabled && !amapTransit,
    )

    val mode = pendingMode ?: return
    if (!showTime) {
        val today = LocalDate.now(zone)
        val dates = remember(today) { transitSelectableDates(today) }
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = pendingDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = dates,
        )
        DatePickerDialog(
            onDismissRequest = { pendingMode = null },
            confirmButton = {
                DialogAction(
                    PlannerCopy.NEXT,
                    onClick = {
                        pendingDate = Instant.ofEpochMilli(requireNotNull(dateState.selectedDateMillis)).atZone(ZoneOffset.UTC).toLocalDate()
                        showTime = true
                    },
                    enabled = dateState.selectedDateMillis != null,
                    primary = true,
                )
            },
            dismissButton = { DialogAction(CommonCopy.CANCEL, { pendingMode = null }) },
            shape = Shapes.dialog,
        ) { DatePicker(state = dateState) }
    } else {
        val initial = if (state.transitTimeMode == TransitTimeMode.NOW) LocalTime.now(zone) else state.transitTime
        val timeState = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(context))
        val close = { showTime = false; pendingMode = null }
        InkDialog(
            onDismissRequest = close,
            title = { Text(if (mode == TransitTimeMode.ARRIVE_BY) PlannerCopy.ARRIVE_BY else PlannerCopy.DEPART_AT) },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                DialogAction(
                    PlannerCopy.CONFIRM,
                    onClick = {
                        actions.onTransitScheduleChange(mode, pendingDate, LocalTime.of(timeState.hour, timeState.minute))
                        close()
                        back()
                    },
                    primary = true,
                )
            },
            dismissButton = { DialogAction(CommonCopy.CANCEL, close) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreferenceChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val enabled = !state.isLoading
    if (state.mode != TravelMode.TRANSIT) {
        RouteObjective.entries.forEach { objective ->
            ChoiceRow(
                objectiveLabel(objective),
                selected = state.objective == objective,
                onClick = { actions.onObjectiveChange(objective); back() },
                enabled = enabled,
            )
        }
        return
    }
    listOf(TransitRoutingPreference.RECOMMENDED, TransitRoutingPreference.FEWER_TRANSFERS, TransitRoutingPreference.LESS_WALKING)
        .forEach { preference ->
            ChoiceRow(
                transitPreferenceLabel(preference),
                selected = state.transitRoutingPreference == preference,
                onClick = { actions.onTransitPreferenceChange(preference) },
                enabled = enabled,
            )
        }
    val amapTransit = state.transitProvider == MapProvider.AMAP
    val chosen = selectedTransitTravelModes(state.transitTravelModes)
    SectionTitle(PlannerCopy.TRANSIT_MODES)
    if (amapTransit) Notice(PlannerCopy.TRANSIT_MODES_FIXED)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        allTransitTravelModes.forEach { mode ->
            val on = mode in chosen
            ToggleChip(
                transitTravelModeLabel(mode),
                selected = on,
                onToggle = { actions.onTransitTravelModeToggle(mode) },
                // At least one kind of vehicle stays chosen, so the last one cannot be switched off.
                enabled = enabled && !amapTransit && (!on || chosen.size > 1),
            )
        }
    }
}

private fun startLabel(state: PlannerUiState): String = when {
    state.useCurrentLocation -> PlannerCopy.START_CURRENT
    else -> state.selectedPoints.firstOrNull { it.id == state.startPointId }?.name ?: PlannerCopy.START_AUTO
}

private fun endLabel(state: PlannerUiState): String = when (state.endPolicy) {
    EndPolicy.OPEN -> PlannerCopy.END_FREE
    EndPolicy.RETURN_TO_START -> PlannerCopy.END_BACK
    EndPolicy.FIXED -> state.selectedPoints.firstOrNull { it.id == state.fixedEndPointId }?.name ?: PlannerCopy.END_AT
}

internal fun objectiveLabel(objective: RouteObjective): String = when (objective) {
    RouteObjective.FASTEST -> PlannerCopy.FASTEST
    RouteObjective.SHORTEST -> PlannerCopy.SHORTEST
}

private fun transitZone(id: String): ZoneId = runCatching { ZoneId.of(id) }.getOrDefault(ZoneOffset.UTC)

@OptIn(ExperimentalMaterial3Api::class)
private fun transitSelectableDates(today: LocalDate): SelectableDates {
    val first = today.minusDays(TRANSIT_PAST_DAYS)
    val last = today.plusDays(TRANSIT_FUTURE_DAYS)
    val firstMillis = first.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val lastMillis = last.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    return object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis in firstMillis..lastMillis
        override fun isSelectableYear(year: Int): Boolean = year in first.year..last.year
    }
}
