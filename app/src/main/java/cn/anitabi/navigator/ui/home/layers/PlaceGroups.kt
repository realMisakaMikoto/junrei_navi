package cn.anitabi.navigator.ui.home.layers

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Motion
import cn.anitabi.navigator.ui.design.ROW_BLEED
import cn.anitabi.navigator.ui.design.bleed
import cn.anitabi.navigator.ui.design.hasSettledOn
import cn.anitabi.navigator.ui.design.rowMotion

/** Whether [list] is high enough for the heading of the group in view to stay at its top. */
@Composable
internal fun hasRoomForPinnedHeadings(list: LazyListState): Boolean {
    val least = with(LocalDensity.current) { LIST_ROOM.roundToPx() }
    val hasRoom by remember(list, least) { derivedStateOf { list.layoutInfo.viewportSize.height >= least } }
    return hasRoom
}

/**
 * The places of a work under the headings of their groups, which fold. While [arePinned] the
 * heading of the group in view stays at the top of the list, so a long list always says where one
 * is. [prefix] keeps the groups of one way of grouping apart from those of the other.
 */
internal fun LazyListScope.placeGroups(
    groups: List<Pair<String, List<DiscoveryPoint>>>,
    prefix: String,
    folded: List<String>,
    arePinned: Boolean,
    onFold: (group: String, heading: Any) -> Unit,
    row: @Composable LazyItemScope.(DiscoveryPoint) -> Unit,
) {
    groups.forEach { (name, places) ->
        val group = "$prefix:$name"
        val isFolded = group in folded
        // A single group needs no heading to fold.
        if (groups.size > 1) {
            val key = "group:$group"
            val heading: @Composable LazyItemScope.() -> Unit = {
                FoldingHeading("$name · ${places.size}", isFolded, { onFold(group, key) }, rowMotion())
            }
            if (arePinned) stickyHeader(key) { heading() } else item(key) { heading() }
        }
        if (!isFolded) items(places, key = { it.id }) { row(it) }
    }
}

/** Paper reaches as far as the rows do, for they pass under the heading while it is pinned. */
@Composable
private fun FoldingHeading(text: String, isFolded: Boolean, onFold: () -> Unit, modifier: Modifier) {
    val isMeant = hasSettledOn(isFolded)
    GroupHeading(
        text = text,
        onClick = { if (isMeant) onFold() },
        onClickLabel = if (isFolded) CommonCopy.EXPAND else CommonCopy.COLLAPSE,
        trailing = { FoldArrow(isFolded) },
        modifier = modifier
            .bleed(ROW_BLEED)
            .background(LocalAppColors.current.surface)
            .padding(horizontal = ROW_BLEED)
            .semantics { stateDescription = if (isFolded) CommonCopy.FOLDED else CommonCopy.UNFOLDED },
    )
}

/** The arrow of a group that folds: it turns half a circle instead of being swapped for another. */
@Composable
private fun FoldArrow(folded: Boolean) {
    val turn by animateFloatAsState(if (folded) 0f else 180f, Motion.control(), label = "fold")
    Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = LocalAppColors.current.inkFaint, modifier = Modifier.rotate(turn))
}

/**
 * Called when the rows under [heading] come or go. A list whose first row is taken away shows
 * whatever takes that row's place, which may be a group much further down. So a heading that is
 * the first row, or pinned above it, is made the first row, and what follows it stands below it.
 */
internal fun LazyListState.holdAtTop(heading: Any) {
    val index = layoutInfo.visibleItemsInfo.find { it.key == heading }?.index ?: return
    if (index <= firstVisibleItemIndex) requestScrollToItem(index)
}
