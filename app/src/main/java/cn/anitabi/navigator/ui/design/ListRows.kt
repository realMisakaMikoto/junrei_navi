package cn.anitabi.navigator.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags

private val HEADER_MIN_HEIGHT = 52.dp

/** With actions beside it a title that needs more lines than this is better off without them. */
private const val LINES_BESIDE_ACTIONS = 2
private val NOTICE_ICON = 18.dp

/** How far the wash under a finger reaches past a row's text on the bare card. */
internal val ROW_BLEED = Space.s

/** How far rows keep their text from the edge of the block they sit in; none on the bare card. */
private val LocalRowInset = compositionLocalOf { 0.dp }

/** Card header: title, optional actions, optional close. [color] puts a work's dot before its name. */
@Composable
fun SheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    closeLabel: String? = null,
    onClose: (() -> Unit)? = null,
    color: Color? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        HeaderLine(
            title = {
                if (color != null) {
                    WorkDot(color)
                    Spacer(Modifier.width(Space.s))
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    color = c.ink,
                    modifier = Modifier.semantics { heading() },
                    maxLines = nameLines(),
                    overflow = TextOverflow.Ellipsis,
                )
            },
            actions = actions,
            close = {
                if (onClose != null && closeLabel != null) {
                    IconAction(Icons.Rounded.Close, closeLabel, onClose, Modifier.testTag(TestTags.SHEET_CLOSE))
                }
            },
        )
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted, modifier = Modifier.padding(bottom = Space.s))
        }
    }
}

/**
 * The title, what can be done here, and the way out. Where large text would leave a title only a
 * few characters beside the actions, they go below it and the title has the line for itself.
 */
@Composable
internal fun HeaderLine(
    title: @Composable RowScope.() -> Unit,
    actions: @Composable RowScope.() -> Unit,
    close: @Composable () -> Unit,
) {
    Layout(
        content = {
            Row(verticalAlignment = Alignment.CenterVertically, content = title)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs), content = actions)
            Box { close() }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { (name, buttons, wayOut), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val cross = wayOut.measure(loose)
        val side = buttons.measure(loose)
        val edge = constraints.maxWidth - cross.width
        val line = (edge - if (side.width > 0 && cross.width > 0) Space.xs.roundToPx() else 0).coerceAtLeast(0)
        val beside = (line - side.width).coerceAtLeast(0)
        val goesBelow = side.width > 0 && (beside < 64.dp.roundToPx() ||
            fontScale > 1f && name.maxIntrinsicWidth(Constraints.Infinity) > beside * LINES_BESIDE_ACTIONS)
        val words = name.measure(loose.copy(maxWidth = if (goesBelow) edge else beside))
        val height = maxOf(HEADER_MIN_HEIGHT.roundToPx(), words.height, if (goesBelow) 0 else side.height)
        layout(constraints.maxWidth, height + if (goesBelow) side.height else 0) {
            words.placeRelative(0, (height - words.height) / 2)
            cross.placeRelative(edge, (height - cross.height) / 2)
            if (goesBelow) {
                side.placeRelative(constraints.maxWidth - side.width, height)
            } else {
                side.placeRelative(beside, (height - side.height) / 2)
            }
        }
    }
}

/** A quiet label above a group of rows; the rows carry the weight, not their heading. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = LocalAppColors.current.inkMuted,
        modifier = modifier.padding(top = Space.xl, bottom = Space.s).semantics { heading() },
    )
}

/**
 * Thumbnail rows leave room for their own controls. Plain links get a disclosure arrow.
 */
@Composable
fun ListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalAppColors.current
    val inset = LocalRowInset.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.rowMin)
            .rowBounds(inset)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = rowPadding(inset), vertical = Space.xs),
        verticalAlignment = if (trailing != null && isLargeText()) Alignment.Top else Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(Space.m))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = nameLines(), overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.inkMuted,
                    maxLines = nameLines(),
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.s))
            trailing()
        } else if (leading == null) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(Size.icon), tint = c.ink)
        }
    }
}

/** One-line note; [warning] switches to the warning ink and icon. */
@Composable
fun Notice(text: String, modifier: Modifier = Modifier, warning: Boolean = false, icon: ImageVector? = null) {
    val c = LocalAppColors.current
    val color = if (warning) c.warning else c.inkMuted
    Row(modifier.fillMaxWidth().padding(vertical = Space.s), verticalAlignment = Alignment.Top) {
        val glyph = icon ?: if (warning) Icons.Rounded.WarningAmber else null
        if (glyph != null) {
            Icon(glyph, contentDescription = null, tint = color, modifier = Modifier.padding(top = 1.dp).size(NOTICE_ICON))
            Spacer(Modifier.width(Space.s))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

/** Rows that belong together, on one rounded block of muted paper. */
@Composable
fun RowGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalAppColors.current
    CompositionLocalProvider(LocalRowInset provides Space.l) {
        Column(modifier.fillMaxWidth().clip(Shapes.card).background(c.surfaceMuted), content = content)
    }
}

/** One choice in a list of mutually exclusive options; the chosen one shows a check. */
@Composable
fun ChoiceRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    framed: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    val c = LocalAppColors.current
    val inset = LocalRowInset.current
    val on = framed && selected && enabled
    Row(
        modifier
            .fillMaxWidth()
            .then(if (framed) Modifier.padding(vertical = Space.xxs).clip(Shapes.row)
                .background(if (on) c.planTint else c.surface)
                .border(if (on) 2.dp else 1.dp, if (on) c.planInk else if (enabled) c.actionOutline else c.hairline, Shapes.row)
                else Modifier.rowBounds(inset))
            .heightIn(min = Size.rowMin)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            // A picture is as high as its row, so without room of its own it would touch the one of the next row.
            .padding(horizontal = rowPadding(inset), vertical = if (leading == null) 0.dp else Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(Space.m))
        }
        Column(Modifier.weight(1f).padding(vertical = Space.s)) {
            Text(label, style = if (framed) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                color = if (on) c.planInk else if (enabled) c.ink else c.inkMuted)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = if (on) c.planInk else c.inkMuted)
        }
        AnimatedVisibility(selected, enter = Motion.popIn, exit = Motion.popOut) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = if (on) c.planInk else c.ink, modifier = Modifier.size(Size.icon))
        }
    }
}

/** A row that only states something, as the version does; there is nothing to tap. */
@Composable
fun ValueRow(label: String, modifier: Modifier = Modifier, value: String? = null) {
    Row(
        modifier.fillMaxWidth().heightIn(min = Size.rowMin).padding(horizontal = LocalRowInset.current),
        verticalAlignment = Alignment.CenterVertically,
    ) { LabelAndValue(label, value) }
}

@Composable
fun SettingRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, value: String? = null) {
    val c = LocalAppColors.current
    val inset = LocalRowInset.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.rowMin)
            .then(if (inset == 0.dp) Modifier.padding(vertical = Space.xxs)
                .clip(Shapes.row).background(c.surface).border(1.dp, c.actionOutline, Shapes.row) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (inset == 0.dp) Space.m else inset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LabelAndValue(label, value, interactive = true)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = c.ink)
    }
}

/**
 * What a row is about and what it is set to, at the two ends of one line. A value too long for
 * that, as a place's name or anything in large text, stands below the label; both are whole.
 */
@Composable
private fun RowScope.LabelAndValue(label: String, value: String?, interactive: Boolean = false) {
    val c = LocalAppColors.current
    FlowRow(
        Modifier.weight(1f).padding(vertical = Space.s),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.padding(end = Space.m))
        if (value != null) Text(value, style = if (interactive) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
            color = if (interactive) c.ink else c.inkMuted)
    }
}

/** A setting that is on or off. A double tap counts once. */
@Composable
fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val isMeant = hasSettledOn(checked)
    val inset = LocalRowInset.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.rowMin)
            .rowBounds(inset)
            .toggleable(value = checked, role = Role.Switch, onValueChange = { now -> if (isMeant) onCheckedChange(now) })
            .padding(horizontal = rowPadding(inset)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.weight(1f).padding(vertical = Space.s))
        Spacer(Modifier.width(Space.m))
        Switch(
            checked = checked,
            onCheckedChange = null,
            // On is solid ink; off is an outline on paper, as shades of paper alone could hardly be told apart.
            colors = SwitchDefaults.colors(
                checkedTrackColor = c.ink,
                checkedThumbColor = c.onInk,
                checkedBorderColor = c.ink,
                uncheckedTrackColor = c.surface,
                uncheckedThumbColor = c.actionOutline,
                uncheckedBorderColor = c.actionOutline,
            ),
        )
    }
}

/**
 * On the bare card a pressed row shows as a rounded block reaching a little past its text; inside
 * a block of rows the block already gives the shape.
 */
private fun Modifier.rowBounds(inset: Dp): Modifier = if (inset == 0.dp) bleed(ROW_BLEED).clip(Shapes.row) else this

private fun rowPadding(inset: Dp): Dp = if (inset == 0.dp) ROW_BLEED else inset

/**
 * Lets what follows reach [amount] past both sides of its place. A row keeps its text on the
 * card's edge line while the wash under a finger has room around it.
 */
internal fun Modifier.bleed(amount: Dp): Modifier = layout { measurable, constraints ->
    val extra = amount.roundToPx() * 2
    val wider = if (constraints.hasBoundedWidth) {
        constraints.copy(minWidth = constraints.minWidth + extra, maxWidth = constraints.maxWidth + extra)
    } else {
        constraints
    }
    val placeable = measurable.measure(wider)
    val reach = if (constraints.hasBoundedWidth) extra else 0
    layout((placeable.width - reach).coerceAtLeast(0), placeable.height) { placeable.place(-reach / 2, 0) }
}
