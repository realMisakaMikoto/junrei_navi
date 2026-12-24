package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.navigation.Guidance
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.RouteTextCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationSentencesTest {
    private val line = ride(line = "地铁2号线", direction = "西站", from = "东站", to = "南站")

    @Test
    fun `on a road the turn ahead is told with how far it is`() {
        val sentence = roadSentence(Guidance(turn = null, instruction = "右转", distanceMeters = 124.0))

        assertEquals("120 米后，右转", sentence.shown)
        assertEquals("120 米后，右转", sentence.spoken)
        assertFalse("the next direction does not wait for this one", sentence.isNews)
    }

    @Test
    fun `a turn nobody knows the distance of is not told as if it were right here`() {
        val withoutPosition = roadSentence(Guidance(turn = null, instruction = "右转", distanceMeters = null))
        val alreadyTurning = roadSentence(Guidance(null, "右转", distanceMeters = null, isInstructionAhead = false))

        assertEquals("右转", withoutPosition.shown)
        assertNull(withoutPosition.spoken)
        assertEquals("the turn under way needs no distance", "右转", alreadyTurning.spoken)
    }

    @Test
    fun `just before a place its name is told, not that some destination is near`() {
        val guidance = Guidance(TurnKind.ARRIVE, "步行200米到达目的地", distanceMeters = 48.0, wayMeters = 200.0)

        assertEquals("50 米后，到达 神社", roadSentence(guidance).spoken)
        assertEquals("the way there comes first", guidance.instruction, roadSentence(guidance.copy(distanceMeters = 195.0)).spoken)
    }

    @Test
    fun `a road without words names where it leads`() {
        val trip = testTrip(TravelMode.WALK, walkLeg(to = "神社"), walkLeg())

        assertEquals("前往 神社", trip.sentenceAt(0, NavigationState.NAVIGATING).spoken)
        assertEquals("回到起点", trip.sentenceAt(1, NavigationState.NAVIGATING).spoken)
    }

    @Test
    fun `a ride says what to get on, which way it goes and where to get off`() {
        assertEquals("乘坐 地铁2号线，开往 西站，在 南站 下车", rideSentence(line).spoken)
        assertEquals("乘坐 地铁2号线，在 南站 下车", rideSentence(line.copy(direction = " ")).spoken)
        assertEquals("乘坐公共交通，在 南站 下车", rideSentence(ride(to = "南站")).spoken)
        assertEquals("the type of a vehicle is no word for a user", "乘坐公共交通", rideSentence(ride()).spoken)
        assertEquals("乘坐公共交通", rideSentence(null).spoken)
    }

    @Test
    fun `a ride that does not run is told instead of being recommended`() {
        val sentence = rideSentence(line.copy(cancelled = true))

        assertEquals(NavigationCopy.CANCELLED, sentence.spoken)
        assertTrue(sentence.isNews)
    }

    @Test
    fun `a walk to a station names the station, in the words of any service`() {
        listOf("步行至南口", "步行到东站", RouteTextCopy.WALK_TO_NEXT, RouteTextCopy.WALK_ON, " ").forEach { words ->
            val trip = testTrip(TravelMode.TRANSIT, walkLeg(words), rideLeg(line, to = "神社"))
            val sentence = trip.sentenceAt(0, NavigationState.NAVIGATING)

            assertEquals(words, "步行到 东站", sentence.shown)
            assertEquals(words, "步行到 东站", sentence.spoken)
        }
    }

    @Test
    fun `the first words of a walk come with where it leads, the others alone`() {
        // Google cuts a walk into a leg for every turn; another service gives it several steps.
        val trip = testTrip(
            TravelMode.TRANSIT,
            walkLeg("向北走", "左转"),
            walkLeg("右转"),
            rideLeg(line),
            walkLeg("向东走", to = "神社"),
        )

        val first = trip.sentenceAt(0, NavigationState.NAVIGATING)
        assertEquals("向北走", first.shown)
        assertEquals("步行到 东站，向北走", first.spoken)
        assertEquals("左转", trip.sentenceAt(0, NavigationState.NAVIGATING, stepIndex = 1).spoken)
        assertEquals("右转", trip.sentenceAt(1, NavigationState.NAVIGATING).spoken)
        assertEquals("步行到 神社，向东走", trip.sentenceAt(3, NavigationState.NAVIGATING).spoken)
    }

    @Test
    fun `the words of a walk stand on one line, also where Google writes several`() {
        val trip = testTrip(TravelMode.TRANSIT, walkLeg("向南走", "左转\n 目的地在右侧", to = "神社"))
        val lastTurn = trip.sentenceAt(0, NavigationState.NAVIGATING, stepIndex = 1)

        assertEquals("左转，目的地在右侧", lastTurn.shown)
        assertEquals("左转，目的地在右侧", lastTurn.spoken)
    }

    @Test
    fun `where a walk leads is said once, however many steps only name it again`() {
        val trip = testTrip(TravelMode.TRANSIT, walkLeg("步行至东站", "步行至东站"), walkLeg("步行至东站"), rideLeg(line, to = "神社"))

        assertEquals("步行到 东站", trip.sentenceAt(0, NavigationState.NAVIGATING).spoken)
        listOf(trip.sentenceAt(0, NavigationState.NAVIGATING, stepIndex = 1), trip.sentenceAt(1, NavigationState.NAVIGATING)).forEach {
            assertEquals("步行到 东站", it.shown)
            assertNull(it.spoken)
        }
    }

    @Test
    fun `a walk after a place is another walk, also when it goes on the same way`() {
        val trip = testTrip(TravelMode.TRANSIT, walkLeg("向北走", to = "神社"), walkLeg("向北走", to = "咖啡店"))

        assertEquals("步行到 咖啡店，向北走", trip.sentenceAt(1, NavigationState.NAVIGATING).spoken)
    }

    @Test
    fun `the walk after the last place leads back to the start`() {
        val trip = testTrip(TravelMode.TRANSIT, walkLeg(to = "神社"), walkLeg("向南走"))

        assertEquals("步行到 起点，向南走", trip.sentenceAt(1, NavigationState.NAVIGATING).spoken)
        assertEquals("已回到起点", trip.sentenceAt(1, NavigationState.ARRIVING).spoken)
    }

    @Test
    fun `a taxi is met first, and brings the user near the station`() {
        val trip = testTrip(
            TravelMode.TRANSIT,
            walkLeg("步行前往下一站"),
            taxiLeg(RouteTextCopy.TAXI_TO_NEXT, "左转"),
            walkLeg("步行至东站"),
            rideLeg(line.copy(departureStop = null)),
            taxiLeg(to = "神社"),
        )

        assertEquals("步行到 上车点", trip.sentenceAt(0, NavigationState.NAVIGATING).spoken)
        assertEquals("打车到 出发站", trip.sentenceAt(1, NavigationState.NAVIGATING).spoken)
        assertNull("the driver needs no directions", trip.sentenceAt(1, NavigationState.NAVIGATING, stepIndex = 1).spoken)
        assertEquals("步行到 出发站", trip.sentenceAt(2, NavigationState.NAVIGATING).spoken)
        assertEquals("打车到 神社", trip.sentenceAt(4, NavigationState.NAVIGATING).spoken)
    }

    @Test
    fun `each kind of end of a leg says what it is`() {
        val trip = testTrip(TravelMode.TRANSIT, walkLeg("步行至东站"), rideLeg(line), rideLeg(ride()), walkLeg(to = "神社"))

        val atStation = trip.sentenceAt(0, NavigationState.ARRIVING)
        assertEquals("步行到 东站", atStation.shown)
        assertNull("a walk ends in the ride that is told next", atStation.spoken)
        assertEquals("准备在 南站 下车", trip.sentenceAt(1, NavigationState.ARRIVING).spoken)
        assertEquals("准备下车", trip.sentenceAt(2, NavigationState.ARRIVING).spoken)
        assertEquals("已到 神社", trip.sentenceAt(3, NavigationState.ARRIVING).spoken)
        assertTrue((1..3).all { trip.sentenceAt(it, NavigationState.ARRIVING).isNews })
    }

    @Test
    fun `leaving a place names the next one, and a change of trains only its ride`() {
        val trip = testTrip(TravelMode.TRANSIT, rideLeg(ride(), to = "神社"), rideLeg(ride()), rideLeg(line, to = "咖啡店"), walkLeg())

        val leaving = trip.sentenceAt(0, NavigationState.NEXT_STOP)
        assertEquals("前往 咖啡店", leaving.spoken)
        assertTrue(leaving.isNews)
        val changing = trip.sentenceAt(1, NavigationState.NEXT_STOP)
        assertEquals("乘坐 地铁2号线，开往 西站，在 南站 下车", changing.shown)
        assertNull("it is said as soon as it is under way", changing.spoken)
        assertEquals("回到起点", trip.sentenceAt(2, NavigationState.NEXT_STOP).spoken)
        assertNull("the end of the trip follows", trip.sentenceAt(3, NavigationState.NEXT_STOP).spoken)
    }

    @Test
    fun `during a stay the place is shown, and not told a second time`() {
        val trip = testTrip(TravelMode.WALK, walkLeg(to = "神社"), walkLeg(to = "咖啡店"))

        val stay = trip.sentenceAt(0, NavigationState.DWELLING, reached = setOf("神社"))
        assertEquals("已到 神社", stay.shown)
        assertNull(stay.spoken)
    }

    @Test
    fun `a stay reopened after the app was closed names the place reached last`() {
        // The rest was planned again, so no leg leads to the place any more.
        val trip = testTrip(TravelMode.WALK, walkLeg(to = "神社"), walkLeg(to = "咖啡店"), walkLeg(to = "学校"))
        val rest = trip.copy(orderedPoints = trip.orderedPoints.drop(2), legs = trip.legs.drop(2))
        val reached = linkedSetOf("神社", "咖啡店")

        assertEquals("已到 咖啡店", rest.sentenceAt(-1, NavigationState.DWELLING, reached = reached).shown)
        assertEquals("前往 学校", rest.sentenceAt(-1, NavigationState.NEXT_STOP, reached = reached).spoken)
    }

    @Test
    fun `the beginning and the end are plain words`() {
        val trip = testTrip(TravelMode.WALK, walkLeg(to = "神社"))

        assertEquals(ExternalMapCopy.READY, trip.sentenceAt(0, NavigationState.PLANNED).shown)
        assertNull(trip.sentenceAt(0, NavigationState.PLANNED).spoken)
        val finished = trip.sentenceAt(0, NavigationState.COMPLETED, reached = setOf("神社"))
        assertEquals(NavigationCopy.FINISHED, finished.spoken)
        assertTrue(finished.isNews)
        assertEquals(NavigationCopy.ENDED, trip.sentenceAt(0, NavigationState.ENDED).shown)
        assertNull(trip.sentenceAt(0, NavigationState.ENDED).spoken)
    }

    @Test
    fun `a trip through several works names the place and not the work it belongs to`() {
        val trip = testTrip(TravelMode.WALK, walkLeg(to = "《作品》· 神社"), walkLeg(to = "《别的作品》· 咖啡店"))

        assertEquals("已到 神社", trip.sentenceAt(0, NavigationState.ARRIVING).spoken)
        assertEquals("前往 咖啡店", trip.sentenceAt(0, NavigationState.NEXT_STOP).spoken)
    }

    @Test
    fun `a trip whose places are all gone ends without an empty sentence`() {
        val trip = testTrip(TravelMode.TRANSIT)

        NavigationState.entries.forEach { state ->
            assertTrue(state.name, trip.sentenceAt(0, state).shown.isNotBlank())
        }
    }

    private fun roadSentence(guidance: Guidance): NavigationSentence {
        val trip = testTrip(TravelMode.WALK, walkLeg("向北走", "右转", to = "神社"))
        val update = trip.updateAt(0, NavigationState.NAVIGATING, instruction = guidance.spoken()).copy(guidance = guidance)
        return navigationSentence(trip, update)
    }

    private fun rideSentence(details: TransitLegDetails?): NavigationSentence =
        testTrip(TravelMode.TRANSIT, rideLeg(details), walkLeg(to = "神社")).sentenceAt(0, NavigationState.NAVIGATING)

    private fun TourPlan.sentenceAt(
        legIndex: Int,
        state: NavigationState,
        stepIndex: Int = 0,
        reached: Set<String> = emptySet(),
    ): NavigationSentence = navigationSentence(this, updateAt(legIndex, state, stepIndex, reached))
}
