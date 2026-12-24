package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.rowMotion
import cn.anitabi.navigator.ui.design.takingNoTapAtFirst
import cn.anitabi.navigator.ui.sheet.LIST_PEEK

/** The buttons for what can be done with all that a layer shows. */
internal typealias LayerButtons = @Composable ColumnScope.() -> Unit

/** What is as high in every text size: the phone's bars, the room around the buttons and one row of the list. */
private val FRAME_HEIGHT = 140.dp

/** What a card below the map takes besides: its handle and the strip of map above it. */
private val ABOVE_HEADER = 52.dp

/** What the header and the buttons take in the ordinary text size. They grow with the text. */
private val WORDS_HEIGHT = 160.dp

private val BELOW_BUTTONS = Space.m

/** What a half-open card shows of a list that begins with its buttons: them and one row. */
internal val BUTTONS_AND_ROW = Size.button + BELOW_BUTTONS + LIST_PEEK

/**
 * Whether a window of [height] is too low for buttons that stay below the list, because they and the
 * header would leave it less than a row. The smaller part of a split screen is, and in very large
 * text a phone on its side is as well. [wide] says that the card stands beside the map.
 */
internal fun isTooLowForButtons(height: Dp, wide: Boolean, fontScale: Float): Boolean {
    val aboveHeader = if (wide) 0.dp else ABOVE_HEADER
    return height < FRAME_HEIGHT + aboveHeader + WORDS_HEIGHT * fontScale
}

/**
 * A layer with [buttons], which stay below its list and are always at hand there. In a window too
 * low for that [body] is given them to begin its list with, so they leave when the list is moved.
 * They rest until the tap that opened the layer cannot be the first of two any more.
 */
internal fun LayerContext.slotsWithButtons(
    header: @Composable ColumnScope.() -> Unit,
    buttons: LayerButtons?,
    body: @Composable ColumnScope.(LayerButtons?) -> Unit,
): LayerSlots {
    val resting: LayerButtons? = buttons?.let { those ->
        { Column(Modifier.fillMaxWidth().takingNoTapAtFirst()) { those() } }
    }
    return if (resting == null || !isLow) LayerSlots(header, { body(this, null) }, resting)
    else LayerSlots(header, { body(this, resting) }, leastBody = BUTTONS_AND_ROW)
}

/** The row [buttons] get in the list, where there are any for it. */
internal fun LazyListScope.buttonsRow(buttons: LayerButtons?) {
    if (buttons != null) item(key = "buttons") { Column(rowMotion().fillMaxWidth().padding(bottom = BELOW_BUTTONS)) { buttons() } }
}
