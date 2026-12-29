package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.*
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.assertIsWhole
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.setContentIn
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class AmapSectionsInstrumentedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun all26SectionsHaveOneExplanationAndEveryEndpointIsStillAvailable() {
        val pause = QueryPause(QueryPause.Cause.FAILURES, 300_123L)
        val sections = (1..26).map { AmapSection("第 $it 段", AmapReason.COOLDOWN, pause) }
        compose.setContentIn(360.dp, 540.dp, 1.4f) {
            AmapDetails(sections, Modifier.verticalScroll(rememberScrollState()))
        }
        val reason = PreviewCopy.pauseReason(pause)
        compose.onNodeWithText(reason, substring = true).assertIsDisplayed()
        compose.onNodeWithText("查看全部 26 段").performClick()
        compose.onAllNodesWithText(reason, substring = true).assertCountEquals(1)
        compose.onNodeWithText("第 26 段").performScrollTo().assertIsDisplayed()
    }

    @Test fun theResultNamesRepeatedStopsAndLinksBackFromBothCredits() {
        val points = (1..9).map {
            PilgrimagePoint("p$it", if (it == 7) "田子坊3号门" else "田子坊", GeoPoint(31.2 + it / 1000.0, 121.46))
        }
        val legs = points.zipWithNext { from, to ->
            val reason = when (to.id) {
                "p8" -> AmapReason.TIMEOUT
                "p9" -> AmapReason.NO_ROUTE
                else -> null
            }
            TourLeg(from.coordinate, to.coordinate, TravelMode.WALK, listOf(from.coordinate, to.coordinate), emptyList(),
                120.0, 90.0, "test", provider = if (reason == null) MapProvider.BAIDU else MapProvider.AMAP,
                destinationPointId = to.id, amapReason = reason)
        }
        val plan = TourPlan("preview", Anime(1, "Test"), points, points, legs, TravelMode.TRANSIT,
            RouteObjective.FASTEST, EndPolicy.OPEN, 720.0, emptyList(), mapProvider = MapProvider.AMAP)
        val state = PlannerUiState(plan = plan, selectedPoints = points, draftOrder = points, startPointId = "p1")
        compose.setContentIn(360.dp, 540.dp, 1.4f) {
            RoutePreviewDetails(state, plan, PlannerActions(), Modifier.fillMaxSize())
        }
        compose.onNodeWithText("有 2 段路线使用了高德地图").assertIsDisplayed()
        compose.onNodeWithText("7 田子坊3号门 → 8 田子坊", useUnmergedTree = true).assertIsDisplayed().assertIsWhole()
        compose.onNodeWithText("百度路线查询超时").assertIsDisplayed()
        compose.onNodeWithText("查看全部 2 段").performClick()
        compose.onNodeWithText("8 田子坊 → 9 田子坊").assertIsDisplayed()
        compose.onNodeWithText("百度没有找到这段路线").assertIsDisplayed()
        compose.onNodeWithTag(TestTags.ROUTE_PREVIEW_DETAILS).performScrollToNode(hasText(PreviewCopy.AMAP_DETAILS))
        compose.onNodeWithText("路线来自高德地图").assertIsDisplayed()
        compose.onNodeWithText("路线来自百度地图").assertIsDisplayed()
        compose.onNodeWithText(PreviewCopy.AMAP_DETAILS).performScrollTo().performClick()
        compose.onNodeWithText("百度路线查询超时").assertIsDisplayed()
    }
}
