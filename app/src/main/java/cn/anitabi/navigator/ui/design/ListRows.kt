package cn.anitabi.navigator.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags

private val HEADER_MIN_HEIGHT = 52.dp
private val NOTICE_ICON = 18.dp

/** In the largest text size a value may have room for three characters on a line, and still has to say all of it. */
private const val VALUE_MAX_LINES = 5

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
        Row(Modifier.fillMaxWidth().heightIn(min = HEADER_MIN_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
            if (color != null) {
                WorkDot(color)
                Spacer(Modifier.width(Space.s))
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                color = c.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            actions()
            if (onClose != null && closeLabel != null) IconAction(Icons.Rounded.Close, closeLabel, onClose, Modifier.testTag(TestTags.SHEET_CLOSE))
        }
        if (subtitle != null) {
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted, modifier = Modifier.padding(bottom = Space.s))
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
 * List row with an optional leading thumbnail and trailing control. Rows are told apart by the
 * space between them, never by a line. The row itself stays plain; its trailing control shows
 * what is chosen.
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
            .clickable(onClick = onClick)
            .padding(horizontal = rowPadding(inset), vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(Space.m))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(Space.s))
            trailing()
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
    leading: (@Composable () -> Unit)? = null,
) {
    val c = LocalAppColors.current
    val inset = LocalRowInset.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.rowMin)
            .rowBounds(inset)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = rowPadding(inset)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(Space.m))
        }
        Column(Modifier.weight(1f).padding(vertical = Space.s)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (enabled) c.ink else c.inkFaint)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
        }
        AnimatedVisibility(selected, enter = Motion.popIn, exit = Motion.popOut) {
            Icon(Icons.Rounded.Check, contentDescription = null, tint = c.ink, modifier = Modifier.size(Size.icon))
        }
    }
}

/** A row that only states something, as the version does; there is nothing to tap. */
@Composable
fun ValueRow(label: String, modifier: Modifier = Modifier, value: String? = null) {
    val c = LocalAppColors.current
    Row(
        modifier.fillMaxWidth().heightIn(min = Size.rowMin).padding(horizontal = LocalRowInset.current),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = c.ink,
            modifier = (if (value == null) Modifier.weight(1f) else Modifier).padding(vertical = Space.s),
        )
        if (value != null) {
            // The label is short; a long value, as a server's name, wraps instead of pushing it out.
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkMuted,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f).padding(start = Space.m, top = Space.s, bottom = Space.s),
            )
        }
    }
}

@Composable
fun SettingRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, value: String? = null) {
    val c = LocalAppColors.current
    val inset = LocalRowInset.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.rowMin)
            .rowBounds(inset)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = rowPadding(inset)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The label is short and says what the row is; a long value, as a place's name, gives way.
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = c.ink,
            modifier = (if (value == null) Modifier.weight(1f) else Modifier).padding(vertical = Space.s),
        )
        if (value != null) {
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkMuted,
                textAlign = TextAlign.End,
                maxLines = VALUE_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = Space.m, top = Space.s, bottom = Space.s),
            )
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = c.inkFaint)
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val inset = LocalRowInset.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.rowMin)
            .rowBounds(inset)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = rowPadding(inset)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.weight(1f).padding(vertical = Space.s))
        Spacer(Modifier.width(Space.m))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = c.ink,
                checkedThumbColor = c.onInk,
                checkedBorderColor = c.ink,
                uncheckedTrackColor = c.surfaceStrong,
                uncheckedThumbColor = c.surface,
                uncheckedBorderColor = c.surfaceStrong,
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
