package cn.anitabi.navigator.ui.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.navigation.HandoffMode
import cn.anitabi.navigator.navigation.NavigationRuntimeState
import cn.anitabi.navigator.navigation.navigationRuntimeWhilePreparing
import cn.anitabi.navigator.ui.effectsTest
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.a
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.b
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.running
import cn.anitabi.navigator.ui.navigation.NavigationFixtures.walk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CardButtonsTest {
    private val onFoot = NavigationFixtures.transitPlan(walk(to = a), walk(to = b))
    private val road = NavigationFixtures.plan(listOf(walk(500.0, to = a), walk(500.0, to = b)))
    private val done = mutableListOf<String>()
    private val everything = NavigationActions(
        onBack = { done += "back" },
        onStop = { done += "stop" },
        onArrived = { done += "arrived" },
        onLeaveStop = { done += "leave" },
        onResume = { done += "resume" },
        externalTrip = ExternalTripActions(onStep = { done += it.name }, onPause = { done += "pause" }, onResume = { done += "go on" }),
    )
    private var state by mutableStateOf(running(onFoot, NavigationState.NAVIGATING))
    private var actions = NavigationActions()

    @Test
    fun `a tap on its way as the app notices the arrival ends neither the trip nor the stay`() = test { frame ->
        listOf(NavigationState.ARRIVING, NavigationState.DWELLING).forEach {
            state = running(onFoot, it)
            frame()
        }
        actions.onStop()
        actions.onLeaveStop()
        assertEquals(emptyList<String>(), done)
        actions.onBack?.invoke()
        assertEquals("nothing is lost by leaving the page", listOf("back"), done)

        aMomentLater(frame)
        actions.onLeaveStop()
        assertEquals("whoever has read the new card means it", listOf("back", "leave"), done)
    }

    @Test
    fun `the second tap on starting a trip does not end it`() = test { frame ->
        state = navigationRuntimeWhilePreparing(NavigationRuntimeState(), road)
        frame()
        actions.onStop()
        assertEquals(emptyList<String>(), done)

        aMomentLater(frame)
        actions.onStop()
        assertEquals(listOf("stop"), done)
    }

    @Test
    fun `a page that opens on a trip under way takes no tap meant for the page before`() = test { frame ->
        actions.onStop()
        actions.onArrived()
        assertEquals(emptyList<String>(), done)

        aMomentLater(frame)
        actions.onArrived()
        assertEquals(listOf("arrived"), done)
    }

    @Test
    fun `the second tap on going on does not mark the next place as reached`() = test { frame ->
        state = running(onFoot, NavigationState.DWELLING)
        frame()
        aMomentLater(frame)
        actions.onLeaveStop()
        state = running(onFoot, NavigationState.NAVIGATING, legIndex = 1)
        frame()
        actions.onArrived()
        assertEquals(listOf("leave"), done)
    }

    @Test
    fun `a button that comes near the place is not hit instead of the one that was there`() = test { frame ->
        state = running(road, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 700.0)
        frame()
        aMomentLater(frame)
        state = state.copy(remainingDistanceMeters = 640.0)
        frame()
        actions.onArrived()
        assertEquals(emptyList<String>(), done)
    }

    @Test
    fun `the second tap on pausing a trip in a map app does not go on with it`() = test { frame ->
        val inMapApp = running(road.forExternalMap(ExternalMapApp.GOOGLE_MAPS), NavigationState.NAVIGATING)
        state = inMapApp
        frame()
        aMomentLater(frame)
        actions.externalTrip.onPause()
        state = inMapApp.copy(isRunning = false)
        frame()
        actions.externalTrip.onResume()
        assertEquals(listOf("pause"), done)

        state = inMapApp.copy(progress = inMapApp.progress?.copy(state = NavigationState.DWELLING))
        frame()
        actions.externalTrip.onStep(HandoffMode.NEXT)
        assertEquals("every step has a button of its own", listOf("pause"), done)
    }

    @Test
    fun `as long as the buttons stay every tap counts`() = test { frame ->
        state = running(road, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 900.0)
        frame()
        aMomentLater(frame)
        listOf(800.0, 790.0).forEach { meters ->
            state = state.copy(remainingDistanceMeters = meters, isRerouting = !state.isRerouting, errorMessage = "TEST_ONLY $meters")
            frame()
            actions.onArrived()
        }
        assertEquals(listOf("arrived", "arrived"), done)
    }

    @Test
    fun `a ride's card has its button all the way, so it takes a tap near the place as well`() = test { frame ->
        val walks = NavigationFixtures.transitPlan(walk(500.0, to = a), walk(500.0, to = b))
        state = running(walks, NavigationState.NAVIGATING).copy(remainingDistanceMeters = 700.0)
        frame()
        aMomentLater(frame)
        state = state.copy(remainingDistanceMeters = 640.0)
        frame()
        actions.onArrived()
        assertEquals(listOf("arrived"), done)
    }

    @Test
    fun `a trip in a map app takes a tap as its button gets another word`() = test { frame ->
        val inMapApp = running(road.forExternalMap(ExternalMapApp.GOOGLE_MAPS), NavigationState.NAVIGATING)
        fun at(step: NavigationState) = inMapApp.copy(progress = inMapApp.progress?.copy(state = step))
        state = inMapApp
        frame()
        aMomentLater(frame)
        state = at(NavigationState.ARRIVING)
        frame()
        actions.externalTrip.onStep(HandoffMode.ARRIVE)
        assertEquals("the app noticed the place just then", listOf("ARRIVE"), done)

        state = at(NavigationState.DWELLING)
        frame()
        aMomentLater(frame)
        state = at(NavigationState.NEXT_STOP)
        frame()
        actions.externalTrip.onStep(HandoffMode.NEXT)
        assertEquals("the stay was over just then", listOf("ARRIVE", "NEXT"), done)
    }

    private fun TestScope.aMomentLater(frame: () -> Unit) {
        advanceTimeBy(1_000)
        frame()
    }

    private fun test(body: TestScope.(frame: () -> Unit) -> Unit) =
        effectsTest({ actions = actionsMeantNow(requireNotNull(state.plan), state, everything) }, body)
}
