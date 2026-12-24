package cn.anitabi.navigator.ui.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** How far a small round control gives way under a finger; more than a wide button, to be seen. */
private const val SMALL_PRESSED_SCALE = 0.9f
private val BUTTON_ICON = 20.dp
private val TOGGLE_CIRCLE = 44.dp

/** The words on a control. In large text they go on in a second line of about the same length; none are cut off. */
@Composable
internal fun ControlLabel(text: String, color: Color, style: TextStyle = MaterialTheme.typography.labelLarge) {
    Text(text, color = color, textAlign = TextAlign.Center, style = style.copy(lineBreak = LineBreak.Heading))
}

/** Primary action: solid ink capsule. One per card at most. */
@Composable
fun InkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
) {
    val paint = LocalAppColors.current.capsule(enabled)
    CapsuleButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        icon = icon,
        container = paint.fill,
        content = paint.ink,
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
        border = BorderStroke(1.dp, c.hairline),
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
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(container, Motion.fade(), label = "button fill")
    val ink by animateColorAsState(content, Motion.fade(), label = "button ink")
    Row(
        modifier = modifier
            .pressScale(interaction)
            .defaultMinSize(minHeight = Size.button)
            .clip(Shapes.pill)
            .background(fill)
            .then(if (border != null) Modifier.border(border, Shapes.pill) else Modifier)
            .clickable(interaction, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.xl, vertical = Space.m),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(BUTTON_ICON))
            Spacer(Modifier.width(Space.s))
        }
        ControlLabel(text, ink)
    }
}

/** Text-only action used in card headers ("清空", "取消", "完成"). [color] is for one that sits on a picture. */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color? = null,
) {
    val c = LocalAppColors.current
    val interaction = remember { MutableInteractionSource() }
    val ink by animateColorAsState(if (enabled) color ?: c.ink else c.inkFaint, Motion.fade(), label = "action ink")
    Box(
        modifier = modifier
            .pressScale(interaction)
            .clip(Shapes.pill)
            .heightIn(min = Size.touch)
            .clickable(interaction, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.m, vertical = Space.xxs),
        contentAlignment = Alignment.Center,
    ) {
        ControlLabel(text, ink)
    }
}

@Composable
fun IconAction(icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color? = null) {
    val c = LocalAppColors.current
    val interaction = remember { MutableInteractionSource() }
    val ink by animateColorAsState(tint ?: c.ink, Motion.fade(), label = "icon ink")
    Box(
        modifier = modifier
            .size(Size.touch)
            .pressScale(interaction, SMALL_PRESSED_SCALE)
            .clip(CircleShape)
            .clickable(interaction, LocalIndication.current, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(Size.icon))
    }
}

/**
 * Round add/added toggle shown at the end of a spot row. The plus turns into a check as the
 * circle fills with the work's color, and the phone answers with a light tick. A double tap adds.
 */
@Composable
fun AddToggle(selected: Boolean, color: Color, label: String, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val isMeant = hasSettledOn(selected)
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val added by animateFloatAsState(if (selected) 1f else 0f, Motion.control(), label = "added")
    val fill by animateColorAsState(if (selected) color else c.surface, Motion.fade(), label = "toggle fill")
    val edge by animateColorAsState(if (selected) color else c.hairline, Motion.fade(), label = "toggle edge")
    Box(
        modifier
            .size(TOGGLE_CIRCLE)
            .pressScale(interaction, SMALL_PRESSED_SCALE)
            .clip(CircleShape)
            .background(fill)
            .border(1.5.dp, edge, CircleShape)
            .toggleable(
                value = selected,
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Checkbox,
                onValueChange = { now ->
                    if (isMeant) {
                        haptics.performHapticFeedback(if (now) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                        onToggle()
                    }
                },
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Add,
            contentDescription = null,
            tint = c.ink,
            modifier = Modifier.size(BUTTON_ICON).graphicsLayer {
                alpha = 1f - added
                rotationZ = 90f * added
            },
        )
        Icon(
            Icons.Rounded.Check,
            contentDescription = null,
            // A work's color is chosen to stand out from the paper, so paper stands out on it too.
            tint = c.surface,
            modifier = Modifier.size(BUTTON_ICON).graphicsLayer {
                alpha = added
                scaleX = 0.6f + 0.4f * added
                scaleY = 0.6f + 0.4f * added
            },
        )
    }
}
