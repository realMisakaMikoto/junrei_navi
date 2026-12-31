package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.design.AddToggle
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.ROW_BLEED
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.WorkColors
import cn.anitabi.navigator.ui.design.WorkDot
import cn.anitabi.navigator.ui.design.bleed
import cn.anitabi.navigator.ui.design.isLargeText
import cn.anitabi.navigator.ui.design.pressScale
import cn.anitabi.navigator.ui.discovery.DiscoveryImage
import cn.anitabi.navigator.ui.discovery.PanelPresentation
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The least of its height a list keeps for its rows before something else stays there for good: a
 * heading at its top or a row below it.
 */
internal val LIST_ROOM = Size.rowMin * 4

/** Work color for a known work, readable on the current surface. */
@Composable
internal fun workColor(color: String?, id: Long): Color = WorkColors.resolve(color, id, LocalAppColors.current.isDark)

@Composable
internal fun Thumb(url: String?, modifier: Modifier = Modifier) {
    DiscoveryImage(
        url, AnitabiImageVariant.THUMBNAIL,
        modifier.size(Size.thumb).clip(Shapes.thumb),
        compact = true,
        background = LocalAppColors.current.surfaceMuted,
    )
}

/** A spot with its add/added toggle, which turns to a check in the work color once it is in the trip. */
@Composable
internal fun SpotRow(
    id: String,
    title: String,
    subtitle: String?,
    imageUrl: String?,
    selected: Boolean,
    color: Color,
    onOpen: () -> Unit,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        onClick = onOpen,
        leading = { Thumb(imageUrl, Modifier.width(if (isLargeText()) Size.thumb else 92.dp).testTag(TestTags.thumb(id))) },
        // Checkbox semantics carry the on/off state; the label names the action.
        trailing = { AddToggle(selected, color, PointCopy.ADD, onToggle) },
        modifier = modifier.testTag(TestTags.pointRow(id)),
    )
}

@Composable
internal fun WorkRow(subject: DiscoverySubject, subtitle: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    WorkRow(subject.name, subtitle, subject.anime.imageUrl, onClick, modifier)
}

@Composable
internal fun WorkRow(title: String, subtitle: String?, imageUrl: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    ListRow(
        title = title,
        subtitle = subtitle,
        onClick = onClick,
        leading = { Thumb(imageUrl) },
        trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = LocalAppColors.current.inkFaint) },
        modifier = modifier,
    )
}

/**
 * Group heading inside a work or trip list, optionally collapsible. The count of the group stands
 * at the end of [text], so a long name goes on in the next line instead of being cut.
 * [onClickLabel] tells a screen reader what a tap does.
 */
@Composable
internal fun GroupHeading(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    trailing: @Composable () -> Unit = {},
) {
    val c = LocalAppColors.current
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = Space.s)
            .heightIn(min = Size.touch)
            .bleed(ROW_BLEED)
            .clip(Shapes.row)
            .then(if (onClick != null) Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick) else Modifier)
            .padding(horizontal = ROW_BLEED)
            // Merged, so that the heading a screen reader jumps to is the one with the words.
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (color != null) {
            WorkDot(color)
            Spacer(Modifier.width(Space.s))
        }
        Text(text, Modifier.weight(1f).padding(vertical = Space.xxs), style = MaterialTheme.typography.titleSmall, color = c.inkMuted)
        trailing()
    }
}

/** The episode stays with the image. Tapping anywhere opens the unobstructed original. */
@Composable
internal fun Screenshot(
    url: String?, description: String?, modifier: Modifier = Modifier, caption: String? = null, onClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val opens = onClick != null && url != null
    Box(
        modifier
            .fillMaxWidth()
            .padding(top = Space.xs)
            .then(if (opens) Modifier.pressScale(interaction, pressedScale = 0.985f) else Modifier)
            .clip(Shapes.screenshot)
            .then(
                if (opens) Modifier.clickable(
                    interaction, LocalIndication.current,
                    onClickLabel = PointCopy.VIEW_IMAGE, role = Role.Button, onClick = requireNotNull(onClick),
                ) else Modifier,
            )
            .aspectRatio(16f / 9f),
    ) {
        DiscoveryImage(
            url, AnitabiImageVariant.DISPLAY, Modifier.matchParentSize(), description = description,
            contentScale = ContentScale.Crop, background = LocalAppColors.current.surfaceMuted,
        )
        if (caption != null) PhotoCaption(caption, Modifier.align(Alignment.BottomStart).padding(end = Size.touch))
        if (opens) Icon(Icons.Rounded.OpenInFull, null,
            Modifier.align(Alignment.BottomEnd).padding(Space.xs).background(Color.Black.copy(alpha = .72f), Shapes.badge)
                .padding(Space.xs).size(20.dp), tint = Color.White)
    }
}

/**
 * List state that starts where this layer was left and reports its scroll back.
 *
 * A lazy list keeps its first visible row in place when rows are added above it, so a notice or
 * the area chips that arrive after the first frame would land out of view. While the list rests
 * at the top it stays there; once the person scrolls, their position is kept.
 */
@Composable
internal fun rememberLayerListState(
    key: String,
    presentation: PanelPresentation,
    onPresentation: (String, PanelPresentation) -> Unit,
): LazyListState {
    val state = remember(key) { LazyListState(presentation.firstVisibleItem, presentation.scrollOffset) }
    val atTop by remember(state) {
        derivedStateOf { state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0 }
    }
    val keepAtTop = atTop && !state.isScrollInProgress
    SideEffect { if (keepAtTop) state.requestScrollToItem(0) }
    val current by rememberUpdatedState(presentation)
    val report by rememberUpdatedState(onPresentation)
    LaunchedEffect(state) {
        snapshotFlow { state.firstVisibleItemIndex to state.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) -> report(key, current.copy(firstVisibleItem = index, scrollOffset = offset)) }
    }
    return state
}
