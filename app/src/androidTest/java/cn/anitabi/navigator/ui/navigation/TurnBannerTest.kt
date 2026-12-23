package cn.anitabi.navigator.ui.navigation

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.assertIsWhole
import cn.anitabi.navigator.ui.setContentIn
import cn.anitabi.navigator.ui.textLayout
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The banner on its own, without the map it floats on. */
class TurnBannerTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun whatComesWithATurnIsSmallAndShort() = assertTurnComesFirst(fontScale = 1f)

    @Test
    fun whatComesWithATurnIsShortInLargeTextToo() = assertTurnComesFirst(fontScale = 2f)

    private fun assertTurnComesFirst(fontScale: Float) {
        val banner = NavigationBanner(BannerSign.Turn(TurnKind.LEFT), "120 米", TURN, more = MORE, then = TurnKind.RIGHT)
        composeRule.setContentIn(360.dp, 760.dp, fontScale) { TurnBanner(banner) }

        val turn = composeRule.onNodeWithText(TURN, useUnmergedTree = true).assertIsWhole()
        val more = composeRule.onNodeWithText(MORE.joinToString(" · "), useUnmergedTree = true)
        assertTrue("It stands below the turn", more.getUnclippedBoundsInRoot().top >= turn.getUnclippedBoundsInRoot().bottom)
        assertTrue("It takes two lines at the most", more.textLayout().lineCount <= 2)
        assertTrue("It is smaller than the turn", more.textSize() < turn.textSize())
        composeRule.onNodeWithTag(TestTags.NAVIGATION_BANNER).assertContentDescriptionContains(MORE.last(), substring = true)
    }

    private fun SemanticsNodeInteraction.textSize(): Float = textLayout().layoutInput.style.fontSize.value

    private companion object {
        const val TURN = "左转，进入合成大道北段"

        /** More than two lines hold at any text size. */
        val MORE = listOf("前方施工，请按现场的标志绕行", "部分路段是收费道路", "经过合成便利店（路左侧 100 米）", "经过合成公园（路右侧 250 米）", "目的地在左侧")
    }
}
