package cn.anitabi.navigator.ui.design

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties

private val DIALOG_MIN_WIDTH = 280.dp
private val DIALOG_MAX_WIDTH = 520.dp
private val DIALOG_TEXT_LIMIT = 4_000.dp
private const val DIALOG_START_SCALE = 0.94f
private val MENU_MIN_WIDTH = 200.dp

/**
 * How high a menu floats above the page. It is a window of its own, with just enough room around
 * it for the shadow of something 8 dp high. The light comes from the top edge of the screen and
 * stretches shadows further down the page, so with more than this the shadow of a menu that opens
 * in the lower half ends in a straight line.
 */
private val MENU_SHADOW = 6.dp

/**
 * A question that needs an answer before anything else: a quiet sheet of paper with the title,
 * one sentence or a short list, and its actions at the bottom edge. It takes the same parts as
 * Material's alert dialog, so a caller only names what goes where. In its first moment it takes no
 * tap: the second of two on the button that asks would answer it, or send it away, before anybody
 * has read it.
 */
@Composable
fun InkDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    dismissOnClickOutside: Boolean = true,
    textScrollsItself: Boolean = false,
) {
    val c = LocalAppColors.current
    val isRead = hasSettledOn(Unit, comesWithPage = true)
    Dialog(onDismissRequest, DialogProperties(dismissOnClickOutside = dismissOnClickOutside && isRead)) {
        val shown = remember { MutableTransitionState(false).apply { targetState = true } }
        AnimatedVisibility(
            visibleState = shown,
            enter = fadeIn(Motion.fade()) + scaleIn(Motion.spatial(), initialScale = DIALOG_START_SCALE),
            exit = ExitTransition.None,
        ) {
            Surface(
                shape = Shapes.dialog,
                color = c.surface,
                contentColor = c.ink,
                border = BorderStroke(1.dp, c.hairline),
                modifier = modifier.widthIn(min = DIALOG_MIN_WIDTH, max = DIALOG_MAX_WIDTH).takingNoTapAtFirst(),
            ) {
                Column(Modifier.padding(start = Space.xxl, end = Space.xxl, top = Space.xxl, bottom = Space.l)) {
                    if (title != null) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                            Box(Modifier.semantics { heading() }) { title() }
                        }
                    }
                    if (text != null) {
                        if (title != null) Spacer(Modifier.height(Space.s))
                        DialogText(textScrollsItself, text)
                    }
                    Spacer(Modifier.height(Space.xl))
                    // Two long answers in large text go on two lines instead of squeezing each other.
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(Space.xxs),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

/**
 * What a dialog says. Text too long for the screen scrolls between the title and the answers.
 * Content that scrolls by itself would not bear endless room, so there is a limit far above it;
 * a long list says that it [scrollsItself] and gets the room there is.
 */
@Composable
private fun ColumnScope.DialogText(scrollsItself: Boolean, content: @Composable () -> Unit) {
    val room = Modifier.weight(1f, fill = false)
    CompositionLocalProvider(LocalContentColor provides LocalAppColors.current.inkMuted) {
        ProvideTextStyle(MaterialTheme.typography.bodyLarge) {
            Box(if (scrollsItself) room else room.verticalScroll(rememberScrollState()).heightIn(max = DIALOG_TEXT_LIMIT)) { content() }
        }
    }
}

/**
 * One answer of an [InkDialog]. The [primary] one is the ink capsule; a [warning] one keeps the
 * warning ink, for an answer that throws something away.
 */
@Composable
fun DialogAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    warning: Boolean = false,
) {
    val c = LocalAppColors.current
    val interaction = remember { MutableInteractionSource() }
    val paint = when {
        primary -> c.capsule(enabled)
        !enabled -> FillAndInk(c.surface, c.inkFaint)
        else -> FillAndInk(c.surface, if (warning) c.warning else c.ink)
    }
    Box(
        modifier
            .pressScale(interaction)
            .heightIn(min = Size.touch)
            .padding(vertical = 2.dp)
            .clip(Shapes.pill)
            .background(paint.fill)
            .clickable(interaction, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (primary) Space.xl else Space.m, vertical = Space.xs),
        contentAlignment = Alignment.Center,
    ) {
        ControlLabel(text, paint.ink)
    }
}

/**
 * A short list of things to do, opening from the control that asked for it. The second of two taps on
 * that control neither sends it away again nor presses what lies there: in a low window it opens over the control.
 */
@Composable
fun InkMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalAppColors.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier.widthIn(min = MENU_MIN_WIDTH),
        properties = PopupProperties(focusable = true, dismissOnClickOutside = hasSettledOn(expanded)),
        shape = Shapes.card,
        containerColor = c.surface,
        tonalElevation = 0.dp,
        shadowElevation = MENU_SHADOW,
        border = BorderStroke(1.dp, c.hairline),
    ) {
        Column(Modifier.takingNoTapAtFirst(), content = content)
    }
}

@Composable
fun InkMenuItem(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val c = LocalAppColors.current
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = Size.touch)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.l, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = c.inkMuted, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Space.m))
        }
        Text(text, style = MaterialTheme.typography.bodyLarge, color = c.ink)
    }
}
