package cn.anitabi.navigator.ui.journal

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.network.backend.*
import cn.anitabi.navigator.data.network.baidu.BaiduVerification
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PlaceSearchInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun anUpdatingGpsFixDoesNotClearTheResultListWhileScrolling() {
        val first = GeoPoint(35.0, 139.0)
        val fix = mutableStateOf(first)
        val pin = mutableStateOf<GeoPoint?>(null)
        var center: GeoPoint? = null
        compose.setContent { center = rememberLookupCenter(fix.value, pin.value) }
        compose.runOnIdle { fix.value = GeoPoint(35.00001, 139.00002) }
        compose.runOnIdle {
            assertEquals(first, center)
            pin.value = GeoPoint(35.2, 139.2)
        }
        compose.runOnIdle { assertEquals(pin.value, center) }
    }

    @Test fun aCheckKeepsTheAddressAndChangingSourceRequiresAnExplicitTap() {
        val term = mutableStateOf("测试街 1 号")
        val calls = mutableListOf<Pair<String, PlaceSource>>()
        val lookup = object : PlaceLookup {
            override val available = true
            override suspend fun find(query: String, provider: PlaceSource, page: BaiduVerification?): PlaceResults {
                calls += query to provider
                return if (provider == PlaceSource.BAIDU)
                    PlaceResults(provider, PlaceSearchStatus.CHECK_REQUIRED, emptyList())
                else PlaceResults(provider, PlaceSearchStatus.OK,
                    listOf(FoundPlace("街角的咖啡馆", query, BackendCoordinate(35.0, 139.0))))
            }
        }
        compose.setContent {
            AnitabiTheme {
                Column { WebPlaceSearch(lookup, term.value, null, "使用", { error("no selection yet") }) }
            }
        }
        compose.letButtonsSettle()
        compose.runOnIdle { assertEquals(0, calls.size) }
        compose.onNodeWithTag("place_search_BAIDU").performClick()
        compose.onNodeWithText("要求验证", substring = true).assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("测试街 1 号" to PlaceSource.BAIDU), calls) }
        compose.letButtonsSettle()
        compose.onNodeWithTag("place_search_GOOGLE").performClick()
        compose.onNodeWithText("街角的咖啡馆").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("测试街 1 号" to PlaceSource.GOOGLE, calls.last())
            term.value = "另一个地址"
        }
        compose.onNodeWithText("街角的咖啡馆").assertDoesNotExist()
        compose.runOnIdle { assertEquals(2, calls.size) }
    }
}
