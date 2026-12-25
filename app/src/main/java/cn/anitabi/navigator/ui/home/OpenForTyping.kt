package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import cn.anitabi.navigator.ui.discovery.PanelDetent

/**
 * The keyboard is taller than a card that is not fully open, and would cover the field and all it
 * finds. So the card opens fully when somebody starts to type, and only then: whoever takes it
 * down again puts the keyboard away with the same finger.
 */
@Composable
internal fun OpenForTyping(isTyping: Boolean, onDetent: (PanelDetent) -> Unit) {
    LaunchedEffect(isTyping) { if (isTyping) onDetent(PanelDetent.EXPANDED) }
}

/** Whether the keyboard takes room from the window, which one that floats or has real keys does not. */
@Composable
internal fun isKeyboardUp(): Boolean {
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    // It comes up step by step, and only whether it is there matters.
    val isUp by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    return isUp
}
