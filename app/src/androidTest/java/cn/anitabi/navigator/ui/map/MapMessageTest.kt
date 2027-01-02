package cn.anitabi.navigator.ui.map

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.assertIsWhole
import cn.anitabi.navigator.ui.captureFrontendReview
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.MapCopy
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.setContentIn
import cn.anitabi.navigator.ui.textLayout
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What is said in place of a map has to stand where the card leaves it in sight. */
class MapMessageTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun compactCreditsKeepAFullTouchTargetAndAContrastingLogoInBothThemes() {
        var theme by mutableStateOf(AppAppearance.LIGHT)
        var opens = 0
        composeRule.setContent {
            AnitabiTheme(theme) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) {
                    MapCredits(true, { opens++ })
                }
            }
        }
        val button = composeRule.onNodeWithTag("map-credits")
        val bounds = button.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$bounds", bounds.width <= 260.dp && bounds.height >= 48.dp)
        val words = composeRule.onNodeWithText("© Mapbox · 改进地图\n© OpenStreetMap", useUnmergedTree = true)
        assertEquals(2, words.assertIsWhole().textLayout().lineCount)
        assertTrue(words.getUnclippedBoundsInRoot().height <= 28.dp)
        val logo = composeRule.onNodeWithContentDescription("Mapbox", useUnmergedTree = true)
        fun checkLogo(dark: Boolean) {
            button.captureFrontendReview(if (dark) "credits-dark" else "credits-light")
            val pixels = logo.assertIsDisplayed().captureToImage().toPixelMap()
            assertTrue(pixels.height >= 30)
            assertEquals(dark, pixels[0, 0].luminance() < .2f)
            assertTrue((0 until pixels.width).any { x ->
                val ink = pixels[x, pixels.height / 2].luminance()
                if (dark) ink > .8f else ink < .2f
            })
        }
        checkLogo(false)
        composeRule.runOnIdle { theme = AppAppearance.DARK }
        checkLogo(true)
        button.performTouchInput { click(Offset(center.x, 2f)) }
        composeRule.runOnIdle { assertEquals(1, opens) }
    }

    @Test
    fun bothSourceLinesFitBetweenTheStatusBarAndTheExpandedCard() {
        composeRule.setContentIn(360.dp, 32.dp) { MapCredits(false, {}) }
        val text = composeRule.onNodeWithText("OpenFreeMap · © OpenMapTiles\n© OpenStreetMap", useUnmergedTree = true)
        val layout = text.assertIsDisplayed().assertIsWhole().textLayout()
        assertTrue(!layout.didOverflowHeight)
    }

    @Test
    fun largeCreditsWrapWithoutDroppingSourcesWhenSwitchingOffline() {
        var online by mutableStateOf(true)
        composeRule.setContentIn(320.dp, HEIGHT, fontScale = 2f) {
            MapCredits(online, {})
        }
        fun checkSources(text: String) {
            val words = composeRule.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
            val layout = words.assertIsWhole().textLayout()
            // The semantics paragraph can span the whole constraint. Check the actual lines.
            assertTrue(!layout.didOverflowHeight)
            assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) {
                val right = layout.getLineRight(line)
                assertTrue("$text line $line ends at $right in ${layout.size}",
                    layout.getLineLeft(line) >= 0f && right <= layout.size.width)
            }
        }
        checkSources("© Mapbox · 改进地图\n© OpenStreetMap")
        val logo = composeRule.onNodeWithContentDescription("Mapbox", useUnmergedTree = true)
        val label = composeRule.onNodeWithText("© Mapbox", substring = true, useUnmergedTree = true)
        assertTrue(logo.getUnclippedBoundsInRoot().bottom <= label.getUnclippedBoundsInRoot().top)
        composeRule.runOnIdle { online = false }
        composeRule.onNodeWithContentDescription("Mapbox", useUnmergedTree = true).assertDoesNotExist()
        checkSources("OpenFreeMap · © OpenMapTiles\n© OpenStreetMap")
    }

    @Test
    fun creditsFollowTheSheetAndClearButtonsWithoutLosingTheirAction() {
        var bottom by mutableStateOf(72.dp)
        var obstacles by mutableStateOf(emptyList<ScreenRect>())
        var opens = 0
        composeRule.setContentIn(WIDTH, HEIGHT) {
            Box(Modifier.fillMaxSize().testTag(WINDOW)) {
                MapCreditStrip(true, PaddingValues(start = 24.dp, end = 8.dp, bottom = bottom), obstacles) { opens++ }
            }
        }
        val window = composeRule.onNodeWithTag(WINDOW).getUnclippedBoundsInRoot()
        val credit = composeRule.onNodeWithTag("map-credits")
        fun checkPosition(edge: Int) {
            val bounds = credit.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("$bounds in $window", bounds.left >= window.left + 24.dp && bounds.right <= window.right - 8.dp)
            assertTrue("$bounds above $edge", bounds.bottom <= window.top + edge.dp && bounds.bottom >= window.top + (edge - 10).dp)
        }
        checkPosition(568)
        composeRule.runOnIdle { bottom = 312.dp }
        checkPosition(328)
        composeRule.runOnIdle { obstacles = listOf(ScreenRect(50f, 260f, 190f, 320f)) }
        checkPosition(260)
        credit.performClick()
        composeRule.runOnIdle { assertEquals(1, opens); obstacles = emptyList() }
        checkPosition(328)
    }

    @Test
    fun aRouteThatCannotBeDrawnSaysSoBesideAndAboveTheCard() {
        composeRule.setContentIn(WIDTH, HEIGHT) {
            Box(Modifier.fillMaxSize().testTag(WINDOW)) {
                RouteMap(content = null, Modifier.fillMaxSize(), PaddingValues(start = 60.dp, end = 40.dp, bottom = 340.dp))
            }
        }
        val window = composeRule.onNodeWithTag(WINDOW).getUnclippedBoundsInRoot()
        val words = composeRule.onNodeWithText(RouteMapCopy.UNAVAILABLE).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("$words in $window", words.bottom <= window.bottom - 340.dp)
        assertTrue("$words in $window", words.left >= window.left + 60.dp && words.right <= window.right - 40.dp)
    }

    @Test
    fun largeTextStillLeadsToTheButton() {
        var retries = 0
        composeRule.setContentIn(WIDTH, HEIGHT, fontScale = 2f) {
            MapMessage(PaddingValues(bottom = HEIGHT - 200.dp)) {
                repeat(3) { Text(MapCopy.KEPT) }
                OutlineButton(CommonCopy.RETRY, { retries++ })
            }
        }
        composeRule.onNodeWithText(CommonCopy.RETRY).performScrollTo().assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(1, retries) }
    }

    private companion object {
        val WIDTH = 360.dp
        val HEIGHT = 640.dp
        const val WINDOW = "window"
    }
}
