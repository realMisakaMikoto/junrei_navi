package cn.anitabi.navigator.ui.design

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.VisibilityThreshold
import cn.anitabi.navigator.ui.theme.DisplayNumeralStyle

private val NOTE_MIN_WIDTH = 160.dp

/** A note with the one thing that can be done about it, as "没加载出来" with "重试". */
@Composable
fun NoticeAction(
    text: String,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    warning: Boolean = false,
) {
    // Where the action would leave the note only a narrow column, it stands below instead.
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically) {
        Notice(text, Modifier.weight(1f).widthIn(min = NOTE_MIN_WIDTH), warning = warning)
        TextAction(action, onAction)
    }
}

/** What a list says when it has nothing to show: one sentence, and at most one way forward. */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(top = Space.xxl, bottom = Space.l),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = LocalAppColors.current.inkMuted,
            textAlign = TextAlign.Center,
        )
        if (action != null && onAction != null) OutlineButton(action, onAction)
    }
}

/**
 * The one large figure of a card, as "1.2 公里" or "2 小时 10 分": the numbers large and light,
 * the words beside them small. [text] is ordinary copy; whatever in it starts with a digit is
 * drawn large. It stays one piece of text, so it wraps and is read aloud as the sentence it is.
 */
@Composable
fun Figure(
    text: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    color: Color? = null,
    unitColor: Color? = null,
) {
    val c = LocalAppColors.current
    val ink = color ?: c.ink
    val unit = MaterialTheme.typography.titleMedium
    val figure = buildAnnotatedString {
        text.split(' ').filter(String::isNotEmpty).forEachIndexed { index, part ->
            if (index > 0) append(' ')
            val large = part.first().isDigit()
            val style = if (large) DisplayNumeralStyle.toSpanStyle().copy(color = ink) else SpanStyle(color = unitColor ?: c.inkMuted)
            withStyle(style) { append(part) }
        }
    }
    Column(modifier) {
        if (caption != null) Text(caption, style = MaterialTheme.typography.bodyMedium, color = c.inkMuted)
        // The line is as tall as the large numbers on it, wherever the small words fall.
        Text(figure, style = unit.copy(lineHeight = DisplayNumeralStyle.lineHeight))
    }
}

/**
 * How a row of a list arrives, leaves and finds its new place when the rows around it change:
 * it fades in and out, and [slides] the rest of the way unless something else moves it.
 */
// It starts a row's modifier from the list's own scope, the only place a row can be animated,
// so it cannot be an extension of Modifier as lint asks of other modifier factories.
@SuppressLint("ModifierFactoryExtensionFunction")
fun LazyItemScope.rowMotion(slides: Boolean = true): Modifier = Modifier.animateItem(
    fadeInSpec = Motion.fade(),
    placementSpec = if (slides) Motion.spatial(IntOffset.VisibilityThreshold) else null,
    fadeOutSpec = Motion.fade(),
)
