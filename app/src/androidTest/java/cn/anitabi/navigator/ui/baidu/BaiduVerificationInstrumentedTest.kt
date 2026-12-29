package cn.anitabi.navigator.ui.baidu

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.baidu.BaiduRouteConsent
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BaiduVerificationInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private var saved: Boolean? = null
    private val consent = BaiduRouteConsent(null, { saved = it; true }, {})
    private var called = false
    private var refused = false

    private fun display() {
        compose.setContent {
            AnitabiTheme {
                BaiduRouteConsentHost(consent)
                LaunchedEffect(Unit) {
                    try {
                        consent.authorized { called = true }
                    } catch (_: ApiException.BaiduUnavailable) {
                        refused = true
                    }
                }
            }
        }
        compose.letButtonsSettle()
        compose.onNodeWithTag("baidu-route-consent").assertIsDisplayed()
        compose.onNodeWithText("百度地图开放平台隐私政策").assertIsDisplayed()
        compose.runOnIdle {
            assertNull(saved)
            assertFalse(called)
        }
    }

    @Test fun decliningDoesNotStartARoute() {
        display()
        compose.onNodeWithText("不用").performClick()
        compose.runOnIdle {
            assertEquals(false, saved)
            assertFalse(called)
            assertTrue(refused)
        }
    }

    @Test fun acceptingReleasesOnlyThePendingRoute() {
        display()
        compose.onNodeWithText("同意并规划").performClick()
        compose.runOnIdle {
            assertEquals(true, saved)
            assertTrue(called)
            assertFalse(refused)
        }
    }
}
