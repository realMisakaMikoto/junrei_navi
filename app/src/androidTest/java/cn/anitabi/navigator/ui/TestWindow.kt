package cn.anitabi.navigator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertTrue

/** Shows [content] as in a window of this size and text size, whatever the test device is like. */
internal fun ComposeContentTestRule.setContentIn(
    width: Dp,
    height: Dp,
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) = setContent {
    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
        AnitabiTheme {
            // The bars of the test device are no part of this window.
            Box(Modifier.requiredSize(width, height).consumeWindowInsets(WindowInsets.safeDrawing)) { content() }
        }
    }
}

/** Fails when the end of a text is missing. */
internal fun SemanticsNodeInteraction.assertIsWhole(): SemanticsNodeInteraction = apply {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    assertTrue("There is no text to look at", layouts.isNotEmpty())
    layouts.forEach { layout ->
        assertTrue("Cut: ${layout.layoutInput.text}", (0 until layout.lineCount).none(layout::isLineEllipsized))
    }
}
