package cn.anitabi.navigator.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationSearching
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags

private val buttonMinHeight = 48.dp

/** Primary action: solid ink capsule. One per card at most. */
@Composable
fun InkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val c = LocalAppColors.current
    CapsuleButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        icon = icon,
        container = if (enabled) c.ink else c.surfaceStrong,
        content = if (enabled) c.onInk else c.inkFaint,
        border = null,
    )
}

/** Secondary action: surface capsule with a hairline edge. */
@Composable
fun OutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val c = LocalAppColors.current
    CapsuleButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        icon = icon,
        container = c.surface,
        content = if (enabled) c.ink else c.inkFaint,
        border = BorderStroke(1.5.dp, c.hairline),
    )
}

@Composable
private fun CapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    icon: ImageVector?,
    container: Color,
    content: Color,
    border: BorderStroke?,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = Shapes.pill,
        color = container,
        contentColor = content,
        border = border,
        modifier = modifier.defaultMinSize(minHeight = buttonMinHeight),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Space.xl, vertical = Space.m),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Space.s))
            }
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Text-only action used in card headers ("清空", "取消", "完成"). */
@Composable
fun TextAction(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Box(
        modifier = modifier
            .clip(Shapes.pill)
            .heightIn(min = Size.iconButton)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.m),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = c.ink)
    }
}

@Composable
fun IconAction(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color? = null) {
    val c = LocalAppColors.current
    Box(
        modifier = modifier
            .size(Size.iconButton)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint ?: c.ink, modifier = Modifier.size(Size.icon))
    }
}

/** Card header: title, optional actions, optional close. */
@Composable
fun SheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    closeLabel: String? = null,
    onClose: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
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

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = LocalAppColors.current.ink,
        modifier = modifier.padding(top = Space.l, bottom = Space.xs).semantics { heading() },
    )
}

@Composable
fun WorkDot(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(14.dp)
            .border(2.dp, LocalAppColors.current.surface, CircleShape)
            .padding(2.dp)
            .background(color, CircleShape),
    )
}

/** Work capsule: work color dot, name, optional count. */
@Composable
fun WorkChip(name: String, color: Color, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null) {
    val c = LocalAppColors.current
    Surface(
        onClick = onClick,
        shape = Shapes.pill,
        color = c.surface,
        border = BorderStroke(1.dp, c.hairline),
        modifier = modifier.heightIn(min = Size.chip),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
            WorkDot(color)
            Spacer(Modifier.width(Space.s))
            Text(name, style = MaterialTheme.typography.bodyMedium, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (count != null) {
                Spacer(Modifier.width(Space.xs))
                Text(count.toString(), style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            }
        }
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

/** Two-to-four option segmented control on a muted track. */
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
    Row(
        modifier.fillMaxWidth().padding(vertical = Space.s).clip(Shapes.pill).background(c.surfaceMuted).padding(3.dp),
    ) {
        options.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = Size.chip)
                    .then(if (on) Modifier.shadow(1.dp, Shapes.pill) else Modifier)
                    .clip(Shapes.pill)
                    .background(if (on) c.surface else Color.Transparent)
                    .selectable(selected = on, enabled = enabled, role = Role.Tab, onClick = { onSelect(index) })
                    .then(if (optionTag != null) Modifier.testTag(optionTag(index)) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    color = if (on) c.ink else c.inkMuted,
                )
            }
        }
    }
}

/**
 * List row with an optional leading thumbnail and trailing control. When
 * [selectedColor] is set the row is tinted in that work color with a border.
 */
@Composable
fun ListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    selectedColor: Color? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = LocalAppColors.current
    val tint = selectedColor?.copy(alpha = SELECTED_ROW_TINT_ALPHA) ?: Color.Transparent
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.rowMin)
            .clip(Shapes.row)
            .background(tint)
            .then(if (selectedColor != null) Modifier.border(1.5.dp, selectedColor, Shapes.row) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = Space.s, vertical = Space.xs),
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

/** Round add/added toggle shown at the end of a spot row. */
@Composable
fun AddToggle(selected: Boolean, color: Color, label: String, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Box(
        modifier
            .size(Size.iconButton)
            .clip(CircleShape)
            .background(if (selected) color else c.surface)
            .border(1.5.dp, if (selected) color else c.hairline, CircleShape)
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (selected) Icons.Rounded.Check else Icons.Rounded.Add,
            contentDescription = null,
            tint = if (selected) Color.White else c.ink,
            modifier = Modifier.size(20.dp),
        )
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
            Icon(glyph, contentDescription = null, tint = color, modifier = Modifier.padding(top = 1.dp).size(18.dp))
            Spacer(Modifier.width(Space.s))
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}

/**
 * Floating map controls: locate and layers in one vertical capsule. A non-null
 * [locatingDescription] shows the locate control as busy, without an endless animation.
 */
@Composable
fun MapControls(
    locateLabel: String,
    layersLabel: String,
    onLocate: () -> Unit,
    onLayers: () -> Unit,
    modifier: Modifier = Modifier,
    locatingDescription: String? = null,
) {
    val c = LocalAppColors.current
    val locateModifier = Modifier.size(Size.touch).testTag(TestTags.MAP_LOCATE).let { base ->
        if (locatingDescription == null) base else base.semantics { stateDescription = locatingDescription }
    }
    Surface(shape = Shapes.pill, color = c.surface, shadowElevation = 2.dp, modifier = modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            IconAction(
                if (locatingDescription == null) Icons.Rounded.MyLocation else Icons.Rounded.LocationSearching,
                locateLabel, onLocate, locateModifier,
                tint = if (locatingDescription == null) null else c.location,
            )
            HorizontalDivider(Modifier.width(28.dp), color = c.hairline)
            IconAction(Icons.Rounded.Layers, layersLabel, onLayers, Modifier.size(Size.touch).testTag(TestTags.MAP_LAYERS))
        }
    }
}

/** "行程 · N" capsule floating above the card. */
@Composable
fun TripPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Surface(onClick = onClick, shape = Shapes.pill, color = c.ink, contentColor = c.onInk, shadowElevation = 2.dp, modifier = modifier.height(Size.pill)) {
        Row(Modifier.padding(start = Space.m, end = Space.l), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Route, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.s))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Short status capsule shown at the top of the map. */
@Composable
fun ToastCapsule(text: String, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Surface(shape = Shapes.pill, color = c.ink, contentColor = c.onInk, modifier = modifier) {
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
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
) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Size.rowMin)
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(vertical = Space.s)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, color = if (enabled) c.ink else c.inkFaint)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            }
            if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = c.ink, modifier = Modifier.size(Size.icon))
        }
        HorizontalDivider(color = c.hairline)
    }
}

@Composable
fun SettingRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, value: String? = null) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Size.rowMin).clickable(role = Role.Button, onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.weight(1f))
            if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = c.inkFaint)
        }
        HorizontalDivider(color = c.hairline)
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Size.rowMin).toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, modifier = Modifier.weight(1f))
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = c.ink, checkedThumbColor = c.onInk, checkedBorderColor = c.ink),
            )
        }
        HorizontalDivider(color = c.hairline)
    }
}
