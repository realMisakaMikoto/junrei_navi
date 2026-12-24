package cn.anitabi.navigator.ui.design

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationSearching
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags

private val SEGMENT_TRACK_PADDING = 3.dp
private val SEGMENT_MIN_HEIGHT = Size.touch - SEGMENT_TRACK_PADDING * 2
private val CHIP_PADDING = 14.dp
private val WORK_DOT = 14.dp
private val DIVIDER_LENGTH = 24.dp
private val PILL_ICON = 20.dp

/** What a capsule takes beside its words, and a hair more, so that rounding does not break them. */
private val PILL_AROUND_WORDS = Space.m + PILL_ICON + Space.s + Space.l + 1.dp

/** How strong the two parts of a paper shadow are: the wide soft one and the one under the edge. */
private const val AMBIENT_SHADOW = 0.07f
private const val SPOT_SHADOW = 0.14f

/** Phones before Android 9 cannot soften a shadow's color, so theirs is kept small instead. */
private const val PLAIN_SHADOW_DIVISOR = 3

/**
 * The shadow of a sheet of paper lying on the map: wide and faint, with a slightly darker line
 * under its edge. It never clips what casts it.
 */
fun Modifier.paperShadow(shape: Shape, elevation: Dp = 16.dp): Modifier =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        shadow(
            elevation, shape, clip = false,
            ambientColor = Color.Black.copy(alpha = AMBIENT_SHADOW),
            spotColor = Color.Black.copy(alpha = SPOT_SHADOW),
        )
    } else {
        shadow(elevation / PLAIN_SHADOW_DIVISOR, shape, clip = false)
    }

@Composable
fun WorkDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(WORK_DOT)
            .border(2.dp, LocalAppColors.current.surface, CircleShape)
            .padding(2.dp)
            .background(color, CircleShape),
    )
}

/** Work capsule: work color dot, name, optional count. */
@Composable
fun WorkChip(name: String, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null) {
    Chip(onClick, modifier) {
        WorkDot(color)
        Spacer(Modifier.width(Space.s))
        ChipLabel(name, count)
    }
}

/** Neutral capsule for things that are not a work, such as a city. */
@Composable
fun PlainChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null) {
    Chip(onClick, modifier) { ChipLabel(text, count) }
}

@Composable
private fun Chip(onClick: () -> Unit, modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    val c = LocalAppColors.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            // Drawn 40 dp tall with 48 dp of room, so a scrolling row cannot cut the finger's target.
            .minimumInteractiveComponentSize()
            .pressScale(interaction)
            .heightIn(min = Size.chip)
            .clip(Shapes.pill)
            .background(c.surfaceMuted)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(horizontal = CHIP_PADDING, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun ChipLabel(text: String, count: Int?) {
    val c = LocalAppColors.current
    Text(text, style = MaterialTheme.typography.bodyMedium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    if (count != null) {
        Spacer(Modifier.width(Space.xs))
        Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
    }
}

/**
 * A capsule that is chosen or not, as one kind of vehicle among several; the chosen ones are ink.
 * A double tap counts once.
 */
@Composable
fun ToggleChip(text: String, selected: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val paint = LocalAppColors.current.chip(selected, enabled)
    val isMeant = hasSettledOn(selected)
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(paint.fill, Motion.fade(), label = "chip fill")
    val ink by animateColorAsState(paint.ink, Motion.fade(), label = "chip ink")
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction)
            .heightIn(min = Size.chip)
            .clip(Shapes.pill)
            .background(fill)
            .toggleable(
                selected, interaction, LocalIndication.current,
                enabled = enabled, role = Role.Checkbox, onValueChange = { if (isMeant) onToggle() },
            )
            .padding(horizontal = CHIP_PADDING, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ControlLabel(text, ink, MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = Space.xxs),
        horizontalArrangement = Arrangement.spacedBy(Space.s),
        content = content,
    )
}

/**
 * Two-to-four option segmented control on a muted track. The white block under the chosen
 * option slides to the next one instead of jumping.
 */
@Composable
fun Segmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    optionTag: ((Int) -> String)? = null,
) {
    val c = LocalAppColors.current
    BoxWithConstraints(
        modifier.fillMaxWidth().padding(vertical = Space.s).clip(Shapes.pill).background(c.surfaceMuted).padding(SEGMENT_TRACK_PADDING),
    ) {
        val segment = maxWidth / options.size.coerceAtLeast(1)
        val start by animateDpAsState(segment * selected.coerceIn(0, (options.size - 1).coerceAtLeast(0)), Motion.spatial(), label = "segment")
        Box(Modifier.matchParentSize()) {
            Box(
                Modifier
                    .offset { IntOffset(start.roundToPx(), 0) }
                    .width(segment)
                    .fillMaxHeight()
                    .paperShadow(Shapes.pill, 3.dp)
                    .background(c.surface, Shapes.pill),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { index, label ->
                val on = index == selected
                val ink by animateColorAsState(if (on) c.ink else c.inkMuted, Motion.fade(), label = "segment ink")
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = SEGMENT_MIN_HEIGHT)
                        .clip(Shapes.pill)
                        .selectable(selected = on, enabled = enabled, role = Role.Tab, onClick = { onSelect(index) })
                        .then(if (optionTag != null) Modifier.testTag(optionTag(index)) else Modifier)
                        .padding(horizontal = Space.xs, vertical = Space.xxs),
                    contentAlignment = Alignment.Center,
                ) {
                    val weight = if (on) FontWeight.Medium else FontWeight.Normal
                    ControlLabel(label, ink, MaterialTheme.typography.bodyMedium.copy(fontWeight = weight))
                }
            }
        }
    }
}

/**
 * Floating map controls: locate and layers in one capsule, one above the other, or [sideBySide]
 * where the map is too low for that. A non-null [locatingDescription] shows the locate control as
 * busy, without an endless animation.
 */
@Composable
fun MapControls(
    locateLabel: String,
    layersLabel: String,
    onLocate: () -> Unit,
    onLayers: () -> Unit,
    modifier: Modifier = Modifier,
    locatingDescription: String? = null,
    sideBySide: Boolean = false,
) {
    val c = LocalAppColors.current
    val locateModifier = Modifier.testTag(TestTags.MAP_LOCATE).let { base ->
        if (locatingDescription == null) base else base.semantics { stateDescription = locatingDescription }
    }
    val locate = @Composable {
        IconAction(
            if (locatingDescription == null) Icons.Rounded.MyLocation else Icons.Rounded.LocationSearching,
            locateLabel, onLocate, locateModifier,
            tint = if (locatingDescription == null) null else c.location,
        )
    }
    val layers = @Composable { IconAction(Icons.Rounded.Layers, layersLabel, onLayers, Modifier.testTag(TestTags.MAP_LAYERS)) }
    val capsule = modifier.paperShadow(Shapes.pill, 10.dp).clip(Shapes.pill).background(c.surface)
    if (sideBySide) {
        Row(capsule, verticalAlignment = Alignment.CenterVertically) {
            locate()
            Box(Modifier.size(1.dp, DIVIDER_LENGTH).background(c.hairline))
            layers()
        }
    } else {
        Column(capsule, horizontalAlignment = Alignment.CenterHorizontally) {
            locate()
            Box(Modifier.size(DIVIDER_LENGTH, 1.dp).background(c.hairline))
            layers()
        }
    }
}

/** One round control floating on the map, as the one that turns the map north again. */
@Composable
fun MapButton(contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = LocalAppColors.current
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .pressScale(interaction, pressedScale = 0.92f)
            .paperShadow(CircleShape, 10.dp)
            .clip(CircleShape)
            .background(c.surface)
            .size(Size.touch)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** "行程 · N" capsule floating above the card. */
@Composable
fun TripPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    FloatingPill(text, Icons.Rounded.Route, onClick, modifier, fill = c.ink, ink = c.onInk)
}

/** "固定显示 · N" capsule above the trip's: paper, because it tells what is shown and the trip leads on. */
@Composable
fun ScopePill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    FloatingPill(text, Icons.Rounded.PushPin, onClick, modifier, fill = c.surface, ink = c.ink)
}

/**
 * A paper capsule that takes the map somewhere, as "回到我的位置". Where large text leaves its words
 * no room in one line it is a round button with the same icon, like the others on the map.
 */
@Composable
fun MapPill(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    BoxWithConstraints(modifier) {
        if (widthInOneLine(text) + PILL_AROUND_WORDS <= maxWidth) {
            FloatingPill(text, icon, onClick, Modifier, fill = c.surface, ink = c.ink)
        } else {
            MapButton(text, onClick) { Icon(icon, contentDescription = null, tint = c.ink, modifier = Modifier.size(Size.icon)) }
        }
    }
}

/** How wide [text] is on a capsule. */
@Composable
private fun widthInOneLine(text: String): Dp {
    val line = rememberTextMeasurer().measure(text, MaterialTheme.typography.labelLarge, softWrap = false, maxLines = 1)
    return with(LocalDensity.current) { line.size.width.toDp() }
}

/**
 * A capsule with a count at its end. When the number changes the old one leaves upward and the
 * new one arrives from below; the words around it stay where they are.
 */
@Composable
private fun FloatingPill(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier, fill: Color, ink: Color) {
    val interaction = remember { MutableInteractionSource() }
    val number = text.takeLastWhile(Char::isDigit)
    val words = text.dropLast(number.length)
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .pressScale(interaction)
            .heightIn(min = Size.pill)
            .paperShadow(Shapes.pill, 10.dp)
            .clip(Shapes.pill)
            .background(fill)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
            .padding(start = Space.m, end = Space.l, top = Space.s, bottom = Space.s)
            // One sentence for a screen reader, however many pieces draw it.
            .clearAndSetSemantics { this.text = AnnotatedString(text) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(PILL_ICON))
        Spacer(Modifier.width(Space.s))
        // The number is measured first: words that need a second line leave it its place.
        Text(words, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, color = ink)
        AnimatedContent(
            targetState = number,
            transitionSpec = {
                val up = (targetState.toIntOrNull() ?: 0) >= (initialState.toIntOrNull() ?: 0)
                (fadeIn(Motion.fade()) + slideInVertically(Motion.control()) { if (up) it else -it }) togetherWith
                    (fadeOut(Motion.fade()) + slideOutVertically(Motion.control()) { if (up) -it else it })
            },
            label = "pill count",
        ) { shown ->
            Text(shown, style = MaterialTheme.typography.labelLarge, color = ink)
        }
    }
}

/**
 * Shows [text] while there is one. A message drops in from the top edge and leaves the same way;
 * a second message takes the first one's place without a gap. [inset] is kept clear around the
 * capsule inside the moving part, so its shadow fades with it instead of being cut off.
 */
@Composable
fun ToastHost(text: String?, modifier: Modifier = Modifier, inset: Dp = Space.m) {
    val density = LocalDensity.current
    AnimatedContent(
        targetState = text,
        modifier = modifier,
        contentAlignment = Alignment.TopCenter,
        transitionSpec = {
            Motion.dropIn(density) togetherWith Motion.dropOut(density) using SizeTransform(clip = false) { _, _ -> snap() }
        },
        label = "toast",
    ) { shown ->
        if (shown != null) ToastCapsule(shown, Modifier.padding(inset))
    }
}

/** Status shown at the top of the map: a capsule for a few words, a small card for a whole sentence. */
@Composable
fun ToastCapsule(text: String, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Box(
        modifier
            .widthIn(max = TOAST_MAX_WIDTH)
            .paperShadow(Shapes.card, 10.dp)
            .clip(Shapes.card)
            .background(c.ink)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = c.onInk,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

private val TOAST_MAX_WIDTH = 440.dp
private const val TOAST_SHORT_MILLIS = 2_500L
private const val TOAST_LONG_MILLIS = 6_000L
private const val TOAST_MILLIS_PER_CHARACTER = 180L

/** How long [text] stays: a few words go quickly, a whole sentence is there long enough to be read. */
internal fun toastMillis(text: String): Long =
    (text.length * TOAST_MILLIS_PER_CHARACTER).coerceIn(TOAST_SHORT_MILLIS, TOAST_LONG_MILLIS)
