package cn.anitabi.navigator.ui.trips

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.home.layers.BUTTONS_AND_ROW
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.navigation.CardPlace
import cn.anitabi.navigator.ui.navigation.cardPlace
import cn.anitabi.navigator.ui.navigation.isTooLowForFooter
import cn.anitabi.navigator.ui.sheet.LIST_PEEK
import cn.anitabi.navigator.ui.sheet.SheetInsets
import cn.anitabi.navigator.ui.sheet.SheetRatios
import cn.anitabi.navigator.ui.sheet.SheetScaffold
import cn.anitabi.navigator.ui.sheet.isSidePanel

private const val SAVED_KIND = "saved"

/** What a note above the buttons takes in text of twice the size, together with its way to the settings. */
private val NOTE_HEIGHT = 200.dp

/**
 * Whether the window is too low for the buttons of a saved trip to stay at the foot of its card. The
 * card of a trip under way asks the same, but here a note may come up above the buttons at any
 * time, and in large text it would push the last one off the card.
 */
internal fun isTooLowForTripButtons(windowHeight: Dp, fontScale: Float): Boolean =
    isTooLowForFooter(windowHeight - NOTE_HEIGHT * (fontScale - 1f).coerceAtLeast(0f), fontScale)

/**
 * The parts of the card of a saved trip in a window of [height]. Where that is too low, the [buttons]
 * come right after the [header] and scroll with the [body], and beside the map the header does as
 * well: the same as on the card of a trip under way.
 */
internal fun savedTripSlots(
    place: CardPlace,
    height: Dp,
    fontScale: Float,
    header: @Composable () -> Unit,
    buttons: (@Composable () -> Unit)?,
    body: @Composable () -> Unit,
): LayerSlots {
    val isLow = isTooLowForTripButtons(height, fontScale)
    // Below the map the header is all there is of a closed card, so it stays where it is.
    val scrollsHeader = isLow && place == CardPlace.BESIDE_MAP
    val scrollingButtons = buttons.takeIf { isLow }
    return LayerSlots(
        header = {
            when {
                scrollsHeader -> Unit
                // Long names would leave no room for the places below them.
                isLow -> Column(Modifier.heightIn(max = height / 2).verticalScroll(rememberScrollState())) { header() }
                else -> header()
            }
        },
        body = {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (scrollsHeader) header()
                if (scrollingButtons != null) Column(Modifier.padding(bottom = Space.m)) { scrollingButtons() }
                body()
            }
        },
        footer = if (isLow) null else buttons?.let { { it() } },
        leastBody = if (scrollingButtons != null) BUTTONS_AND_ROW * fontScale else LIST_PEEK,
    )
}

/** The map with the card of a saved trip on it. */
@Composable
internal fun SavedTripCard(
    map: @Composable BoxScope.(SheetInsets) -> Unit,
    header: @Composable () -> Unit,
    buttons: (@Composable () -> Unit)?,
    body: @Composable () -> Unit,
) {
    var detent by rememberSaveable { mutableStateOf(PanelDetent.HALF) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = isSidePanel(maxWidth, maxHeight)
        val slots = savedTripSlots(cardPlace(wide, maxHeight), maxHeight, LocalDensity.current.fontScale, header, buttons, body)
        SheetScaffold(
            detent = detent,
            onDetentChange = { detent = it },
            mediumRatio = SheetRatios.of(SAVED_KIND),
            wide = wide,
            layerKey = SAVED_KIND,
            background = map,
            header = slots.header,
            body = slots.body,
            footer = slots.footer,
            leastBody = slots.leastBody,
        )
    }
}

/**
 * Scrolls to a note that answers a tap. Where the buttons scroll with the places, it comes up above
 * them and may be out of sight there; at the foot of the card there is nothing to scroll.
 */
@Composable
internal fun Modifier.comingIntoSight(): Modifier {
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(requester) {
        // Until the first frame with it is laid out it has no place to scroll to.
        withFrameNanos { }
        requester.bringIntoView()
    }
    return bringIntoViewRequester(requester)
}
