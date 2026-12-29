package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HandoffConversationTest {
    private val target = MapTarget("目的地", GeoPoint(31.2, 121.4), TravelMode.BIKE)
    private val choice = MapChoice(MapOption(BAIDU_MAPS, "百度地图", false), false)

    private val arrive = HandoffRequest(HandoffMode.ARRIVE, "trip", legIndex = 1)
    private val end = HandoffRequest(HandoffMode.END, "trip", legIndex = 1)

    @Test
    fun `the second of two taps does not ask for the same step again`() = runTest {
        val service = Service()
        val page = service.conversation(this)
        page.begin(arrive)
        runCurrent()
        page.begin(arrive, isNew = true)
        runCurrent()
        assertEquals(listOf(arrive), service.asked)

        service.answer(HandoffResult.Done(isTripOver = true))
        runCurrent()
        assertEquals(HandoffUiState.Done(isTripOver = true), page.state.value)
        page.begin(arrive, isNew = true)
        runCurrent()
        assertEquals("The page is about to close", HandoffUiState.Done(isTripOver = true), page.state.value)
        assertEquals(1, service.asked.size)
    }

    @Test
    fun `a tap that comes after the question was answered does not bring the question back`() = runTest {
        val service = Service()
        val page = service.conversation(this)
        page.begin(arrive)
        service.answer(HandoffResult.AskAboutEarlyArrival)
        runCurrent()
        assertEquals(HandoffUiState.AskAboutEarlyArrival, page.state.value)

        page.confirm()
        page.begin(arrive, isNew = true)
        runCurrent()
        assertEquals(listOf(arrive, arrive.copy(isEarlyArrivalConfirmed = true)), service.asked)
        assertEquals(HandoffUiState.Working, page.state.value)
    }

    @Test
    fun `the button used again while the question is open asks from where the user is now`() = runTest {
        val service = Service()
        val page = service.conversation(this)
        page.begin(arrive)
        service.answer(HandoffResult.AskAboutEarlyArrival)
        runCurrent()

        page.begin(arrive, isNew = true)
        runCurrent()
        assertEquals("They may have walked on since", listOf(arrive, arrive), service.asked)
        service.answer(HandoffResult.Done(isTripOver = false))
        runCurrent()
        assertEquals(HandoffUiState.Done(isTripOver = false), page.state.value)
    }

    @Test
    fun `the second of two taps leaves the map that is about to open alone`() = runTest {
        val next = HandoffRequest(HandoffMode.NEXT, "trip", legIndex = 1)
        val service = Service()
        val page = service.conversation(this)
        page.begin(next)
        service.answer(HandoffResult.Open(target, 1))
        runCurrent()

        page.begin(next, isNew = true)
        runCurrent()
        assertEquals(listOf(next), service.asked)
        assertEquals(HandoffUiState.Choose(target), page.state.value)
    }

    @Test
    fun `after a failure the same button tries again`() = runTest {
        val service = Service()
        val page = service.conversation(this)
        page.begin(arrive)
        service.answer(HandoffResult.Failed("no"))
        runCurrent()
        assertEquals(HandoffUiState.Failed("no"), page.state.value)

        page.begin(arrive, isNew = true)
        runCurrent()
        assertEquals(listOf(arrive, arrive), service.asked)
    }

    @Test
    fun `another button takes over from the one before`() = runTest {
        val service = Service()
        val page = service.conversation(this)
        page.begin(arrive)
        runCurrent()
        page.begin(end, isNew = true)
        service.answer(HandoffResult.Done(isTripOver = false))
        runCurrent()
        assertEquals("The late answer is for the other step", HandoffUiState.AskAboutEnding, page.state.value)
        assertEquals(listOf(arrive), service.asked)
    }

    @Test
    fun `a page that comes back after a rotation asks nothing twice`() = runTest {
        val service = Service()
        val page = service.conversation(this)
        page.begin(arrive)
        runCurrent()
        page.begin(arrive)
        runCurrent()
        assertEquals(1, service.asked.size)
    }

    @Test
    fun `without an answer the page says so and can open the leg again once it was opened`() = runTest {
        val service = Service()
        val page = service.conversation(this)
        page.begin(HandoffRequest(HandoffMode.NEXT, "trip", legIndex = 1))
        advanceTimeBy(10_001L)
        assertEquals(HandoffUiState.Failed(ExternalMapCopy.NO_ANSWER), page.state.value)

        page.retry()
        service.answer(HandoffResult.Open(target, 1))
        runCurrent()
        assertEquals(HandoffUiState.Choose(target), page.state.value)
        page.choose(choice)
        service.answer(HandoffResult.Open(target, 2))
        runCurrent()
        assertEquals(HandoffUiState.Open(target, choice), page.state.value)
        page.fail("not installed")
        page.retry()
        runCurrent()
        assertEquals("The step itself is done", HandoffRequest(HandoffMode.OPEN, "trip", legIndex = 2), service.asked.last())
    }

    @Test
    fun `cancel or copy from the chooser never approves NEXT and a missing map retries OPEN`() = runTest {
        val next = HandoffRequest(HandoffMode.NEXT, "trip", 1)
        val service = Service()
        val page = service.conversation(this)
        page.begin(next)
        service.answer(HandoffResult.Open(target, 1))
        runCurrent()
        assertEquals(listOf(next), service.asked)
        assertEquals(HandoffUiState.Choose(target), page.state.value)
        page.choose(choice)
        page.choose(choice)
        service.answer(HandoffResult.Open(target, 2))
        runCurrent()
        assertEquals(listOf(next, next.copy(approvedTarget = target)), service.asked)
        page.mapMissing()
        assertEquals(HandoffUiState.Choose(target, 1), page.state.value)
        page.choose(choice)
        runCurrent()
        assertEquals(HandoffRequest(HandoffMode.OPEN, "trip", 2, approvedTarget = target), service.asked.last())
    }

    /** Keeps what it was asked, and answers when the test says so. */
    private class Service {
        val asked = mutableListOf<HandoffRequest>()
        private var answer = CompletableDeferred<HandoffResult>()

        fun conversation(scope: TestScope) = HandoffConversation(scope.backgroundScope) { request ->
            asked += request
            answer.await().also { answer = CompletableDeferred() }
        }

        fun answer(result: HandoffResult) = answer.complete(result)
    }
}
