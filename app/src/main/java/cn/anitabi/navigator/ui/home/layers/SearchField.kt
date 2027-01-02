package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.SearchCopy
import cn.anitabi.navigator.ui.design.IconAction
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space

/**
 * What is typed in one opening of the search. The field holds its own text: the input method may
 * still be composing the last letters, and a copy that comes back from somewhere else a moment
 * later would tear them apart. An input is new until the search is left or the screen is rebuilt.
 */
internal class SearchInput(val opening: String?, val text: TextFieldState, val isNew: Boolean = true)

/**
 * Brings back what was typed when the search is returned to, but not when it is opened anew. After
 * a restart of the app there is no [opening] yet, and what was typed before it comes back.
 */
internal fun searchInputSaver(opening: String?): Saver<SearchInput, Any> = listSaver<SearchInput, Any?>(
    save = { input -> listOf(input.opening, with(TextFieldState.Saver) { save(input.text) }) },
    restore = { (typedIn, text) ->
        if (opening != null && opening != typedIn) null
        else text?.let(TextFieldState.Saver::restore)?.let { SearchInput(typedIn as String?, it, isNew = false) }
    },
)

/**
 * The field to type into. Every new [opening] of the search starts with [text] and an open
 * keyboard; coming back to one leaves the keyboard closed, because then the results matter.
 */
@Composable
internal fun SearchField(opening: String?, text: String, onText: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val report by rememberUpdatedState(onText)
    val visible = LocalBook.current?.active == null
    val input = rememberSaveable(opening, saver = searchInputSaver(opening)) { SearchInput(opening, TextFieldState(text)) }
    fun openKeyboard() {
        focus.requestFocus()
        // Getting the focus opens the keyboard, but a field that has it already must ask for it.
        keyboard?.show()
    }
    LaunchedEffect(input) {
        // A covered search stays composed. Only a new, visible search may start an IME session.
        if (input.isNew && visible) openKeyboard()
        snapshotFlow { input.text.text.toString() }.collect { report(it) }
    }
    if (!visible) {
        // Disconnect the old input connection even on Android 8, while retaining text and cursor.
        Box(modifier.heightIn(min = Size.touch)) { Text(text, maxLines = 1) }
        return
    }
    BasicTextField(
        state = input.text,
        modifier = modifier.focusRequester(focus).testTag(TestTags.SEARCH_FIELD),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
        // The results are there while typing, so the keyboard's key only takes it away from above
        // them. Bangumi is asked only from its own row.
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { keyboard?.hide() },
        lineLimits = TextFieldLineLimits.SingleLine,
        cursorBrush = SolidColor(c.ink),
        decorator = { field ->
            SearchPill(input.text, onClear = { input.text.clearText(); openKeyboard() }, field)
        },
    )
}

/** The capsule around the field: a hint while it is empty, and a way to empty it once it is not. */
@Composable
private fun SearchPill(text: TextFieldState, onClear: () -> Unit, field: @Composable () -> Unit) {
    val c = LocalAppColors.current
    val empty = text.text.isEmpty()
    Row(
        Modifier.clip(Shapes.pill).background(c.surfaceMuted).border(1.dp, c.actionOutline, Shapes.pill)
            .heightIn(min = Size.touch).padding(start = Space.m, end = Space.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = c.ink, modifier = Modifier.size(Size.icon))
        Spacer(Modifier.width(Space.s))
        Box(Modifier.weight(1f)) {
            if (empty) {
                Text(
                    HomeCopy.SEARCH_HINT, style = MaterialTheme.typography.bodyLarge, color = c.inkMuted,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            field()
        }
        if (!empty) IconAction(Icons.Rounded.Close, SearchCopy.CLEAR, onClear)
    }
}
