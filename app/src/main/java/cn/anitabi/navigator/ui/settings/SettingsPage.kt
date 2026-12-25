package cn.anitabi.navigator.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.PageBar
import cn.anitabi.navigator.ui.design.PageTitle
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.takingNoTapAtFirst

private val CONTENT_MAX_WIDTH = 640.dp

/**
 * One full page of the settings: the way back, the page's name as the first thing that scrolls, then
 * what belongs to it. On a phone on its side all of it, the way back as well, keeps clear of the
 * cutout and of a navigation bar at the edge. What scrolls takes no tap in its first moment: a switch
 * may lie where the entry was that opened the page, and the second of two quick taps would turn it.
 */
@Composable
internal fun SettingsPage(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    listModifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxSize()
            .background(LocalAppColors.current.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    ) {
        PageBar(CommonCopy.BACK, onBack)
        Box(listModifier.takingNoTapAtFirst().fillMaxSize().verticalScroll(scroll), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .widthIn(max = CONTENT_MAX_WIDTH)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = Space.l, end = Space.l, bottom = Space.xxl),
            ) {
                PageTitle(title)
                content()
            }
        }
    }
}

/**
 * Stands under the rows where the phone could not keep a change. It is read out as well: the row
 * itself looks and sounds as if nothing had been tapped.
 */
@Composable
internal fun NotKeptNotice() =
    Notice(SettingsCopy.NOT_KEPT, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, warning = true)
