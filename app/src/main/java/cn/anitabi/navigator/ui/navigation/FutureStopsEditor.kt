package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.DialogProperties
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.navigation.ActiveTourEditUiState
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.FutureStopsCopy
import cn.anitabi.navigator.ui.design.DialogAction
import cn.anitabi.navigator.ui.design.InkDialog
import cn.anitabi.navigator.ui.design.InkProgress
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.SectionTitle
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.StopMark
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.design.TimelineRow
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.design.nameLines
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.home.layers.Thumb

/** How many of the places to add are shown before the user asks for more of them. */
private const val PLACES_AT_ONCE = 10

/** Nearer than this the user comes past a place anyway. */
private const val BESIDE_ROUTE_METERS = 30.0

/**
 * Reorders, removes or adds the stops after the current target. Reached stops and the current
 * target are not listed, but the numbers go on from theirs, as on the map. A fixed end stays last
 * and cannot be removed. Below the stops are the places that can be added, the nearest first.
 */
@Composable
internal fun FutureStopsEditor(
    state: ActiveTourEditUiState,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
    onSave: () -> Unit,
) {
    val list = rememberLazyListState()
    var placesShown by rememberSaveable { mutableIntStateOf(PLACES_AT_ONCE) }
    // They come all at once, each with its distance, instead of changing places under the finger.
    val places = remember(state) { if (state.metersFromRoute == null) emptyList() else state.addablePoints }
    LaunchedEffect(state.isSaving, state.errorMessage) {
        if (state.isSaving || state.errorMessage != null) list.animateScrollToItem(0)
    }
    InkDialog(
        onDismissRequest = { if (!state.isSaving) onDismiss() },
        title = { Text(FutureStopsCopy.TITLE) },
        text = {
            StayWhenReordered(list, state.futurePoints)
            LazyColumn(Modifier.fillMaxWidth(), list) {
                item(key = "news") { EditorNews(state.isSaving, state.errorMessage) }
                laterStops(state, onMove, onRemove)
                placesToAdd(places, placesShown, state, onAdd, onMore = { placesShown += PLACES_AT_ONCE })
            }
        },
        confirmButton = {
            DialogAction(
                if (state.isSaving) FutureStopsCopy.SAVING else FutureStopsCopy.SAVE,
                onSave,
                enabled = !state.isSaving,
                primary = true,
            )
        },
        dismissButton = { DialogAction(CommonCopy.CANCEL, onDismiss, enabled = !state.isSaving) },
        // A tap beside the list must not throw away what was done to it.
        properties = DialogProperties(dismissOnClickOutside = false),
        textScrollsItself = true,
    )
}

/**
 * A lazy list keeps its first row in sight by its key, so it would run after that row when another
 * one is moved in front of it, and the moved one would be gone. Here the two just change places.
 */
@Composable
private fun StayWhenReordered(list: LazyListState, stops: List<PilgrimagePoint>) {
    val seen = remember { arrayOf(stops) }
    SideEffect {
        val isReordered = seen[0] != stops && seen[0].size == stops.size
        if (isReordered) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        seen[0] = stops
    }
}

/** The one line above the list: what cannot be changed, that the change is being saved, or why it was not. */
@Composable
private fun EditorNews(isSaving: Boolean, error: String?) {
    Column {
        if (error != null && !isSaving) {
            Notice(error, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, warning = true)
        } else {
            Text(
                if (isSaving) FutureStopsCopy.PLANNING else FutureStopsCopy.LOCKED,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = LocalAppColors.current.inkMuted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        // The room for the line is always there, so that the list does not move when it appears.
        Box(Modifier.fillMaxWidth().height(Space.l), contentAlignment = Alignment.Center) { if (isSaving) InkProgress() }
    }
}

private fun LazyListScope.laterStops(state: ActiveTourEditUiState, onMove: (Int, Int) -> Unit, onRemove: (String) -> Unit) {
    if (state.futurePoints.isEmpty()) {
        item(key = "empty") {
            Text(FutureStopsCopy.EMPTY, rowMotion(), LocalAppColors.current.inkMuted, style = MaterialTheme.typography.bodyLarge)
        }
    }
    itemsIndexed(state.futurePoints, key = { _, point -> "stop ${point.id}" }) { index, _ ->
        LaterStopRow(state, index, onMove, onRemove, rowMotion())
    }
}

@Composable
private fun LaterStopRow(
    state: ActiveTourEditUiState,
    index: Int,
    onMove: (Int, Int) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier,
) {
    val stops = state.futurePoints
    val stop = stops[index]
    val isFixedEnd = stop.id == state.fixedEndPointId
    val isBeforeFixedEnd = stops.getOrNull(index + 1)?.id == state.fixedEndPointId
    val canChange = !isFixedEnd && !state.isSaving
    val place = placeNameOf(stop.name)
    TimelineRow(
        number = state.firstNumber + index,
        mark = StopMark.AHEAD,
        first = index == 0,
        last = index == stops.lastIndex,
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.weight(1f).padding(top = Space.s)) {
            PlaceWords(place.name, listOfNotNull(place.work, FutureStopsCopy.FIXED_END.takeIf { isFixedEnd }))
            // The first of them begins where the name does.
            FlowRow(Modifier.offset(x = -Space.m)) {
                TextAction(FutureStopsCopy.UP, { onMove(index, -1) }, enabled = canChange && index > 0)
                TextAction(FutureStopsCopy.DOWN, { onMove(index, 1) }, enabled = canChange && index < stops.lastIndex && !isBeforeFixedEnd)
                TextAction(CommonCopy.REMOVE, { onRemove(stop.id) }, enabled = canChange)
            }
        }
    }
}

private fun LazyListScope.placesToAdd(
    places: List<PilgrimagePoint>,
    shown: Int,
    state: ActiveTourEditUiState,
    onAdd: (String) -> Unit,
    onMore: () -> Unit,
) {
    if (places.isEmpty()) return
    item(key = "places") { SectionTitle(FutureStopsCopy.ADDABLE, rowMotion()) }
    items(places.take(shown), key = { "place ${it.id}" }) { place ->
        PlaceToAdd(place, offRoute(state.metersFromRoute?.get(place.id)), enabled = !state.isSaving, { onAdd(place.id) }, rowMotion())
    }
    if (places.size > shown) {
        item(key = "more") { TextAction(FutureStopsCopy.MORE, onMore, rowMotion().offset(x = -Space.m), enabled = !state.isSaving) }
    }
}

@Composable
private fun PlaceToAdd(point: PilgrimagePoint, distance: String?, enabled: Boolean, onAdd: () -> Unit, modifier: Modifier) {
    val place = placeNameOf(point.name)
    // In large text the name needs the room beside the picture to itself.
    val addsBelow = isLargeText()
    Row(
        modifier.fillMaxWidth().padding(vertical = Space.xs).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(point.imageUrl)
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            PlaceWords(place.name, listOfNotNull(place.work, distance))
            if (addsBelow) TextAction(FutureStopsCopy.ADD, onAdd, Modifier.offset(x = -Space.m), enabled)
        }
        if (!addsBelow) TextAction(FutureStopsCopy.ADD, onAdd, enabled = enabled)
    }
}

/** The name of a place, and what else there is to say about it, each on a line of its own. */
@Composable
private fun PlaceWords(name: String, details: List<String>) {
    val c = LocalAppColors.current
    Text(name, color = c.ink, style = MaterialTheme.typography.bodyLarge, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
    details.forEach {
        Text(it, color = c.inkMuted, style = MaterialTheme.typography.bodyMedium, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
    }
}

/** How far a place lies from the way ahead, in words; null while there is no way to measure from. */
internal fun offRoute(meters: Double?): String? = when {
    meters == null -> null
    meters < BESIDE_ROUTE_METERS -> FutureStopsCopy.BESIDE_ROUTE
    else -> FutureStopsCopy.fromRoute(CommonCopy.distance(meters))
}
