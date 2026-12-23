package cn.anitabi.navigator.ui.map

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.MapCopy
import cn.anitabi.navigator.ui.copy.RouteMapCopy
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.setContentIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What is said in place of a map has to stand where the card leaves it in sight. */
class MapMessageTest {
    @get:Rule val composeRule = createComposeRule()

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
