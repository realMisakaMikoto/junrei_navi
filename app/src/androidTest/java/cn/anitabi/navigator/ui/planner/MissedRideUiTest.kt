package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The main action of the route preview before and after the first ride has left. Nothing is requested. */
class MissedRideUiTest {
    @get:Rule val composeRule = createComposeRule()

    private val places = List(2) { PilgrimagePoint("p$it", "第${it + 1}处", GeoPoint(35.0 + it / 100.0, 139.0)) }
    private val taps = mutableListOf<String>()

    @Test
    fun aRouteWhoseFirstRideHasLeftIsGeneratedAgainAndSaysWhy() {
        val gone = OffsetDateTime.now(TOKYO).minusMinutes(20)
        show(planWith(gone.toString()))

        composeRule.onNodeWithText(PreviewCopy.rideGone(gone.format(CLOCK))).assertIsDisplayed()
        composeRule.onNodeWithText(PreviewCopy.START).assertDoesNotExist()
        composeRule.onNodeWithText(PreviewCopy.GENERATE_AGAIN).performClick()
        assertEquals(listOf("again"), taps)
    }

    @Test
    fun aRouteBeginsWhileItsRideIsAheadOrHasNoTime() {
        var plan by mutableStateOf(planWith(OffsetDateTime.now(TOKYO).plusHours(1).toString()))
        show { plan }
        composeRule.onNodeWithText(PreviewCopy.GENERATE_AGAIN).assertDoesNotExist()
        composeRule.onNodeWithText(PreviewCopy.START).performClick()

        // AMap names no times, and gives the moment it was asked for as the departure of the trip.
        plan = planWith(rideAt = null).copy(departureTime = OffsetDateTime.now(TOKYO).minusHours(2).toString())
        composeRule.onNodeWithText(PreviewCopy.GENERATE_AGAIN).assertDoesNotExist()
        composeRule.onNodeWithText(PreviewCopy.START).performClick()
        assertEquals(listOf("start", "start"), taps)
    }

    private fun show(plan: TourPlan) = show { plan }

    private fun show(plan: () -> TourPlan) = composeRule.setContent {
        AnitabiTheme {
            RoutePreviewDetails(
                state = PlannerUiState(selectedPoints = places, draftOrder = places, mode = TravelMode.TRANSIT, plan = plan()),
                plan = plan(),
                transitSections = groupTransitJourneySections(plan().legs),
                onMove = { _, _ -> },
                onApplyOrder = { taps += "order" },
                onStartNavigation = { taps += "start" },
                modifier = Modifier.fillMaxSize(),
                onGenerateAgain = { taps += "again" },
            )
        }
    }

    private fun planWith(rideAt: String?) = TourPlan(
        id = "missed-ride",
        anime = Anime(7, "Synthetic work"),
        selectedPoints = places,
        orderedPoints = places,
        legs = listOf(
            TourLeg(
                from = places[0].coordinate,
                to = places[1].coordinate,
                mode = TravelMode.TRANSIT,
                geometry = emptyList(),
                steps = emptyList(),
                distanceMeters = 900.0,
                durationSeconds = 300.0,
                source = "Local UI fixture",
                destinationPointId = places[1].id,
                transit = TransitLegDetails("TRAIN", departureTime = rideAt, departureTimeZone = TOKYO.id),
            ),
        ),
        mode = TravelMode.TRANSIT,
        objective = RouteObjective.FASTEST,
        endPolicy = EndPolicy.OPEN,
        estimatedDurationSeconds = 300.0,
        attribution = listOf("Local UI fixture"),
    )

    private companion object {
        val TOKYO: ZoneId = ZoneId.of("Asia/Tokyo")
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
