package cn.anitabi.navigator.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.pressBack
import androidx.test.espresso.matcher.RootMatchers
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import cn.anitabi.navigator.ui.discovery.map.NativeTouch
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertTrue

/** Shows [content] as in a window of this size and text size, whatever the test device is like. */
internal fun ComposeContentTestRule.setContentIn(
    width: Dp,
    height: Dp,
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) = setContent { InWindow(width, height, fontScale, content) }

/** The window of [setContentIn], for a test that shows its content in another way. */
@Composable
internal fun InWindow(width: Dp, height: Dp, fontScale: Float, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
        AnitabiTheme {
            // The bars of the test device are no part of this window.
            Box(Modifier.requiredSize(width, height).consumeWindowInsets(WindowInsets.safeDrawing)) { content() }
        }
    }
}

/** The main button of a page that has just opened takes no tap for half a second: it may belong to the page before. */
internal fun ComposeTestRule.letButtonsSettle() {
    waitForIdle()
    mainClock.advanceTimeBy(1_000)
}

/**
 * A real tap where this node is on the screen. It goes to the window that lies on top there, as that of
 * a finger does; a click of a test goes to the node itself, whatever covers it.
 */
internal fun SemanticsNodeInteraction.tapOnScreen() {
    val node = fetchSemanticsNode()
    NativeTouch.jitteredTap(node.positionOnScreen + Offset(node.size.width / 2f, node.size.height / 2f))
}

/** Fails when the end of a text is missing. */
internal fun SemanticsNodeInteraction.assertIsWhole(): SemanticsNodeInteraction = apply {
    val layout = textLayout()
    assertTrue("Cut: ${layout.layoutInput.text}", (0 until layout.lineCount).none(layout::isLineEllipsized))
}

/** How the text of this node was laid out. */
internal fun SemanticsNodeInteraction.textLayout(): TextLayoutResult {
    val layouts = mutableListOf<TextLayoutResult>()
    performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
    return checkNotNull(layouts.singleOrNull()) { "There is no text to look at" }
}

/**
 * Presses Back in the dialog on top. A dialog gets the focus a moment after it is drawn; until then
 * Espresso picks the window below it, which will not have the focus again, and waits for that in vain.
 */
internal fun pressBackInDialog() {
    onView(isRoot()).inRoot(RootMatchers.isDialog()).perform(pressBack())
}

/** As for [pressBackInDialog], target the new window even while it is gaining focus. */
internal fun closeKeyboardInDialog() {
    onView(isRoot()).inRoot(RootMatchers.isDialog()).perform(closeSoftKeyboard())
}

/** A phone on which nothing can show a web page. */
internal object NoWebApp : UriHandler {
    override fun openUri(uri: String) = throw IllegalArgumentException("Nothing opens $uri")
}
