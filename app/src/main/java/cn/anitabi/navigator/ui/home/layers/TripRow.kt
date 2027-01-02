package cn.anitabi.navigator.ui.home.layers

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.search.SearchUiState
import cn.anitabi.navigator.ui.copy.TripCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.RowGroup
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.rememberLast
import cn.anitabi.navigator.ui.sheet.footerLine

private val ABOVE_TRIP_ROW = Space.m
private val BELOW_TRIP_ROW = Space.m

/** How high the list and the row have to be together, so that the list keeps the room it needs. */
private val ROOM_WITH_TRIP_ROW = LIST_ROOM + ABOVE_TRIP_ROW + Size.rowMin + BELOW_TRIP_ROW

/**
 * [this] with a row below its list that says how many places are in the trip and leads there. A
 * card that covers the map covers the pill with that number too, and just there many places are
 * added one after another. [count] is 0 while the pill is in view.
 *
 * Not a composable on purpose, for the parts of a layer have to be made outside composition.
 */
internal fun LayerSlots.withTripRow(count: Int, selection: SearchUiState, onOpen: () -> Unit) = LayerSlots(
    header = header,
    body = {
        val least = with(LocalDensity.current) { ROOM_WITH_TRIP_ROW.roundToPx() }
        // On a low window, or above a keyboard, the list needs all there is.
        var hasRoom by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().onSizeChanged { hasRoom = it.height >= least }) {
            Column(Modifier.fillMaxWidth().weight(1f)) { body(this) }
            TripRow(count, selection, hasRoom, onOpen)
        }
    },
    footer = footer,
    leastBody = leastBody,
)

@Composable
private fun TripRow(count: Int, selection: SearchUiState, hasRoom: Boolean, onOpen: () -> Unit) {
    val label = TripCopy.count(count, selection.personalCount.coerceAtMost(count))
    val shown = rememberLast(label.takeIf { count > 0 }) ?: label
    AnimatedVisibility(
        visible = count > 0 && hasRoom,
        modifier = Modifier.footerLine(LocalAppColors.current.hairline),
        enter = expandVertically(Motion.spatial(IntSize.VisibilityThreshold)) + fadeIn(Motion.fade()),
        exit = shrinkVertically(Motion.spatial(IntSize.VisibilityThreshold)) + fadeOut(Motion.fade()),
    ) {
        RowGroup(Modifier.padding(top = ABOVE_TRIP_ROW, bottom = BELOW_TRIP_ROW)) {
            SettingRow(TripCopy.title(selection.linkedRoute), onOpen, Modifier.testTag(TestTags.TRIP_ROW), value = shown)
        }
    }
}
