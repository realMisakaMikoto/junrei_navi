package cn.anitabi.navigator.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.SyntheticDiscoveryFixture
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.NoticePresentation
import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.TransitCopy
import cn.anitabi.navigator.ui.navigation.NavigationDetailPanel
import cn.anitabi.navigator.ui.planner.PlannerActions
import cn.anitabi.navigator.ui.planner.PlannerUiState
import cn.anitabi.navigator.ui.planner.previewLayer
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Presentation/callback fixtures only: no maps, route engine, service or GPS. */
class TransitPresentationInstrumentedTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun populatedTransitTimelineAndRefreshFailureKeepActionsReachableAtLargeFont() {
        val harness = Harness(plan(MapProvider.GOOGLE))
        show(harness, AppAppearance.DARK, fontScale = 1.5f)

        // The banner over the map says what to do on a ride; the card does not repeat it.
        composeRule.onNodeWithText(NEXT_INSTRUCTION).assertDoesNotExist()
        composeRule.onNodeWithText(CURRENT_LEG).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(PANEL).captureFrontendReview("transit-current-timeline")
        listOf("Synthetic departure", "Synthetic transfer", "Synthetic arrival").forEach { stop ->
            composeRule.onNodeWithText(stop).performScrollTo().assertIsDisplayed()
        }
        composeRule.onNodeWithText("09:00", substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("09:20", substring = true).performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithText(REFRESH).performScrollTo().assertIsEnabled().performClick()
        composeRule.onNodeWithText(REFRESH).assertIsNotEnabled()
        composeRule.onNodeWithText(REROUTING, substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(PANEL).captureFrontendReview("transit-refreshing")
        composeRule.runOnIdle {
            harness.state = harness.state.copy(isRerouting = false, errorMessage = REFRESH_FAILURE)
        }
        composeRule.onNodeWithText(REFRESH_FAILURE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(PANEL).captureFrontendReview("transit-refresh-failure")
        composeRule.onNodeWithText(REFRESH).performScrollTo().assertIsEnabled()
        composeRule.onNodeWithText(ARRIVED).performScrollTo().assertIsEnabled().performClick()
        composeRule.onNodeWithText(END_NAVIGATION).performScrollTo().assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(listOf("refresh", "arrived", "stop"), harness.actions) }
    }

    @Test
    fun transitousIsNamedAsTheSourceOfItsTimeline() =
        verifyTimelineSource(MapProvider.TRANSITOUS, NavigationCopy.SOURCE_TRANSITOUS, AppAppearance.LIGHT)

    @Test
    fun baiduIsNamedAsTheSourceOfItsTimeline() =
        verifyTimelineSource(MapProvider.BAIDU, NavigationCopy.SOURCE_BAIDU, AppAppearance.DARK)

    @Test
    fun amapIsNamedAsTheSourceOfItsTimeline() =
        verifyTimelineSource(MapProvider.AMAP, NavigationCopy.SOURCE_AMAP, AppAppearance.DARK)

    /** A service that names no zone gives its times in UTC, where the ride leaves on the day before. */
    @Test
    fun aRideOfAnotherDaySaysItsDayByTheClockOfThePlaces() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val today = LocalDate.now(tokyo)
        fun atNight(minute: Int) = today.plusDays(3).atTime(0, minute).atZone(tokyo).toInstant().toString()
        val plan = plan(MapProvider.GOOGLE).withRide { it.copy(departureTime = atNight(12), arrivalTime = atNight(50)) }
        composeRule.setContent { AnitabiTheme { Preview(plan, tokyo.id) } }

        val leaves = "${CommonCopy.day(today.plusDays(3), today)} 00:12"
        composeRule.onNodeWithText("$leaves → 00:50").assertIsDisplayed()
        inPreview("Synthetic departure").assertTextContains(leaves)
        inPreview("Synthetic arrival").assertTextContains("00:50")
    }

    /** Platform, direction and delay are what the user looks for at the station, so none of it waits for a tap. */
    @Test
    fun aRideTellsItsPlatformItsDelayAndWhatIsWrongOnItsLine() {
        composeRule.setContent { AnitabiTheme { Preview(plan(MapProvider.GOOGLE).withRide { lateRide(it) }) } }

        inPreview("Synthetic departure").assertTextContains("08:42", substring = true)
            .assertTextContains("${NavigationCopy.platform("A")} · ${TransitCopy.entrance("North")}")
        inPreview(TransitCopy.towards("Synthetic direction")).assertIsDisplayed()
        inPreview(TransitCopy.late(5, "08:37")).assertIsDisplayed()
        inPreview(TransitCopy.later("08:52")).assertIsDisplayed()
        composeRule.onNodeWithText("Synthetic words of the railway").assertDoesNotExist()
        inPreview("Synthetic disruption").performClick()
        inPreview("Synthetic words of the railway").assertIsDisplayed()
        inPreview("Synthetic arrival").assertTextContains("09:01")
    }

    @Test
    fun googleHeadingsOpenWithTheRideAndDisappearWithTheNextEmptyAnswer() {
        val older = RideNotice("京成线：暂停运营", "第一条原文", "2026-12-23T12:01:00Z", NoticePresentation.GOOGLE_WARNING, "通知")
        val newer = RideNotice("京成线：暂停运行", "第二条原文", "2026-12-24T19:01:00Z", NoticePresentation.GOOGLE_WARNING, "暂停运行")
        val alerts = mutableStateOf(listOf(older, newer))
        val trip = plan(MapProvider.GOOGLE)
        composeRule.setContent { AnitabiTheme { Preview(trip.withRide { it.copy(notices = alerts.value) }) } }
        inPreview(older.title).assertIsDisplayed()
        inPreview(newer.title).assertIsDisplayed()
        composeRule.onNodeWithText("第一条原文").assertDoesNotExist()
        composeRule.onNodeWithText("关联通告", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("较早消息", substring = true).assertDoesNotExist()
        composeRule.letButtonsSettle()
        inPreview(older.title).performClick()
        inPreview("第一条原文").assertIsDisplayed()
        inPreview("第二条原文").assertIsDisplayed()
        inPreview("通知").assertIsDisplayed()
        composeRule.runOnIdle { alerts.value = emptyList() }
        composeRule.onNodeWithText(older.title).assertDoesNotExist()
        composeRule.onNodeWithText(newer.title).assertDoesNotExist()
        composeRule.onNodeWithText("第二条原文").assertDoesNotExist()
    }

    @Test
    fun baiduSubwayGatesAppearUnderTheirStopsWithoutExpandingTheRide() {
        val plan = plan(MapProvider.BAIDU).withRide {
            it.copy(
                vehicleMode = "SUBWAY", line = "地铁8号线", direction = "沈杜公路", lineColor = "#6396CE",
                departureStop = "示例北站", arrivalStop = "示例广场",
                departureTime = null, arrivalTime = null, departurePlatform = null,
                departureEntrance = "3号口", arrivalExit = "A1口",
            )
        }
        composeRule.setContent {
            AnitabiTheme(appearance = AppAppearance.DARK) {
                Surface { Preview(plan, "Asia/Shanghai") }
            }
        }

        inPreview("示例北站").assertTextContains("从 3号口 进站")
        inPreview("示例广场").assertTextContains("从 A1口 出站")
        composeRule.onNodeWithTag(TestTags.ROUTE_PREVIEW_DETAILS).captureFrontendReview("transit-subway-gates")
    }

    /** What AMap leaves out is worked out, and says that it is. Good news of the line is no warning. */
    @Test
    fun aRideWithoutATimetableSaysAboutWhenItGetsThereAndWhenTheLineRuns() {
        val plan = plan(MapProvider.AMAP).withRide {
            it.copy(
                departureTime = null, arrivalTime = null, departurePlatform = null, firstDeparture = "05:12", lastDeparture = "23:48",
                notices = listOf(RideNotice("Synthetic longer hours")),
            )
        }
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val timed = plan.copy(
            legs = plan.legs.dropLast(1) + plan.legs.last().copy(durationSeconds = 1_200.0),
            departureTime = "${day}T10:30:00+08:00", arrivalTime = "${day}T10:50:00+08:00",
        )
        composeRule.setContent { AnitabiTheme { Preview(timed, "Asia/Shanghai") } }

        inPreview(TransitCopy.ESTIMATED).assertIsDisplayed()
        inPreview("Synthetic departure").assertTextContains(TransitCopy.roughly("10:30"))
        inPreview("首班 05:12 · 末班 23:48").assertIsDisplayed()
        inPreview("Synthetic longer hours").assertIsDisplayed()
        inPreview("Synthetic arrival").assertTextContains(TransitCopy.roughly("10:50"))
        inPreview(LENGTH, substring = true).performClick()
        inPreview("Synthetic transfer").assertTextContains(TransitCopy.roughly("10:40"))
    }

    @Test
    fun departureBoardIsReadOnlyAndKeepsExpandedStops() {
        composeRule.setContent { AnitabiTheme { Preview(plan(MapProvider.GOOGLE).withRide { lateRide(it) }) } }
        inPreview(LENGTH, substring = true).performClick()
        inPreview("Synthetic transfer").assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ROUTE_PREVIEW_DETAILS).captureFrontendReview("transit-expanded")
        inPreview("发车时刻表").performClick()
        composeRule.onNode(isDialog()).captureFrontendReview("transit-departures", nativeWindow = true)
        composeRule.onNodeWithText("已知班次", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("08:52").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(CommonCopy.BACK).performClick()
        inPreview("Synthetic transfer").assertTextContains("08:50")
        inPreview("Synthetic departure").assertTextContains("08:42", substring = true)
    }

    @Test
    fun untimedLoopShowsServiceHoursAndCanQueryBothDays() {
        val trip = plan(MapProvider.AMAP).withRide {
            it.copy(
                line = "805路", departureStop = "九江路浙江中路", arrivalStop = "新北门", direction = "中山东二路新开河路",
                firstDeparture = "07:30", lastDeparture = "19:00", departureTime = null, arrivalTime = null,
            )
        }
        composeRule.setContent { AnitabiTheme(appearance = AppAppearance.DARK) { Preview(trip, "Asia/Shanghai") } }
        inPreview("发车时刻表").performClick()
        composeRule.onNodeWithText("始发站 · 首班 07:30 · 末班 19:00").assertIsDisplayed()
        composeRule.onNodeWithText("暂未查到本站的具体发车时间").assertIsDisplayed()
        composeRule.onNodeWithText("查询后续班次").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithText("查询次日班次").performScrollTo().assertIsEnabled()
        composeRule.onNodeWithContentDescription(CommonCopy.BACK).performClick()
        inPreview("新北门").assertIsDisplayed()
    }

    /** Turning the phone and scrolling the timeline out of sight both take it apart. */
    @Test
    fun aTapOnARideShowsEveryStopWithItsTimeAndTheyStay() {
        val page = StateRestorationTester(composeRule)
        page.setContent { AnitabiTheme { Preview(plan(MapProvider.GOOGLE).withRide { lateRide(it) }) } }
        composeRule.onNodeWithText("Synthetic transfer").assertDoesNotExist()
        inPreview(LENGTH, substring = true).performClick()
        inPreview("Synthetic transfer").assertTextContains("08:50").assertTextContains("${TransitCopy.lateBy(4)} · ${NavigationCopy.platform("2")}")

        page.emulateSavedInstanceStateRestore()
        inPreview("Synthetic transfer").assertIsDisplayed()
        inPreview(LENGTH, substring = true).performClick()
        composeRule.onNodeWithText("Synthetic transfer").assertDoesNotExist()
    }

    /** With a few lines more the button is still under the finger. */
    @Test
    fun aDoubleTapOpensTheStopsOfARideAndDoesNotCloseThemAgain() {
        composeRule.setContent { AnitabiTheme { Preview(plan(MapProvider.GOOGLE)) } }

        inPreview(LENGTH, substring = true).performTouchInput { doubleClick(center) }
        inPreview("Synthetic transfer").assertIsDisplayed()
    }

    /** What two lines cut off was the stop to get off at, and nothing opened the row. */
    @Test
    fun largeTextKeepsTheStopsOfARideAndTheNameOfAPlaceWhole() {
        val board = "合成国际空港南航站楼前"
        val alight = "合成新站前地下街入口（东口）"
        val plan = plan(MapProvider.AMAP).withRide {
            it.copy(departureStop = board, arrivalStop = alight, departurePlatform = null, intermediateStops = emptyList())
        }
        val place = plan.orderedPoints.single().copy(name = "合成神社前的长长的石头台阶与旧灯笼和鸟居")
        composeRule.setContentIn(360.dp, 640.dp, fontScale = 2f) {
            Preview(plan.copy(selectedPoints = plan.selectedPoints.dropLast(1) + place, orderedPoints = listOf(place)))
        }

        inPreview(board).assertIsWhole()
        inPreview(alight).assertIsWhole()
        inPreview(TransitCopy.goTo(place.name)).assertIsWhole()
    }

    @Composable
    private fun Preview(plan: TourPlan, zoneId: String = "UTC") {
        val state = PlannerUiState(
            selectedPoints = plan.selectedPoints, draftOrder = plan.orderedPoints, mode = plan.mode, plan = plan, transitZoneId = zoneId,
        )
        Column { previewLayer(state, plan, PlannerActions()).body(this) }
    }

    /** The preview is a lazy list, which has only what is in sight. */
    private fun inPreview(text: String, substring: Boolean = false): SemanticsNodeInteraction {
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring))
        return composeRule.onNodeWithText(text, substring).performScrollTo()
    }

    private fun lateRide(ride: TransitLegDetails): TransitLegDetails {
        // Some days ahead at any time the test runs: only the first time says which day that is.
        val day = LocalDate.now(ZoneId.of("Asia/Tokyo")).plusDays(3)
        fun at(clock: String) = "${day}T$clock:00+09:00"
        return ride.copy(
            realtime = true, departureTime = at("08:42"), scheduledDepartureTime = at("08:37"),
            arrivalTime = at("09:01"), scheduledArrivalTime = at("08:58"),
            departureTimeZone = "Asia/Tokyo", arrivalTimeZone = "Asia/Tokyo", departureEntrance = "North",
            intermediateStops = listOf(
                RideStop("Synthetic transfer", departureTime = at("08:50"), scheduledDepartureTime = at("08:46"), platform = "2"),
            ),
            notices = listOf(RideNotice("Synthetic disruption", "Synthetic words of the railway")),
            laterDepartures = listOf(at("08:52")),
        )
    }

    private fun TourPlan.withRide(change: (TransitLegDetails) -> TransitLegDetails): TourPlan =
        copy(legs = legs.map { leg -> leg.copy(transit = leg.transit?.let(change)) })

    private fun verifyTimelineSource(provider: MapProvider, source: String, appearance: AppAppearance) {
        val harness = Harness(plan(provider))
        show(harness, appearance, fontScale = 1f)
        composeRule.onNodeWithText(source, substring = true).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(CURRENT_LEG).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(PANEL).captureFrontendReview("transit-${provider.name.lowercase()}-source")
        composeRule.onNodeWithText(END_NAVIGATION).performScrollTo().assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(listOf("stop"), harness.actions) }
    }

    private fun show(harness: Harness, appearance: AppAppearance, fontScale: Float) {
        composeRule.setContent {
            AnitabiTheme(appearance = appearance) {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    NavigationDetailPanel(
                        plan = harness.plan, state = harness.state,
                        onStop = { harness.actions += "stop" },
                        onArrived = { harness.actions += "arrived" },
                        onRefreshTransit = {
                            harness.actions += "refresh"
                            harness.state = harness.state.copy(isRerouting = true)
                        },
                        onEditFuture = {},
                        modifier = Modifier.requiredSize(360.dp, 320.dp),
                        transitDetailsScrollable = true, fillAvailableHeight = true,
                    )
                }
            }
        }
    }

    private class Harness(val plan: TourPlan) {
        val actions = mutableListOf<String>()
        var state by mutableStateOf(NavigationRuntimeState(
            plan = plan, progress = NavigationProgress(
                tourId = plan.id, legIndex = 1, state = NavigationState.NAVIGATING,
            ),
            instruction = NEXT_INSTRUCTION, isRunning = true,
        ))
    }

    private fun plan(provider: MapProvider): TourPlan {
        val snapshot = SyntheticDiscoveryFixture.snapshot()
        val points = snapshot.points.map { it.toPilgrimagePoint() }
        val connector = TourLeg(
            from = points.first().coordinate, to = points.first().coordinate, mode = TravelMode.WALK,
            geometry = emptyList(), steps = emptyList(), distanceMeters = 0.0, durationSeconds = 0.0,
            source = "Synthetic presentation fixture", provider = provider,
        )
        val transit = connector.copy(
            to = points.last().coordinate, mode = TravelMode.TRANSIT, destinationPointId = points.last().id,
            // Only moving legs earn a route credit. This fixture's ride lasts from 09:00 to 09:20.
            distanceMeters = 5_000.0, durationSeconds = 1_200.0,
            transit = TransitLegDetails(
                vehicleMode = "BUS", line = "Synthetic line", direction = "Synthetic direction",
                departureStop = "Synthetic departure", arrivalStop = "Synthetic arrival", stopCount = 3,
                departureTime = "09:00", arrivalTime = "09:20", departurePlatform = "A",
                intermediateStops = listOf(RideStop("Synthetic transfer")),
            ),
        )
        return TourPlan(
            id = "synthetic-transit-presentation", anime = snapshot.subjects.single().anime,
            selectedPoints = points, orderedPoints = listOf(points.last()), legs = listOf(connector, transit),
            mode = TravelMode.TRANSIT, objective = RouteObjective.FASTEST, endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = transit.durationSeconds, attribution = emptyList(), initialStart = points.first().coordinate,
            mapProvider = provider,
        )
    }

    private companion object {
        const val PANEL = "navigation-control-panel"
        const val NEXT_INSTRUCTION = "Synthetic next transit action"
        const val REFRESH_FAILURE = "Synthetic refresh failed; previous segment retained"
        const val CURRENT_LEG = "Synthetic line"
        const val LENGTH = "坐 3 站"
        const val REFRESH = NavigationCopy.REFRESH_TRANSIT
        const val REROUTING = NavigationCopy.REPLANNING
        const val ARRIVED = NavigationCopy.ARRIVED
        const val END_NAVIGATION = NavigationCopy.END_NOW
    }
}
