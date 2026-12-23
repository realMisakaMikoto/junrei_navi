package cn.anitabi.navigator.ui.planner

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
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
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TransitRoutingPreference
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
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
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.Thumb
import cn.anitabi.navigator.ui.home.layers.modeLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

private val MODES = listOf(TravelMode.WALK, TravelMode.BIKE, TravelMode.DRIVE, TravelMode.TRANSIT)
private val STAY_OPTIONS = listOf(0, 15, 30, 45, 60)

/** The settings card and its option layers. Choosing an option returns to the settings card. */
internal fun settingsLayers(
    state: PlannerUiState,
    layer: PlannerLayer,
    actions: PlannerActions,
    place: SettingsPlace,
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
        body = { SettingsBody(state, actions, place) { option -> place.leave(); open(option) } },
        footer = { GenerateAction(state, actions) },
    )
    PlannerLayer.START -> optionList(PlannerCopy.START, back) { startChoices(state, actions, back) }
    PlannerLayer.END -> optionList(PlannerCopy.END, back) { endChoices(state, actions, back) }
    PlannerLayer.ORDER -> LayerSlots(
        header = { OptionHeader(PlannerCopy.ORDER, back) },
        body = { OrderChoices(state, actions, back) },
    )
    PlannerLayer.STAY -> optionLayer(PlannerCopy.STAY_QUESTION, back) { StayChoices(state, actions, back) }
    PlannerLayer.TIME -> optionLayer(PlannerCopy.TIME, back) { TimeChoices(state, actions, back) }
    PlannerLayer.PREFS -> optionLayer(PlannerCopy.PREFS, back) { PreferenceChoices(state, actions, back) }
}

private fun optionLayer(title: String, back: () -> Unit, content: @Composable ColumnScope.() -> Unit) = LayerSlots(
    header = { OptionHeader(title, back) },
    body = { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), content = content) },
)

/** Options with a row for every place. There may be hundreds, so only those in view are built and load their picture. */
private fun optionList(title: String, back: () -> Unit, content: LazyListScope.() -> Unit) = LayerSlots(
    header = { OptionHeader(title, back) },
    body = { LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Space.m), content = content) },
)

@Composable
private fun OptionHeader(title: String, back: () -> Unit) = SheetHeader(title, actions = { TextAction(CommonCopy.DONE, back) })

@Composable
private fun SettingsBody(state: PlannerUiState, actions: PlannerActions, place: SettingsPlace, open: (PlannerLayer) -> Unit) {
    val presentation = plannerTransitPresentation(state.mode)
    val zone = transitZone(state.transitZoneId)
    LaunchedEffect(place) { place.comeBack() }
    ScrollToError(state) { place.scroll.animateScrollTo(0) }
    Column(Modifier.fillMaxSize().verticalScroll(place.scroll).testTag(TestTags.PLANNER_SETTINGS)) {
        PlannerRouteError(state, actions.onUseExternalMap, actions.onOpenSettings, Modifier.padding(bottom = Space.m))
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
            // The app puts the places in order by itself, so this row appears once the user has done it.
            if (state.manualOrderRequested && state.selectedPoints.size > 1) {
                SettingRow(PlannerCopy.ORDER, { open(PlannerLayer.ORDER) }, value = PlannerCopy.ORDER_MINE)
            }
            // However the user travels, the guidance goes on by itself once this time is over.
            SettingRow(PlannerCopy.STAY, { open(PlannerLayer.STAY) }, value = PlannerCopy.stay(state.dwellMinutesInput.toIntOrNull() ?: 0))
            if (presentation.showTransitSchedule) {
                val now = LocalDateTime.now(zone)
                SettingRow(
                    PlannerCopy.TIME,
                    { open(PlannerLayer.TIME) },
                    value = transitScheduleLabel(state.transitTimeMode, state.transitDate, state.transitTime, now),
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
    }
}

@Composable
private fun GenerateAction(state: PlannerUiState, actions: PlannerActions) {
    if (state.isLoading) {
        PlanningInProgress(loadingRouteLabel(state), actions.onCancel)
    } else {
        InkButton(PlannerCopy.GENERATE, actions.onGenerate, Modifier.fillMaxWidth(), enabled = state.canGenerate, icon = Icons.Rounded.Route)
    }
}

private fun LazyListScope.startChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val enabled = !state.isLoading
    item(key = "start:here") {
        ChoiceRow(PlannerCopy.START_CURRENT, state.startsHere, { actions.onUseCurrentLocation(); back() }, enabled = enabled)
    }
    // A single place is where the trip goes, so it cannot begin there.
    if (state.selectedPoints.size == 1) return
    placeChoices(state.selectedPoints, state.startPointId.takeIf { !state.startsHere }, enabled) { actions.onStartChange(it); back() }
}

/** The places to choose one from, each with its picture and work: two can carry the same name. */
private fun LazyListScope.placeChoices(places: List<PilgrimagePoint>, chosenId: String?, enabled: Boolean, onChoose: (String) -> Unit) =
    items(places, key = PilgrimagePoint::id) { point ->
        val place = placeNameOf(point.name)
        ChoiceRow(
            place.name,
            selected = point.id == chosenId,
            onClick = { onChoose(point.id) },
            modifier = rowMotion(),
            subtitle = place.work,
            enabled = enabled,
            leading = { Thumb(point.imageUrl) },
        )
    }

/** Who puts the places in order. The user's own order is shown right here, where it can also be changed. */
@Composable
private fun OrderChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val list = rememberLazyListState()
    val order = rememberStopOrder(state, list, actions.onMove)
    val enabled = !state.isLoading
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = Space.m)) {
        item(key = "order:mine") { ChoiceRow(PlannerCopy.ORDER_MINE, state.manualOrderRequested, back, enabled = enabled) }
        item(key = "order:auto") {
            ChoiceRow(PlannerCopy.ORDER_AUTO, !state.manualOrderRequested, { actions.onAutomaticOrder(); back() }, enabled = enabled)
        }
        if (state.manualOrderRequested && state.draftOrder.size > 1) {
            item(key = "order:title") { SectionTitle(PreviewCopy.ORDER) }
            stopOrder(state, order)
        }
    }
}

private fun LazyListScope.endChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val enabled = !state.isLoading
    val ends = listOf(PlannerCopy.END_FREE to EndPolicy.OPEN, PlannerCopy.END_BACK to EndPolicy.RETURN_TO_START)
    items(ends, key = { (_, policy) -> "end:$policy" }) { (label, policy) ->
        ChoiceRow(label, state.endPolicy == policy, { actions.onEndPolicyChange(policy); back() }, enabled = enabled)
    }
    if (state.selectedPoints.size == 1) return
    item(key = "end:title") { SectionTitle(PlannerCopy.END_AT) }
    val places = state.selectedPoints.filterNot { it.id == state.startPointId }
    placeChoices(places, state.fixedEndPointId.takeIf { state.endPolicy == EndPolicy.FIXED }, enabled) { actions.onFixedEndChange(it); back() }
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

    if (isElsewhere(zone)) Notice(PlannerCopy.LOCAL_TIME)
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
        ) { DayCalendar(dateState) }
    } else {
        val initial = if (state.transitTimeMode == TransitTimeMode.NOW) LocalTime.now(zone) else state.transitTime
        val timeState = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(context))
        val close = { showTime = false; pendingMode = null }
        InkDialog(
            onDismissRequest = close,
            title = { Text(if (mode == TransitTimeMode.ARRIVE_BY) PlannerCopy.ARRIVE_BY else PlannerCopy.DEPART_AT) },
            text = { ClockFace(timeState) },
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
            textScrollsItself = true,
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
    state.startsHere -> PlannerCopy.START_CURRENT
    else -> state.nameOf(state.startPointId) ?: PlannerCopy.START_AUTO
}

private fun endLabel(state: PlannerUiState): String = when (state.endPolicy) {
    EndPolicy.OPEN -> PlannerCopy.END_FREE
    EndPolicy.RETURN_TO_START -> PlannerCopy.END_BACK
    EndPolicy.FIXED -> state.nameOf(state.fixedEndPointId) ?: PlannerCopy.END_AT
}

/** The work before a place's name would take the room of the name, so a row leaves it out. */
private fun PlannerUiState.nameOf(pointId: String?): String? =
    selectedPoints.firstOrNull { it.id == pointId }?.let { placeNameOf(it.name).name }

internal fun objectiveLabel(objective: RouteObjective): String = when (objective) {
    RouteObjective.FASTEST -> PlannerCopy.FASTEST
    RouteObjective.SHORTEST -> PlannerCopy.SHORTEST
}

private fun transitZone(id: String): ZoneId = runCatching { ZoneId.of(id) }.getOrDefault(ZoneOffset.UTC)

/** Whether clocks in [zone] show another time than the phone does. */
private fun isElsewhere(zone: ZoneId): Boolean =
    Instant.now().let { now -> zone.rules.getOffset(now) != ZoneId.systemDefault().rules.getOffset(now) }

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
