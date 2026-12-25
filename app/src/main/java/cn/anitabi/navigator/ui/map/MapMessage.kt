package cn.anitabi.navigator.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Space

/** On a wide screen a message stays one short block. */
private val MESSAGE_MAX_WIDTH = 360.dp

/**
 * What is said in place of a map that cannot be shown, in the middle of the part that is left to
 * look at: [padding] is what the card, the banner and the bars at the sides cover of it.
 */
@Composable
internal fun MapMessage(padding: PaddingValues, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val direction = LocalLayoutDirection.current
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        modifier.fillMaxSize().background(LocalAppColors.current.surfaceMuted).padding(
            start = padding.calculateStartPadding(direction),
            top = maxOf(padding.calculateTopPadding(), statusBar),
            end = padding.calculateEndPadding(direction),
            bottom = padding.calculateBottomPadding(),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            // With large text it can be taller than what the card leaves.
            Modifier.widthIn(max = MESSAGE_MAX_WIDTH).verticalScroll(rememberScrollState()).padding(Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.m),
            content = content,
        )
    }
}
