package cn.anitabi.navigator.ui.sheet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The card on its own, with a header and nothing else in it. */
class SheetScaffoldTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var layer by mutableStateOf("home")
    private var header by mutableStateOf(160.dp)

    /** All the map was told about the card, from the first frame on. */
    private val told = mutableListOf<SheetInsets>()

    @Test fun aNewSmallCardIsAsTallAsItsHeaderAtOnceAndTellsTheMapNoOtherHeight() {
        composeRule.mainClock.autoAdvance = false
        show()
        composeRule.mainClock.advanceTimeBy(A_FEW_FRAMES)
        val first = height(TestTags.SHEET)
        assertEquals(header.value, height(HEADER).value, 1f)

        composeRule.mainClock.advanceTimeBy(3_000)
        assertEquals("it does not grow afterwards", height(TestTags.SHEET).value, first.value, 1f)
        assertEquals(listOf(0f, first.value), told.map { it.settledBottom.value }.distinct().map { Math.round(it).toFloat() })
    }

    @Test fun aHeaderThatGrowsIsMeasuredInFullWhileTheCardIsStillLower() {
        show()
        composeRule.waitForIdle()
        val before = height(TestTags.SHEET)
        composeRule.mainClock.autoAdvance = false
        composeRule.runOnUiThread { header += GROWTH }
        composeRule.mainClock.advanceTimeBy(A_FEW_FRAMES)
        assertTrue("the card has not got there yet", height(TestTags.SHEET) < before + GROWTH)
        assertEquals(header.value, height(HEADER).value, 1f)

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertEquals((before + GROWTH).value, height(TestTags.SHEET).value, 1f)
    }

    @Test fun aLayerWhoseHeaderIsAsTallAsTheLastOneIsToldToTheMapAsWell() {
        show()
        composeRule.waitForIdle()
        val before = told.last()
        composeRule.runOnUiThread { layer = "work" }
        composeRule.waitForIdle()
        assertEquals(before.copy(settledKey = "work"), told.last())
    }

    @Test fun aLayerIsNeverToldToTheMapWithTheHeightOfTheOneBefore() {
        show()
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            layer = "work"
            header -= SHRINKAGE
        }
        composeRule.waitForIdle()
        val heights = told.filter { it.settledKey == "work" }.map { it.settledBottom.value }.distinct()
        assertEquals("$heights", 1, heights.size)
        assertEquals(height(TestTags.SHEET).value, heights.single(), 1f)
    }

    private fun height(tag: String): Dp = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { it.bottom - it.top }

    private fun show() = composeRule.setContent {
        CompositionLocalProvider(LocalDensity provides Density(1f)) {
            AnitabiTheme(appearance = AppAppearance.LIGHT) {
                Box(Modifier.requiredSize(360.dp, 720.dp)) {
                    SheetScaffold(
                        detent = PanelDetent.COLLAPSED,
                        onDetentChange = {},
                        mediumRatio = 0.5f,
                        wide = false,
                        layerKey = layer,
                        background = { insets -> SideEffect { told += insets } },
                        header = headerOf(header),
                        body = bodyOf(layer),
                    )
                }
            }
        }
    }

    // Made outside composition, as the parts of every layer are: only so is the one that leaves still drawn.
    private fun headerOf(height: Dp): @Composable ColumnScope.() -> Unit =
        { Box(Modifier.fillMaxWidth().height(height).testTag(HEADER)) }

    private fun bodyOf(layer: String): @Composable ColumnScope.() -> Unit = { Box(Modifier.testTag(layer)) }

    private companion object {
        const val HEADER = "header"
        val GROWTH = 80.dp
        val SHRINKAGE = 70.dp

        /** Enough to measure a header and to draw the card for it, and too short for a movement to end. */
        const val A_FEW_FRAMES = 100L
    }
}
