package cn.anitabi.navigator.ui.planner

import android.text.format.DateFormat
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import cn.anitabi.navigator.core.model.TransitTimeMode
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.takingNoTapAtFirst
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** The hour and the minute with the dial below them. Only the empty margin under the dial is left out. */
private val DIAL_HEIGHT = 372.dp

/**
 * Asks for the day and then for the time a trip by public transport leaves at or arrives by. It belongs
 * beside the card: turning the phone builds the card anew in another place, which forgets what it held.
 * Both are set by hand, so a tap beside the question does not throw them away.
 */
@Composable
internal fun TimeQuestion(
    state: PlannerUiState,
    mode: TransitTimeMode,
    onDismiss: () -> Unit,
    onAnswer: (LocalDate, LocalTime) -> Unit,
) {
    val zone = transitZone(state.transitZoneId)
    var day by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    when (val chosen = day) {
        null -> DayDialog(state, today = LocalDate.now(zone), onChoose = { day = it }, onDismiss)
        else -> ClockDialog(
            title = if (mode == TransitTimeMode.ARRIVE_BY) PlannerCopy.ARRIVE_BY else PlannerCopy.DEPART_AT,
            begin = if (state.transitTimeMode == TransitTimeMode.NOW) LocalTime.now(zone) else state.transitTime,
            onChoose = { time -> onAnswer(chosen, time) },
            onDismiss,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DayDialog(state: PlannerUiState, today: LocalDate, onChoose: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val days = remember(today) { TransitDays(today) }
    val calendar = rememberDatePickerState(utcMillisOf(state.dayToBeginWith(today)), selectableDates = days)
    val chosen = calendar.selectedDateMillis
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            DialogAction(PlannerCopy.NEXT, { if (chosen != null) onChoose(dayOf(chosen)) }, enabled = chosen != null, primary = true)
        },
        // The second of two quick taps on the way here would choose the day it falls on.
        modifier = Modifier.takingNoTapAtFirst(),
        dismissButton = { DialogAction(CommonCopy.CANCEL, onDismiss) },
        shape = Shapes.dialog,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) { DayCalendar(calendar) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClockDialog(title: String, begin: LocalTime, onChoose: (LocalTime) -> Unit, onDismiss: () -> Unit) {
    val clock = rememberTimePickerState(begin.hour, begin.minute, DateFormat.is24HourFormat(LocalContext.current))
    InkDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { ClockFace(clock) },
        confirmButton = { DialogAction(PlannerCopy.CONFIRM, { onChoose(LocalTime.of(clock.hour, clock.minute)) }, primary = true) },
        dismissButton = { DialogAction(CommonCopy.CANCEL, onDismiss) },
        dismissOnClickOutside = false,
        textScrollsItself = true,
    )
}

/** The days of one month. A low window has room for some of the weeks only, so the others are scrolled to. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DayCalendar(state: DatePickerState) = DatePicker(state, Modifier.verticalScroll(rememberScrollState()))

/**
 * Sets the hour and the minute on a dial, or in two fields where the dial would be cut: a drag on it
 * turns its hand, so nobody could scroll to the hours that are missing.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ClockFace(state: TimePickerState) = BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.TopCenter) {
    if (maxHeight < DIAL_HEIGHT) {
        TimeInput(state, Modifier.verticalScroll(rememberScrollState()))
    } else {
        // Beside each other the numbers and the dial are wider than a dialog.
        TimePicker(state, layoutType = TimePickerLayoutType.Vertical)
    }
}

/** The day the calendar opens on: the one chosen before, as long as rides can still be asked for on it. */
internal fun PlannerUiState.dayToBeginWith(today: LocalDate): LocalDate =
    transitDate.takeIf { transitTimeMode != TransitTimeMode.NOW && it in TransitDays(today) } ?: today

/** The days rides can be asked for. The calendar counts them in milliseconds of UTC, wherever they are. */
@OptIn(ExperimentalMaterial3Api::class)
internal class TransitDays(today: LocalDate) : SelectableDates {
    private val first = today.minusDays(TRANSIT_PAST_DAYS)
    private val last = today.plusDays(TRANSIT_FUTURE_DAYS)

    operator fun contains(day: LocalDate): Boolean = day in first..last

    override fun isSelectableDate(utcTimeMillis: Long): Boolean = dayOf(utcTimeMillis) in this

    override fun isSelectableYear(year: Int): Boolean = year in first.year..last.year
}

private fun dayOf(utcMillis: Long): LocalDate = Instant.ofEpochMilli(utcMillis).atZone(ZoneOffset.UTC).toLocalDate()

private fun utcMillisOf(day: LocalDate): Long = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
