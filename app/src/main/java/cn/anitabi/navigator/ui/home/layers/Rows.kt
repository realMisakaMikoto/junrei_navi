package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.images.AnitabiImageVariant
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.design.AddToggle
import cn.anitabi.navigator.ui.design.ListRow
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.WorkColors
import cn.anitabi.navigator.ui.design.WorkDot
import cn.anitabi.navigator.ui.discovery.DiscoveryImage
import cn.anitabi.navigator.ui.discovery.PanelPresentation
import kotlinx.coroutines.flow.distinctUntilChanged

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

/** A spot with its add/added toggle. Tinted in the work color once it is in the trip. */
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
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        onClick = onOpen,
        selectedColor = color.takeIf { selected },
        leading = { Thumb(imageUrl, Modifier.testTag(TestTags.thumb(id))) },
        // Checkbox semantics carry the on/off state; the label names the action.
        trailing = { AddToggle(selected, color, PointCopy.ADD, onToggle) },
        modifier = Modifier.testTag(TestTags.pointRow(id)),
    )
}

@Composable
internal fun WorkRow(subject: DiscoverySubject, subtitle: String, onClick: () -> Unit) {
    WorkRow(subject.name, subtitle, subject.anime.imageUrl, onClick)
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

/** Group heading inside a work or trip list, optionally collapsible. */
@Composable
internal fun GroupHeading(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable () -> Unit = {},
) {
    val c = LocalAppColors.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.touch)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(top = Space.s)
            .semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (color != null) {
            WorkDot(color)
            Spacer(Modifier.width(Space.s))
        }
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = c.inkMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

/** Large screenshot with an optional "EP03 08:12" badge. */
@Composable
internal fun Screenshot(url: String?, badge: String?, description: String?, onClick: (() -> Unit)? = null) {
    val c = LocalAppColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = Space.xs)
            .clip(Shapes.screenshot)
            .then(if (onClick != null && url != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        DiscoveryImage(
            url, AnitabiImageVariant.DISPLAY,
            Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            description = description,
            contentScale = ContentScale.Crop,
            background = c.surfaceMuted,
        )
        if (badge != null) Text(
            badge,
            Modifier
                .align(Alignment.BottomStart)
                .padding(Space.s)
                .clip(Shapes.badge)
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = Space.s, vertical = 2.dp),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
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
