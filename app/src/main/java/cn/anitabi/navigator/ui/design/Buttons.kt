package cn.anitabi.navigator.ui.design

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** How far a small round control gives way under a finger; more than a wide button, to be seen. */
private const val SMALL_PRESSED_SCALE = 0.9f
private val BUTTON_ICON = Size.icon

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

/** Secondary action on a separate piece of paper with a visible edge. */
@Composable
fun OutlineButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    warning: Boolean = false,
) {
    val c = LocalAppColors.current
    CapsuleButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        icon = icon,
        container = c.surface,
        content = if (!enabled) c.inkMuted else if (warning) c.warning else c.ink,
        border = BorderStroke(1.5.dp, if (!enabled) c.hairline else if (warning) c.warning else c.actionOutline),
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
    compact: Boolean = false,
    checked: Boolean? = null,
    shape: Shape = Shapes.pill,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val fill by animateColorAsState(container, Motion.fade(), label = "button fill")
    val ink by animateColorAsState(content, Motion.fade(), label = "button ink")
    val edge = if (focused) BorderStroke(3.dp, content) else border
    val input = if (checked == null) {
        Modifier.clickable(interaction, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        val ready = hasSettledOn(checked)
        Modifier.toggleable(checked, interaction, LocalIndication.current, enabled, Role.Checkbox) { if (ready) onClick() }
    }
    Row(
        modifier = modifier
            .pressScale(interaction)
            .defaultMinSize(minWidth = Size.touch, minHeight = if (compact) Size.touch else Size.button)
            .clip(shape)
            .background(fill)
            .then(if (edge != null) Modifier.border(edge, shape) else Modifier)
            .then(input)
            .padding(horizontal = if (compact) 10.dp else Space.l, vertical = if (compact) Space.s else Space.m),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(BUTTON_ICON))
            Spacer(Modifier.width(if (compact) Space.xxs else Space.s))
        }
        ControlLabel(text, ink, MaterialTheme.typography.titleMedium.copy(
            fontSize = if (compact) 17.sp else 18.sp, fontWeight = FontWeight.SemiBold,
        ))
    }
}

/** Keep the committed date, selection and next action in the same family of blues. */
internal val AppColors.planInk get() = if (isDark) Color(0xFF88C7FF) else Color(0xFF095B9E)
internal val AppColors.planFill get() = if (isDark) Color(0xFF206FAF) else Color(0xFF1168B7)
internal val AppColors.planTint get() = if (isDark) Color(0xFF1E364C) else Color(0xFFE0EFFF)
internal val AppColors.removalInk get() = if (isDark) Color(0xFFFF9A98) else Color(0xFFAA2637)

@Composable
internal fun PlanButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    icon: ImageVector? = null, secondary: Boolean = false,
) {
    val c = LocalAppColors.current
    val paint = when {
        !enabled -> c.capsule(false)
        secondary -> FillAndInk(c.planTint, c.planInk)
        else -> FillAndInk(c.planFill, Color.White)
    }
    CapsuleButton(text, onClick, modifier, enabled, icon, paint.fill, paint.ink, border = null,
        compact = secondary, shape = Shapes.row)
}

/** A compact secondary control. An explicit [color] keeps the backdrop of a picture or warning. */
@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color? = null,
    icon: ImageVector? = null,
    checked: Boolean? = null,
) {
    val c = LocalAppColors.current
    val paint = when {
        checked == true -> c.chip(true, enabled)
        color != null -> FillAndInk(Color.Transparent, color)
        !enabled -> FillAndInk(c.surfaceStrong, c.inkMuted)
        else -> FillAndInk(c.surface, c.ink)
    }
    CapsuleButton(
        text, onClick, modifier, enabled, icon, paint.fill, paint.ink,
        border = if (checked == true) null else BorderStroke(1.dp, if (enabled) color ?: c.actionOutline else c.hairline),
        compact = true, checked = checked,
    )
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
            .then(if (tint == null) Modifier.background(c.surface).border(1.dp, c.actionOutline, CircleShape) else Modifier)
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
    val edge by animateColorAsState(if (selected) color else c.actionOutline, Motion.fade(), label = "toggle edge")
    Box(
        modifier
            .size(Size.touch)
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
