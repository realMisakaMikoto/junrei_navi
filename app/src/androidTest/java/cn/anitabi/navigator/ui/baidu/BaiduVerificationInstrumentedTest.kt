package cn.anitabi.navigator.ui.baidu

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.data.network.baidu.*
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import cn.anitabi.navigator.ui.letButtonsSettle
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BaiduVerificationInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val check = BaiduVerification()
    private var decision: CheckDecision? = null

    private fun display(task: BaiduTask) {
        compose.setContent {
            AnitabiTheme {
                BaiduVerificationHost(check)
                LaunchedEffect(Unit) { decision = check.ask(task, task.page) }
            }
        }
        compose.letButtonsSettle()
        compose.runOnIdle { assertNull(decision) }
    }

    private fun route(navigation: Boolean = false) =
        BaiduTask.route(TravelMode.WALK, GeoPoint(30.0,120.0), GeoPoint(30.1,120.1), navigation)

    @Test fun aPlaceSearchNeverOpensTheRouteDialog() {
        display(BaiduTask.place("测试"))
        compose.onNodeWithText("由我验证").assertDoesNotExist()
        compose.onNodeWithText("改用高德").assertDoesNotExist()
        compose.onNodeWithText("带回候选").assertDoesNotExist()
        compose.runOnIdle { requireNotNull(check.pending.value).finish(CheckDecision.Cancel) }
        compose.runOnIdle { assertSame(CheckDecision.Cancel, decision) }
    }

    @Test fun routeHasUserVerificationAndExplicitSwitch() {
        display(route())
        compose.onNodeWithText("由我验证").assertIsDisplayed()
        compose.onNodeWithText("取消规划").assertIsDisplayed()
        compose.onNodeWithText("改用高德").performScrollTo().performClick()
        compose.runOnIdle { assertSame(CheckDecision.UseAmap, decision) }
    }

    @Test fun navigationWaitsForASafeStopBeforeOpeningAnyDialog() {
        display(route(navigation = true))
        compose.onNodeWithText("由我验证").assertDoesNotExist()
        compose.onNodeWithText("重算已暂停", substring = true).performClick()
        compose.onNodeWithText("由我验证").assertIsDisplayed()
        compose.letButtonsSettle()
        compose.onNodeWithText("取消重算").performClick()
        compose.runOnIdle { assertSame(CheckDecision.Cancel, decision) }
    }
}
