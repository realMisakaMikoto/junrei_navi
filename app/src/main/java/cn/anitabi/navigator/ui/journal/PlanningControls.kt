package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.*

@Composable
internal fun PlanningForm(
    header: (@Composable () -> Unit)? = null, footer: @Composable () -> Unit, content: LazyListScope.() -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Keep the confirm action in reach. In a very short window the list must still fit a tap target.
        val large = isLargeText()
        val pinHeader = maxHeight >= if (large) 310.dp else 250.dp
        val pinFooter = maxHeight >= if (large) 184.dp else 152.dp
        Column {
            if (pinHeader) header?.invoke()
            Box(Modifier.weight(1f)) {
                BookList {
                    if (!pinHeader && header != null) item { header() }
                    content()
                    if (!pinFooter) item { footer() }
                }
            }
            if (pinFooter) Box(Modifier.padding(vertical = Space.s)) { footer() }
        }
    }
}

/** Keep related short fields together. Wide text gets the full line. */
@Composable
internal fun PlanningPair(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (isLargeText() || maxWidth < 300.dp) {
            Column { first(); second() }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                Box(Modifier.weight(1f)) { first() }
                Box(Modifier.weight(1f)) { second() }
            }
        }
    }
}

@Composable
internal fun PlanValue(label: String, value: String, icon: ImageVector, onClick: () -> Unit) {
    val c = LocalAppColors.current
    Column(Modifier.fillMaxWidth().padding(vertical = Space.xxs).clip(Shapes.row).background(c.surfaceMuted)
        .border(1.dp, c.actionOutline, Shapes.row).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = Space.m, vertical = Space.s)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xxs)) {
            Icon(icon, null, Modifier.size(Size.icon), tint = c.ink)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = c.ink)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(Size.icon), tint = c.ink)
        }
        Text(value, style = MaterialTheme.typography.titleMedium, color = c.ink)
    }
}

/** A destination with room for the full trip name or address and an explicit way in. */
@Composable
internal fun PlanLink(
    title: String, subtitle: String, icon: ImageVector, onClick: () -> Unit,
    modifier: Modifier = Modifier, featured: Boolean = false,
) {
    val c = LocalAppColors.current
    Row(
        modifier.fillMaxWidth().padding(vertical = Space.xxs).clip(Shapes.row).background(c.surface)
            .border(1.dp, c.actionOutline, Shapes.row)
            .clickable(role = Role.Button, onClick = onClick).padding(Space.m),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Box(Modifier.size(40.dp).background(if (featured) c.ink else c.surfaceMuted, Shapes.thumb),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(Size.icon), tint = if (featured) c.onInk else c.ink)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.ink)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(Size.icon), tint = c.ink)
    }
}

/** Exclusive presets. A custom number of minutes may leave every preset unselected. */
@Composable
internal fun PlanChoices(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = LocalAppColors.current
    val large = isLargeText()
    val columns = when {
        LocalDensity.current.fontScale >= 1.8f && labels.size == 3 -> 1
        labels.size > 3 -> 2
        else -> labels.size
    }
    Column(Modifier.fillMaxWidth().selectableGroup().padding(vertical = Space.xxs),
        verticalArrangement = Arrangement.spacedBy(Space.s)) {
        labels.indices.chunked(columns).forEach { group ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                group.forEach { index ->
                    val on = index == selected
                    val ink = if (on) c.onInk else c.ink
                    Row(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = Size.touch)
                            .clip(Shapes.row).background(if (on) c.ink else c.surface)
                            .border(1.dp, if (on) c.ink else c.actionOutline, Shapes.row)
                            .selectable(on, role = Role.RadioButton) { onSelect(index) }
                            .padding(horizontal = Space.xxs, vertical = Space.s),
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (large && columns > 1 && labels.size > 2) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(if (on) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                    null, Modifier.size(Size.icon), tint = ink)
                                ControlLabel(labels[index], ink)
                            }
                        } else {
                            if (on) Icon(Icons.Rounded.Check, null, Modifier.size(Size.icon), tint = ink)
                            ControlLabel(labels[index], ink)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PickAction(on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, available: Boolean = true) {
    TextAction(when {
        !available -> "已添加"
        on -> "已选"
        else -> "选取"
    }, onClick, modifier, enabled = available, icon = if (on || !available) Icons.Rounded.Check else Icons.Rounded.Add,
        checked = on || !available)
}

@Composable
internal fun SelectAllAction(all: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val ready = hasSettledOn(all)
    TextAction(if (all) "取消全选" else "全选", { if (ready) onClick() }, enabled = enabled,
        icon = if (all) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll)
}
