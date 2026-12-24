package cn.anitabi.navigator.ui.planner

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.effectsTest
import cn.anitabi.navigator.ui.navigation.NavigationFixtures
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.a
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.b
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.walk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Test

/** One button after the other lies at the foot of the planner's card. */
@OptIn(ExperimentalCoroutinesApi::class)
class FooterButtonsTest {
    private val route = NavigationFixtures.plan(listOf(walk(500.0, to = a), walk(500.0, to = b)))
    private val done = mutableListOf<String>()
    private val everything = PlannerActions(
        onBack = { done += "back" },
        onGenerate = { done += "generate" },
        onGenerateAgain = { done += "generate again" },
        onCancel = { done += "cancel" },
        onApplyOrder = { done += "apply" },
        onStartNavigation = { done += "start" },
    )
    private var state by mutableStateOf(PlannerUiState())
    private var actions = PlannerActions()

    @Test
    fun `the second tap on asking for a route does not cancel it`() = test { frame ->
        aMomentLater(frame)
        actions.onGenerate()
        state = state.copy(isLoading = true)
        frame()
        actions.onCancel()
        assertEquals(listOf("generate"), done)
        actions.onBack()
        assertEquals("nothing is lost by leaving the page", listOf("generate", "back"), done)

        aMomentLater(frame)
        actions.onCancel()
        assertEquals("whoever waits for the route may well stop it", "cancel", done.last())
    }

    @Test
    fun `a cancel that comes too late does not set out on the trip`() = test { frame ->
        state = state.copy(isLoading = true)
        frame()
        aMomentLater(frame)
        state = state.copy(isLoading = false, plan = route)
        frame()
        actions.onStartNavigation()
        assertEquals(emptyList<String>(), done)

        aMomentLater(frame)
        actions.onStartNavigation()
        assertEquals(listOf("start"), done)
    }

    @Test
    fun `the second tap on opening the planner does not ask for a route`() = test { frame ->
        actions.onGenerate()
        assertEquals(emptyList<String>(), done)
        aMomentLater(frame)
        actions.onGenerate()
        assertEquals(listOf("generate"), done)
    }

    @Test
    fun `a route in another order is a button of its own`() = test { frame ->
        state = state.copy(plan = route)
        frame()
        aMomentLater(frame)
        state = state.copy(orderChanged = true)
        frame()
        actions.onApplyOrder()
        assertEquals("the finger was on its way to the start", emptyList<String>(), done)
        aMomentLater(frame)
        actions.onApplyOrder()
        assertEquals(listOf("apply"), done)
    }

    private fun TestScope.aMomentLater(frame: () -> Unit) {
        advanceTimeBy(1_000)
        frame()
    }

    private fun test(body: TestScope.(frame: () -> Unit) -> Unit) =
        effectsTest({ actions = actionsMeantNow(state, everything) }, body)
}
