package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.pressBackInDialog
import cn.anitabi.navigator.ui.tapOnScreen
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The one question that comes up by itself and is asked only once. */
class BaiduLocationQuestionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val answers = mutableListOf<Boolean>()

    @Before
    fun ask() {
        composeRule.setContent {
            AnitabiTheme {
                Box(Modifier.fillMaxSize().safeDrawingPadding()) { Box(Modifier.align(Alignment.TopCenter).size(16.dp).testTag(BESIDE)) }
                BaiduLocationQuestion { answers += it }
            }
        }
        composeRule.letButtonsSettle()
    }

    @Test
    fun aTapBesideItIsNoAnswerAndBackIsANo() {
        composeRule.onNodeWithTag(BESIDE).tapOnScreen()
        composeRule.onNodeWithText(SettingsCopy.BAIDU_LOCATION_TITLE).assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(emptyList<Boolean>(), answers) }

        pressBackInDialog()
        composeRule.runOnIdle { assertEquals(listOf(false), answers) }
    }

    @Test
    fun itsButtonsAnswerIt() {
        composeRule.onNodeWithText("百度地图开放平台隐私政策").assertIsDisplayed()
        composeRule.onNodeWithText(SettingsCopy.BAIDU_LOCATION_DECLINE).performClick()
        composeRule.onNodeWithText(SettingsCopy.BAIDU_LOCATION_AGREE).performClick()
        composeRule.runOnIdle { assertEquals(listOf(false, true), answers) }
    }

    private companion object {
        const val BESIDE = "beside the question"
    }
}
