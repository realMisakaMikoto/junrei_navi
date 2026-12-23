package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerLayoutType
import androidx.compose.material3.TimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The hour and the minute with the dial below them. Only the empty margin under the dial is left out. */
private val DIAL_HEIGHT = 372.dp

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
