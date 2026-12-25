package cn.anitabi.navigator.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity

/** From this text size on a line holds so few characters that a layout has to make up for it. */
private const val LARGE_TEXT = 1.3f

private const val NAME_LINES = 2

@Composable
internal fun isLargeText(): Boolean = LocalDensity.current.fontScale >= LARGE_TEXT

/**
 * How many lines a name may take before it ends in "…". Large text gets one more, so a name that
 * is whole at the ordinary size stays whole. It does not get any number of them: in a low window
 * the list and the buttons below a header need their room too.
 */
@Composable
internal fun nameLines(): Int = if (isLargeText()) NAME_LINES + 1 else NAME_LINES
