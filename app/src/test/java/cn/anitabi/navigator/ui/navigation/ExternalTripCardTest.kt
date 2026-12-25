package cn.anitabi.navigator.ui.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.forExternalMap
import cn.anitabi.navigator.navigation.externalTripStep
import cn.anitabi.navigator.navigation.externalTripStepLabel
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalTripCardTest {
    private val plan = NavigationFixtures.plan().forExternalMap(ExternalMapApp.GOOGLE_MAPS)
    private val asked = mutableListOf<String>()
    private val actions = ExternalTripActions(
        onStep = { asked += it.name },
        onPause = { asked += "PAUSE" },
        onResume = { asked += "RESUME" },
    )
    private val openGoogleMaps = ExternalMapCopy.openIn(ExternalMapApp.GOOGLE_MAPS)

    @Test
    fun `on the way opening the map app leads on`() {
        val card = card(NavigationState.NAVIGATING)

        assertEquals(listOf(openGoogleMaps, NavigationCopy.ARRIVED), card.first().map { it.label })
        assertEquals("OPEN", askedByTheOneInInk(card))
    }

    @Test
    fun `close to the place confirming the arrival leads on, and the map app stays within reach`() {
        val card = card(NavigationState.ARRIVING)

        assertEquals(listOf(openGoogleMaps, ExternalMapCopy.CONFIRM_ARRIVAL), card.first().map { it.label })
        assertEquals("ARRIVE", askedByTheOneInInk(card))
        card.first().first().onClick()
        assertEquals("OPEN", asked.last())
    }

    @Test
    fun `a paused trip leads on with going on, not with the end`() {
        val card = card(NavigationState.NAVIGATING, isPaused = true)

        assertEquals(listOf(listOf(NavigationCopy.END_TRIP, ExternalMapCopy.RESUME)), card.map { line -> line.map { it.label } })
        assertEquals("RESUME", askedByTheOneInInk(card))
        card.single().first().onClick()
        assertEquals("END", asked.last())
    }

    @Test
    fun `pausing puts the way back where the finger is, not the end`() {
        val running = card(NavigationState.NAVIGATING).last().map { it.label }
        val paused = card(NavigationState.NAVIGATING, isPaused = true).last().map { it.label }

        assertEquals(running.indexOf(ExternalMapCopy.PAUSE), paused.indexOf(ExternalMapCopy.RESUME))
        assertEquals(running.indexOf(NavigationCopy.END_TRIP), paused.indexOf(NavigationCopy.END_TRIP))
    }

    @Test
    fun `the card leads on with the step the floating window has`() {
        (NavigationState.entries - OVER).forEach { state ->
            assertEquals("$state", externalTripStep(progress(state))?.name, askedByTheOneInInk(card(state)))
        }

        val atPlace = card(NavigationState.NEXT_STOP).first().single()
        assertEquals(externalTripStepLabel(plan, progress(NavigationState.NEXT_STOP)), atPlace.label)
    }

    @Test
    fun `a trip that is over asks for nothing`() {
        OVER.forEach { assertEquals("$it", 0, card(it).size) }
    }

    private fun askedByTheOneInInk(card: List<List<ExternalTripButton>>): String {
        card.flatten().single { it.leadsOn }.onClick()
        return asked.last()
    }

    private fun card(state: NavigationState, isPaused: Boolean = false) =
        externalTripButtons(plan, progress(state).copy(isPaused = isPaused), isRunning = !isPaused, actions)

    private fun progress(state: NavigationState) = NavigationProgress(plan.id, state = state)

    private companion object {
        val OVER = setOf(NavigationState.COMPLETED, NavigationState.ENDED)
    }
}
