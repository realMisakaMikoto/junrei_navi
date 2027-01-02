package cn.anitabi.navigator.ui.planner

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
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.EditCalendar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import cn.anitabi.navigator.data.journal.personalPlace
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.OriginChooser
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.isDomestic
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
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.Page
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Segmented
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.ToggleChip
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.home.layers.Thumb
import cn.anitabi.navigator.ui.home.layers.modeLabel
import cn.anitabi.navigator.ui.navigation.rememberNow
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

private val MODES = listOf(TravelMode.WALK, TravelMode.BIKE, TravelMode.DRIVE, TravelMode.TRANSIT)
private val STAY_OPTIONS = listOf(0, 15, 30, 45, 60)

/**
 * The settings card and its option layers. Choosing an option returns to the settings card, except
 * that [askTime] has to ask for the day and the time first.
 */
internal fun settingsLayers(
    state: PlannerUiState,
    layer: PlannerLayer,
    actions: PlannerActions,
    place: SettingsPlace,
    open: (PlannerLayer) -> Unit,
    askTime: (TransitTimeMode) -> Unit,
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
    PlannerLayer.STAY -> if (state.schedule != null) {
        optionLayer("当天停留安排", back) { DayChoices(state) }
    } else optionLayer(PlannerCopy.STAY_QUESTION, back) { StayChoices(state, actions, back) }
    PlannerLayer.TIME -> optionLayer(PlannerCopy.TIME, back) { TimeChoices(state, actions, askTime, back) }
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
        val locationFailure = state.errorMessage != null && state.problem in
            listOf(PlannerProblem.START_LOCATION, PlannerProblem.LOCATION_OFF, PlannerProblem.NO_POSITION)
        val offerOrigin = locationFailure && !state.isSavedTrip && state.selectedPoints.isNotEmpty() && LocalBook.current != null
        PlannerRouteError(state, actions.onUseExternalMap, actions.onOpenSettings, Modifier.padding(bottom = Space.m),
            chooseOrigin = if (offerOrigin) ({ ManualOriginChoice(state, actions, prominent = true) }) else null)
        if (locationFailure && !state.isSavedTrip && state.selectedPoints.isNotEmpty()) {
            val first = state.draftOrder.firstOrNull() ?: state.selectedPoints.first()
            TextAction("从第一站出发 · ${first.name}", {
                actions.onManualOrigin(personalPlace(first.name, first.coordinate).point)
            }, Modifier.fillMaxWidth().testTag("start_from_first"), icon = Icons.Rounded.Place)
        } else if (state.schedule != null && (state.startsHere || state.manualOrigin != null)) {
            ManualOriginChoice(state, actions)
        }
        Segmented(
            options = MODES.map(::modeLabel),
            selected = MODES.indexOf(state.mode),
            onSelect = { actions.onModeChange(MODES[it]) },
            enabled = !state.isLoading,
            optionTag = { TestTags.plannerMode(MODES[it].name) },
        )
        if (isGoogleRouteInBeta(state.mode)) Notice(PlannerCopy.BETA)
        val schedule = state.schedule
        if (schedule != null) SectionTitle("${schedule.date} · ${schedule.title}")
        RowGroup(Modifier.padding(top = Space.m)) {
            if (schedule == null) {
                SettingRow(PlannerCopy.START, { open(PlannerLayer.START) }, value = startLabel(state))
                SettingRow(PlannerCopy.END, { open(PlannerLayer.END) }, value = endLabel(state))
            } else {
                // A station and deadline are a pair. Change them together in the day's editor.
                val viewDay = { open(PlannerLayer.STAY) }
                val time = when {
                    presentation.showTransitSchedule -> ""
                    schedule.start <= rememberNow() -> "现在 · "
                    else -> "${schedule.startsAt} · "
                }
                SettingRow(PlannerCopy.START, viewDay, value = time + startLabel(state))
                SettingRow(PlannerCopy.END, viewDay, value = listOfNotNull(
                    schedule.returnBy?.let { "$it 前" }, endLabel(state),
                ).joinToString(" · "))
            }
            // The app puts the places in order by itself, so this row appears once the user has done it.
            if (state.manualOrderRequested && state.selectedPoints.size > 1) {
                SettingRow(PlannerCopy.ORDER, { open(PlannerLayer.ORDER) }, value = PlannerCopy.ORDER_MINE)
            }
            // However the user travels, the guidance goes on by itself once this time is over.
            SettingRow(PlannerCopy.STAY, { open(PlannerLayer.STAY) }, value = state.stayLabel())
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
        InkButton(
            if (state.externalMapPlan != null) CommonCopy.RETRY else PlannerCopy.GENERATE,
            actions.onGenerate,
            Modifier.fillMaxWidth(),
            enabled = state.canGenerate,
            icon = Icons.Rounded.Route,
        )
    }
}

@Composable
private fun ManualOriginChoice(state: PlannerUiState, actions: PlannerActions, after: () -> Unit = {}, prominent: Boolean = false) {
    val book = LocalBook.current ?: return
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (prominent) cn.anitabi.navigator.ui.design.InkButton("手选起点", { choosing = true },
        Modifier.fillMaxWidth().padding(top = Space.s).testTag("start_on_map"), enabled = !state.isLoading)
    else TextAction("搜索地点、地址或地图选起点", { choosing = true },
        Modifier.fillMaxWidth().padding(vertical = Space.xxs).testTag("start_on_map"),
        enabled = !state.isLoading, icon = Icons.Rounded.Search)
    if (choosing) OriginChooser(book, state.manualOrigin?.coordinate ?: state.selectedPoints.firstOrNull()?.coordinate,
        dismiss = { choosing = false }) { site ->
        choosing = false
        actions.onManualOrigin(site.point)
        after()
    }
}

private fun LazyListScope.startChoices(state: PlannerUiState, actions: PlannerActions, back: () -> Unit) {
    val enabled = !state.isLoading
    item(key = "start:here") {
        ChoiceRow(PlannerCopy.START_CURRENT, state.startsHere, { actions.onUseCurrentLocation(); back() }, enabled = enabled)
    }
    item(key = "start:manual") { ManualOriginChoice(state, actions, back) }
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
    val chosenId = state.fixedEndPointId.takeIf { state.endPolicy == EndPolicy.FIXED }
    placeChoices(places, chosenId, enabled) { actions.onFixedEndChange(it); back() }
}

internal fun PlannerUiState.stayLabel(): String {
    val fallback = dwellMinutesInput.toIntOrNull() ?: 0
    val day = schedule ?: return PlannerCopy.stay(fallback)
    val minutes = selectedPoints.filterNot { it.id == startPoint?.id || it.id in completedPointIds }
        .sumOf { day.stay(it.id, fallback) }
    return if (minutes == 0) "不停留" else "逐点安排 · 共 ${CommonCopy.duration(minutes)}"
}

@Composable
private fun DayChoices(state: PlannerUiState) {
    val day = state.schedule ?: return
    val book = LocalBook.current
    SectionTitle("${day.date} · 原定 ${day.startsAt} 出发")
    Notice("从${startLabel(state)}出发 · ${day.zone}")
    for (point in state.draftOrder.ifEmpty { state.selectedPoints }) {
        if (point.id == state.startPoint?.id || point.id in state.completedPointIds) continue
        val rule = day.rules[point.id]
        val name = placeNameOf(point.name).name
        if (point.id == day.returnPointId) {
            Notice(listOfNotNull(day.returnBy?.let { "$it 前" }, "回到 $name").joinToString(" "))
        } else {
            val minutes = day.stay(point.id, state.dwellMinutesInput.toIntOrNull() ?: 0)
            val stay = if (minutes == 0) "不停留" else CommonCopy.duration(minutes)
            val priority = if (rule?.required == false) "可选" else "必去"
            Notice("$name · $priority · $stay")
        }
    }
    if (book != null && book.store.state.collectAsStateWithLifecycle().value.day(day.dayId) != null) {
        Notice("调整后，在当天安排里重新规划即可使用新的时间和地点。")
        InkButton("调整当天安排", { book.open(Page.Day(day.dayId)) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.EditCalendar)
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

@Composable
private fun TimeChoices(state: PlannerUiState, actions: PlannerActions, askTime: (TransitTimeMode) -> Unit, back: () -> Unit) {
    val zone = transitZone(state.transitZoneId)
    val enabled = !state.isLoading
    val domesticTransit = state.transitProvider?.isDomestic == true

    val leaveNow: () -> Unit = {
        val now = LocalDateTime.now(zone).withSecond(0).withNano(0)
        actions.onTransitScheduleChange(TransitTimeMode.NOW, now.toLocalDate(), now.toLocalTime())
        back()
    }

    if (isElsewhere(zone)) Notice(PlannerCopy.LOCAL_TIME)
    ChoiceRow(PlannerCopy.NOW, state.transitTimeMode == TransitTimeMode.NOW, leaveNow, enabled = enabled)
    ChoiceRow(
        PlannerCopy.DEPART_AT,
        state.transitTimeMode == TransitTimeMode.DEPART_AT,
        { askTime(TransitTimeMode.DEPART_AT) },
        subtitle = if (domesticTransit) PlannerCopy.DEPART_ESTIMATE else null,
        enabled = enabled,
    )
    ChoiceRow(
        PlannerCopy.ARRIVE_BY,
        state.transitTimeMode == TransitTimeMode.ARRIVE_BY,
        { askTime(TransitTimeMode.ARRIVE_BY) },
        subtitle = if (domesticTransit) PlannerCopy.ARRIVE_BY_UNAVAILABLE else null,
        enabled = enabled && !domesticTransit,
    )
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
    val domesticTransit = state.transitProvider?.isDomestic == true
    val chosen = selectedTransitTravelModes(state.transitTravelModes)
    SectionTitle(PlannerCopy.TRANSIT_MODES)
    if (domesticTransit) Notice(PlannerCopy.TRANSIT_MODES_FIXED)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        allTransitTravelModes.forEach { mode ->
            val on = mode in chosen
            ToggleChip(
                transitTravelModeLabel(mode),
                selected = on,
                onToggle = { actions.onTransitTravelModeToggle(mode) },
                // At least one kind of vehicle stays chosen, so the last one cannot be switched off.
                enabled = enabled && !domesticTransit && (!on || chosen.size > 1),
            )
        }
    }
}

private fun startLabel(state: PlannerUiState): String = when {
    state.manualOrigin != null -> state.manualOrigin.name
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

internal fun transitZone(id: String): ZoneId = runCatching { ZoneId.of(id) }.getOrDefault(ZoneOffset.UTC)

/** Whether clocks in [zone] show another time than the phone does. */
private fun isElsewhere(zone: ZoneId): Boolean =
    Instant.now().let { now -> zone.rules.getOffset(now) != ZoneId.systemDefault().rules.getOffset(now) }
