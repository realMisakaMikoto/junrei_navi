package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.assertIsWhole
import cn.anitabi.navigator.ui.copy.OrderCopy
import cn.anitabi.navigator.ui.copy.PlannerCopy
import cn.anitabi.navigator.ui.copy.PreviewCopy
import cn.anitabi.navigator.ui.setContentIn
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The order of a new trip, put right by hand. */
@OptIn(ExperimentalTestApi::class)
class StopOrderInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var state by mutableStateOf(PlannerUiState())

    @Test
    fun aPlaceFollowsTheFingerThreePlacesDownByItsHandle() {
        showPreview(6)
        // Read now: the node always answers with where the row is at that moment.
        val before = row(2).fetchSemanticsNode().boundsInRoot
        val step = before.height

        row(2).performTouchInput {
            down(handle())
            pull(step * 1.4f)
        }
        // It is under the finger while the others have already made room for it.
        val carried = composeRule.onNodeWithText(name(2), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center.y
        assertEquals(before.center.y + step * 1.4f, carried, step * 0.1f)
        assertEquals(listOf(1, 3, 2, 4, 5, 6), order())

        row(2).performTouchInput {
            pull(step * 1.6f)
            up()
        }
        assertEquals(listOf(1, 3, 4, 5, 2, 6), order())
        assertEquals(before.top + step * 3, row(2).fetchSemanticsNode().boundsInRoot.top, 2f)
        row(2).assert(says(OrderCopy.position(5, 6)))
    }

    @Test
    fun aLongPressOnItsNameLiftsAPlaceAndASwipeDoesNot() {
        showPreview(6)
        val step = row(5).fetchSemanticsNode().size.height.toFloat()

        row(5).performTouchInput {
            down(name())
            pull(-step * 2)
            up()
        }
        assertEquals((1..6).toList(), order())

        row(5).performTouchInput {
            down(name())
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            pull(-step * 3)
            up()
        }
        assertEquals(listOf(1, 5, 2, 3, 4, 6), order())
    }

    @Test
    fun theListRunsOnUnderAPlaceHeldAtItsEdge() {
        showPreview(24)
        row(2).performTouchInput {
            down(handle())
            pull(5_000f)
        }
        // Holding it there is enough: the list goes on by itself until the place is the last one.
        row(2).assertIsDisplayed()
        assertEquals((1..24) - 2 + 2, order())
        row(2).performTouchInput { up() }
        row(2).assertIsDisplayed().assert(says(OrderCopy.position(24, 24)))
    }

    /** The lowest row in sight is mostly cut by the edge of the list, and no finger keeps quite still. */
    @Test
    fun theLowestPlaceInSightWaitsUnderARestingFingerAndIsPushedOnByOne() {
        showPreview(24)
        val lowest = lowestInSight()
        val step = row(lowest).fetchSemanticsNode().size.height.toFloat()
        row(lowest).performTouchInput {
            down(handle())
            repeat(6) {
                moveBy(Offset(0f, if (it % 2 == 0) 3f else -3f))
                advanceEventTime(500)
            }
        }
        assertEquals((1..24).toList(), order())

        row(lowest).performTouchInput {
            pull(step)
            up()
        }
        assertEquals((1..24).toMutableList().apply { add(lowest, removeAt(lowest - 1)) }, order())
        row(lowest).assertIsDisplayed()
    }

    @Test
    fun aChosenStartAndEndStayWhereTheyAre() {
        showPreview(5, startPointId = id(1), endPolicy = EndPolicy.FIXED)
        row(1).assert(says(PreviewCopy.ORDER_LOCKED))
        row(5).assert(says(PreviewCopy.ORDER_LOCKED))
        row(3).performTouchInput {
            down(handle())
            pull(-2_000f)
            up()
        }
        assertEquals(listOf(1, 3, 2, 4, 5), order())
        row(1).performTouchInput {
            down(handle())
            pull(2_000f)
            up()
        }
        assertEquals(listOf(1, 3, 2, 4, 5), order())
    }

    @Test
    fun whereTheWayBeginsAndEndsIsToldAroundThePlacesAndStaysThere() {
        showPreview(3, endPolicy = EndPolicy.RETURN_TO_START, useCurrentLocation = true)
        assertOneBelowAnother(PlannerCopy.START_CURRENT, name(1), name(2), name(3), PlannerCopy.END_BACK)
        row(1).assert(says(OrderCopy.position(1, 3)))

        row(1).performTouchInput {
            down(handle())
            pull(-2_000f)
            up()
        }
        assertEquals(listOf(1, 2, 3), order())
        row(1).performTouchInput {
            down(handle())
            pull(2_000f)
            up()
        }
        assertEquals(listOf(2, 3, 1), order())
        assertOneBelowAnother(PlannerCopy.START_CURRENT, name(2), name(3), name(1), PlannerCopy.END_BACK)
    }

    @Test
    fun aSinglePlaceIsReachedFromHereAndHasNothingToMoveItBy() {
        showPreview(1, startPointId = id(1))
        assertOneBelowAnother(PlannerCopy.START_CURRENT, name(1))
        composeRule.onNodeWithText(PlannerCopy.END_BACK).assertDoesNotExist()
        composeRule.onNodeWithText(PreviewCopy.ORDER).assertDoesNotExist()
        listOf(PreviewCopy.MOVE_UP, PreviewCopy.MOVE_DOWN).forEach { composeRule.onNode(hasContentDescription(it)).assertDoesNotExist() }
        row(1).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun theArrowsAndAScreenReaderMoveAPlaceByOne() {
        showPreview(4)
        composeRule.onNode(hasContentDescription(PreviewCopy.MOVE_DOWN) and hasAnyAncestor(hasText(name(2)))).performClick()
        assertEquals(listOf(1, 3, 2, 4), order())
        row(4).performCustomAccessibilityActionWithLabel(PreviewCopy.MOVE_UP)
        assertEquals(listOf(1, 3, 4, 2), order())
        row(4).assert(says(OrderCopy.position(3, 4)))
    }

    /** Here the list runs on under the place, which stays under the finger. */
    @Test
    fun tapsOnOneSpotMoveThePlaceOnInAListThatRunsOn() {
        showPreview(24)
        val before = row(3).fetchSemanticsNode().boundsInRoot.top
        tapThreeTimes(PreviewCopy.MOVE_DOWN, 3)
        assertEquals(listOf(1, 2, 4, 5, 6, 3, 7), order().take(7))
        assertEquals("It has not left the finger", before, row(3).fetchSemanticsNode().boundsInRoot.top, 2f)
    }

    /** Here nothing can run on, so the place leaves the finger, and the places it passes come to lie there. */
    @Test
    fun tapsOnOneSpotMoveTheSamePlaceOnInAListThatFits() {
        showPreview(5)
        tapThreeTimes(PreviewCopy.MOVE_DOWN, 2)
        assertEquals(listOf(1, 3, 4, 5, 2), order())
        tapThreeTimes(PreviewCopy.MOVE_UP, 2)
        assertEquals(listOf(1, 2, 3, 4, 5), order())
    }

    @Test
    fun theOwnOrderCanBeChangedBeforeThereIsARoute() {
        state = previewState(4).copy(plan = null, orderChanged = false, manualOrderRequested = true)
        composeRule.setContent {
            AnitabiTheme { PlannerScreen(state = state, actions = PlannerActions(onMove = ::move)) }
        }
        composeRule.onNodeWithText(PlannerCopy.ORDER).performScrollTo().performClick()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name(1)))
        row(1).performCustomAccessibilityActionWithLabel(PreviewCopy.MOVE_DOWN)
        assertEquals(listOf(2, 1, 3, 4), order())
    }

    @Test
    fun aPlaceCanBeReadAndMovedInHalfASplitScreen() = moveAPlaceInHalfASplitScreen(textSize = 1f)

    @Test
    fun aPlaceCanBeReadAndMovedThereInLargeTextToo() = moveAPlaceInHalfASplitScreen(textSize = 2f)

    @Test
    fun aPlaceKeepsItsOwnNameWithItsWorkBelowWhereATripHasSeveral() {
        showPreview(3)
        // As the places of several works arrive here: the work is written in front of the place.
        composeRule.runOnIdle {
            val prefixed = state.draftOrder.mapIndexed { index, point -> point.copy(name = "《${WORKS[index]}》· ${point.name}") }
            state = state.copy(draftOrder = prefixed)
        }
        composeRule.onAllNodesWithText("《", substring = true, useUnmergedTree = true).assertCountEquals(0)
        WORKS.forEachIndexed { index, work -> row(index + 1).assertIsDisplayed().assert(hasText(work)) }
    }

    private fun showPreview(
        count: Int,
        startPointId: String? = null,
        endPolicy: EndPolicy = EndPolicy.OPEN,
        useCurrentLocation: Boolean = false,
    ) {
        state = previewState(count).copy(startPointId = startPointId, endPolicy = endPolicy, useCurrentLocation = useCurrentLocation)
        composeRule.setContent {
            AnitabiTheme {
                RoutePreviewDetails(state, requireNotNull(state.plan), PlannerActions(onMove = ::move), Modifier.fillMaxSize())
            }
        }
    }

    /** The header, the list and the action share very little room there, and in large text each needs more of it. */
    private fun moveAPlaceInHalfASplitScreen(textSize: Float) {
        state = previewState(4)
        composeRule.setContentIn(360.dp, 400.dp, textSize) { PlannerScreen(state, PlannerActions(onMove = ::move)) }

        composeRule.onNodeWithText(PreviewCopy.START).assertIsInFullView()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name(2)))
        composeRule.onNodeWithText(name(2), useUnmergedTree = true).performScrollTo().assertIsInFullView().assertIsWhole()
        composeRule.onNode(hasContentDescription(PreviewCopy.MOVE_DOWN) and hasAnyAncestor(hasText(name(2))))
            .performScrollTo().assertIsInFullView().performClick()
        assertEquals(listOf(1, 3, 2, 4), order())
    }

    private fun move(from: Int, to: Int) {
        val order = state.draftOrder.toMutableList().apply { add(to, removeAt(from)) }
        state = state.copy(draftOrder = order, orderChanged = true, manualOrderRequested = true)
    }

    private fun previewState(count: Int): PlannerUiState {
        val points = (1..count).map { PilgrimagePoint(id(it), name(it), GeoPoint(35.0 + it / 100.0, 135.0)) }
        val anime = Anime(subjectId = 7, name = "Pilgrimage Story", nameCn = "巡礼物语")
        val plan = TourPlan(
            id = "stop-order",
            anime = anime,
            selectedPoints = points,
            orderedPoints = points,
            legs = emptyList(),
            mode = TravelMode.WALK,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 2_520.0,
            attribution = listOf("Local UI fixture"),
        )
        return PlannerUiState(anime = anime, selectedPoints = points, plan = plan, draftOrder = points)
    }

    private fun id(number: Int) = "p$number"

    private fun name(number: Int) = "第${number}处"

    private fun row(number: Int) = composeRule.onNodeWithText(name(number))

    private fun SemanticsNodeInteraction.assertIsInFullView(): SemanticsNodeInteraction = apply {
        val node = assertIsDisplayed().fetchSemanticsNode()
        assertEquals("Cut: ${node.boundsInRoot}", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    /** The last place whose handle still lies inside the list. */
    private fun lowestInSight(): Int = (24 downTo 1).first { number ->
        composeRule.onAllNodesWithText(name(number)).fetchSemanticsNodes().any { it.boundsInRoot.height > it.size.height * 0.6f }
    }

    /** Taps where the arrow of [number] lies now, whatever has come to lie there by the next tap. */
    private fun tapThreeTimes(arrow: String, number: Int) {
        val spot = composeRule.onNode(hasContentDescription(arrow) and hasAnyAncestor(hasText(name(number))))
            .fetchSemanticsNode().boundsInRoot.center
        repeat(3) {
            composeRule.onRoot().performTouchInput { click(spot) }
            composeRule.waitForIdle()
        }
    }

    private fun order(): List<Int> = composeRule.runOnIdle { state.draftOrder.map { it.id.drop(1).toInt() } }

    private fun says(description: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, description)

    private fun assertOneBelowAnother(vararg texts: String) {
        val tops = texts.map { composeRule.onNodeWithText(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top }
        assertEquals(texts.toList().toString(), tops.sorted(), tops)
    }

    private fun TouchInjectionScope.handle() = Offset(right - 20.dp.toPx(), centerY)

    private fun TouchInjectionScope.name() = Offset(width * 0.3f, centerY)

    /** Moves the finger by [distance] in steps, as a hand does. */
    private fun TouchInjectionScope.pull(distance: Float) {
        repeat(STEPS) { moveBy(Offset(0f, distance / STEPS)) }
    }

    private companion object {
        val WORKS = listOf("巡礼物语", "海边的故事", "巡礼物语")
        const val STEPS = 20
    }
}
