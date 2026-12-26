package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.RouteStep
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.isStationName
import cn.anitabi.navigator.core.navigation.Town.ARRIVAL
import cn.anitabi.navigator.core.navigation.Town.DEPARTURE
import cn.anitabi.navigator.core.navigation.Town.LAST_WALK
import cn.anitabi.navigator.core.navigation.Town.METERS_PER_SECOND_ON_FOOT
import cn.anitabi.navigator.core.navigation.Town.RIDE
import cn.anitabi.navigator.core.navigation.Town.WALK_TO_IT
import cn.anitabi.navigator.core.navigation.Town.at
import cn.anitabi.navigator.core.navigation.Town.leg
import cn.anitabi.navigator.core.navigation.Town.station
import cn.anitabi.navigator.core.navigation.Town.trip
import cn.anitabi.navigator.core.navigation.Town.withTimes
import cn.anitabi.navigator.core.navigation.Town.withoutTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kyoto Station is half a kilometre long, and under its roof a position is wrong by a hundred metres. */
class ArrivalWatchTest {
    private val place = at(10_600, 0)
    private val early = DEPARTURE - 3_600_000L

    /** One kilometre on foot to the first station, unless it is [walkFrom] somewhere else. */
    private fun toTheStation(vehicle: String = "TRAIN", walkFrom: GeoPoint = at(-1_000, 0)): TourPlan =
        trip(withTimes.copy(vehicleMode = vehicle), listOf(station, place)).let { trip ->
            trip.copy(legs = listOf(leg(listOf(walkFrom, at(0, 0)))) + trip.legs.drop(1), initialStart = walkFrom)
        }

    /** After how many seconds of standing [meters] from its end the walk to the station is over; null after five minutes. */
    private fun secondsUntilThere(meters: Int, accuracy: Double, trip: TourPlan = toTheStation()): Int? {
        val guided = GuidedInTown(trip, WALK_TO_IT, startsAt = early)
        return (0..300).firstOrNull { guided.seen(at(-meters, 0), accuracy).progress.state != NavigationState.NAVIGATING }
    }

    @Test
    fun `a station is reached close by at once, and around it after a while`() {
        assertEquals(0, secondsUntilThere(60, accuracy = 20.0))
        assertEquals("the phone sees no sky any more", 15, secondsUntilThere(149, accuracy = 80.0))
        assertEquals(90, secondsUntilThere(61, accuracy = 20.0))
        assertEquals(90, secondsUntilThere(149, accuracy = 20.0))
        assertEquals(150, secondsUntilThere(151, accuracy = 20.0))
        assertEquals(150, secondsUntilThere(299, accuracy = 80.0))
        assertEquals(null, secondsUntilThere(301, accuracy = 20.0))
        assertEquals("too coarse to tell anything", null, secondsUntilThere(20, accuracy = 151.0))
    }

    @Test
    fun `a stop in the street is as small as before, only somebody waiting beside it is there as well`() {
        for (vehicle in listOf("BUS", "TRAM", "FERRY")) {
            val trip = toTheStation(vehicle)
            assertEquals(vehicle, 0, secondsUntilThere(35, accuracy = 20.0, trip))
            assertEquals(vehicle, 90, secondsUntilThere(36, accuracy = 20.0, trip))
            assertEquals(vehicle, 90, secondsUntilThere(99, accuracy = 80.0, trip))
            assertEquals(vehicle, null, secondsUntilThere(101, accuracy = 20.0, trip))
        }
    }

    /** In a hotel beside the station, looking at when to leave. */
    @Test
    fun `whoever has not set out yet is not at the station`() {
        for (meters in listOf(120, 200, 290)) for (accuracy in listOf(20.0, 80.0)) {
            val trip = toTheStation(walkFrom = at(-meters, 0))
            assertEquals("$meters m, exact to $accuracy m", null, secondsUntilThere(meters, accuracy, trip))
        }
        for (meters in listOf(120, 200, 290)) assertEquals("on the way", 0, secondsUntilThere(55, 20.0, toTheStation(walkFrom = at(-meters, 0))))
        assertEquals("under its roof", 15, secondsUntilThere(55, 80.0, toTheStation(walkFrom = at(-290, 0))))
        assertEquals("it can still be the hotel", null, secondsUntilThere(55, 80.0, toTheStation(walkFrom = at(-120, 0))))
    }

    /** Through a night indoors some positions are off by far more than most. */
    @Test
    fun `a stray position in the hotel does not end the walk to the station`() {
        val guided = GuidedInTown(toTheStation(walkFrom = at(-200, 0)), WALK_TO_IT, startsAt = early)
        repeat(20) {
            guided.stand(at(-200, 0), seconds = 60, accuracyMeters = 30.0)
            guided.stand(at(-145, 0), seconds = 20, accuracyMeters = 80.0)
            guided.stand(at(-20, 0), seconds = 5, accuracyMeters = 80.0)
        }
        assertEquals(WALK_TO_IT, guided.engine.progress.legIndex)
    }

    /** A street beside the tracks leads past the station to a crossing, and the way in is on the other side. */
    @Test
    fun `whoever walks past the station to its entrance is told every turn`() {
        for (aside in listOf(-120, -150, -200)) {
            val way = listOf(at(-600, aside), at(120, aside), at(120, 0), at(0, 0))
            val trip = toTheStation().let { trip ->
                val streets = way.dropLast(1).mapIndexed { index, place -> RouteStep("转弯$index", 500.0, 400.0, coordinate = place) }
                trip.copy(legs = listOf(leg(way).copy(steps = streets)) + trip.legs.drop(1))
            }
            val guided = GuidedInTown(trip, WALK_TO_IT, startsAt = early)
            guided.move(METERS_PER_SECOND_ON_FOOT, way[0], way[1], way[2])
            assertEquals("$aside m aside", WALK_TO_IT to 2, guided.engine.progress.let { it.legIndex to it.stepIndex })
            guided.move(METERS_PER_SECOND_ON_FOOT, way[2], at(55, 0))
            assertEquals("$aside m aside", RIDE, guided.engine.progress.legIndex)
        }
    }

    @Test
    fun `one position gone astray does not start the time again, and leaving does`() {
        fun secondsWith(strays: Int): Int {
            val guided = GuidedInTown(toTheStation(), WALK_TO_IT, startsAt = early)
            guided.stand(at(-140, 0), seconds = 60)
            guided.stand(at(-500, 0), seconds = strays)
            return (1..200).first { guided.seen(at(-140, 0)).progress.state != NavigationState.NAVIGATING }
        }
        assertEquals("90 s in all", 90, secondsWith(strays = 1) + 60)
        assertEquals("90 s in all", 90 - 60 - 8, secondsWith(strays = 9))
        assertEquals("from the beginning", 91, secondsWith(strays = 11))
    }

    /** Nobody is told less of the way because they walk slowly or the station is large. */
    @Test
    fun `whoever is still coming closer is on the way until the station`() {
        for (speed in listOf(0.7, METERS_PER_SECOND_ON_FOOT)) {
            val guided = GuidedInTown(toTheStation(), WALK_TO_IT, startsAt = early)
            guided.move(speed, at(-400, 0), at(-65, 0))
            assertEquals("at $speed m/s", WALK_TO_IT, guided.engine.progress.legIndex)
            guided.move(speed, at(-65, 0), at(-55, 0))
            assertEquals("at $speed m/s", RIDE, guided.engine.progress.legIndex)
        }
    }

    @Test
    fun `a last turn beside the station is still told`() {
        val corner = at(0, -50)
        val trip = toTheStation().let { trip ->
            val streets = listOf(at(-1_000, -50) to "向北走", corner to "右转").map { (place, words) -> RouteStep(words, 500.0, 400.0, coordinate = place) }
            val walk = leg(listOf(at(-1_000, -50), corner, at(0, 0))).copy(steps = streets)
            trip.copy(legs = listOf(walk) + trip.legs.drop(1))
        }
        val guided = GuidedInTown(trip, WALK_TO_IT, startsAt = early)
        val seen = guided.move(METERS_PER_SECOND_ON_FOOT, at(-200, -50), at(-31, -50))
        assertEquals("58 m from the station", 0 to 0, seen.last().progress.let { it.legIndex to it.stepIndex })
        val turning = guided.seenAt(at(-29, -50)).progress
        assertEquals("the turn has begun, and nothing is left to be told", 1, turning.stepIndex)
    }

    /** What [meters] before the last station of a train says, whose clock would end it only at [ARRIVAL]. */
    private fun ridingUntil(meters: Int, secondsBeforeArrival: Int, seconds: Int, accuracy: Double = 20.0, vehicle: String = "TRAIN"): Int {
        val guided = GuidedInTown(toTheStation(vehicle), RIDE, startsAt = ARRIVAL - secondsBeforeArrival * 1_000L)
        guided.stand(at(10_000 - meters, 0), seconds, accuracy)
        guided.stand(at(10_000 - meters, 0), seconds = 2, accuracy)
        return guided.engine.progress.legIndex
    }

    @Test
    fun `a train is there once it stands in the station, or has been around it when it is due`() {
        assertEquals(LAST_WALK, ridingUntil(140, secondsBeforeArrival = 600, seconds = 11))
        assertEquals("not yet", RIDE, ridingUntil(140, secondsBeforeArrival = 600, seconds = 7))
        assertEquals("roughly seen", LAST_WALK, ridingUntil(140, secondsBeforeArrival = 600, seconds = 11, accuracy = 120.0))
        assertEquals("further away, long before its time", RIDE, ridingUntil(290, secondsBeforeArrival = 600, seconds = 120))
        assertEquals("and close to it", LAST_WALK, ridingUntil(290, secondsBeforeArrival = 170, seconds = 61))
        assertEquals("but not at once", RIDE, ridingUntil(290, secondsBeforeArrival = 170, seconds = 50))
        assertEquals("not from so far", RIDE, ridingUntil(310, secondsBeforeArrival = 170, seconds = 100))
        assertEquals("a bus stops at every corner", RIDE, ridingUntil(100, secondsBeforeArrival = 170, seconds = 100, vehicle = "BUS"))
    }

    @Test
    fun `a train rolling in is still under way`() {
        val guided = GuidedInTown(toTheStation(), RIDE, startsAt = ARRIVAL - 600_000L)
        guided.move(14.0, at(8_000, 0), at(9_950, 0))
        assertEquals(RIDE, guided.engine.progress.legIndex)
    }

    /** [name] is what the place is called; it lies on foot from the station, and the user stands [meters] short of it. */
    private fun secondsUntilAt(name: String, meters: Int, accuracy: Double): Int? {
        val plan = trip(withTimes, listOf(station, place)).let { trip ->
            val named = trip.selectedPoints.map { it.copy(name = name) }
            trip.copy(selectedPoints = named, orderedPoints = named)
        }
        val guided = GuidedInTown(plan, LAST_WALK, startsAt = ARRIVAL + 600_000L)
        return (0..300).firstOrNull { guided.seen(at(10_600 - meters, 0), accuracy).progress.completedPointIds.isNotEmpty() }
    }

    @Test
    fun `a place is reached as exactly as the position can tell it`() {
        assertEquals(0, secondsUntilAt("神社", 35, accuracy = 20.0))
        assertEquals("on the other side of the street", null, secondsUntilAt("神社", 36, accuracy = 20.0))
        assertEquals("it can be there", 30, secondsUntilAt("神社", 45, accuracy = 50.0))
        assertEquals(30, secondsUntilAt("神社", 95, accuracy = 100.0))
        assertEquals("not that far", null, secondsUntilAt("神社", 105, accuracy = 140.0))
        assertEquals(null, secondsUntilAt("神社", 95, accuracy = 80.0))
    }

    @Test
    fun `a place that is a station is as large as one`() {
        assertEquals(0, secondsUntilAt("京都站", 35, accuracy = 20.0))
        assertEquals(90, secondsUntilAt("京都站", 145, accuracy = 20.0))
        assertEquals(30, secondsUntilAt("京都站", 145, accuracy = 80.0))
        assertEquals(null, secondsUntilAt("京都站", 155, accuracy = 80.0))
        assertEquals(null, secondsUntilAt("京都站前", 145, accuracy = 80.0))
    }

    /** Two places [meters] apart on a trip by [mode], and whether the second is ticked off while the user is still at the first. */
    private fun isSecondTicked(name: String, meters: Int, accuracy: Double, mode: TravelMode = TravelMode.WALK, asideMeters: Int = 0): Boolean {
        val plan = trip(withTimes, listOf(at(0, 0), at(meters, 0))).let { trip ->
            val named = trip.selectedPoints.map { it.copy(name = name) }
            trip.copy(mode = mode, legs = listOf(trip.legs.last().copy(mode = mode)), selectedPoints = named, orderedPoints = named)
        }
        val guided = GuidedInTown(plan, WALK_TO_IT)
        guided.stand(at(asideMeters, 0), seconds = 300, accuracyMeters = accuracy)
        return guided.engine.progress.completedPointIds.isNotEmpty()
    }

    @Test
    fun `the next place is not reached from the one before it`() {
        for (accuracy in listOf(20.0, 45.0, 80.0)) {
            assertFalse("a station 120 m away, exact to $accuracy m", isSecondTicked("宇治站", 120, accuracy))
            assertFalse("a shrine 70 m away, exact to $accuracy m", isSecondTicked("神社", 70, accuracy))
            assertFalse("a shrine 40 m away, exact to $accuracy m", isSecondTicked("神社", 40, accuracy))
        }
        assertFalse("going around at the first", isSecondTicked("宇治站", 120, accuracy = 20.0, asideMeters = 45))
        assertTrue("half the way there", isSecondTicked("宇治站", 200, accuracy = 20.0, asideMeters = 100))
    }

    @Test
    fun `whoever has just got off beside a place is still led there`() {
        fun isReached(name: String): Boolean {
            val plan = trip(withTimes, listOf(station, at(10_080, 0))).let { trip ->
                val named = trip.selectedPoints.map { it.copy(name = name) }
                trip.copy(selectedPoints = named, orderedPoints = named)
            }
            val guided = GuidedInTown(plan, LAST_WALK, startsAt = ARRIVAL + 600_000L)
            guided.stand(station, seconds = 60, accuracyMeters = 90.0)
            return guided.engine.progress.completedPointIds.isNotEmpty()
        }
        assertFalse(isReached("神社"))
        assertTrue("unless it is that station", isReached("京都站"))
    }

    @Test
    fun `a car at a red light in front of a station has not arrived`() {
        val way = listOf(at(-900, 0), at(-140, 0), at(-140, 100), at(0, 0))
        val plan = trip(withTimes, way).let { trip ->
            val named = trip.selectedPoints.map { it.copy(name = "京都站") }
            val streets = way.dropLast(1).map { RouteStep("左转", 300.0, 60.0, coordinate = it) }
            val drive = trip.legs.last().copy(mode = TravelMode.DRIVE, steps = streets)
            trip.copy(mode = TravelMode.DRIVE, legs = listOf(drive), selectedPoints = named, orderedPoints = named)
        }
        val guided = GuidedInTown(plan, WALK_TO_IT)
        guided.move(10.0, at(-900, 0), at(-145, 0))
        guided.stand(at(-145, 0), seconds = 200)
        assertEquals(NavigationState.NAVIGATING, guided.engine.progress.state)
    }

    @Test
    fun `a train that waits beside a station of the trip has not brought anybody there`() {
        val plan = trip(withoutTimes, listOf(station, place)).let { trip ->
            val named = trip.selectedPoints.map { it.copy(name = "旧站") }
            trip.copy(selectedPoints = named, orderedPoints = named)
        }
        val guided = GuidedInTown(plan, LAST_WALK)
        guided.move(10.0, at(10_000, 0), at(10_500, 0), at(12_000, 0))
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)
    }

    @Test
    fun `nobody has left a station by going to its other end`() {
        fun stateAfterWalking(name: String): NavigationState {
            val plan = trip(withTimes, listOf(station, place)).let { trip ->
                val named = trip.selectedPoints.map { it.copy(name = name) }
                trip.copy(selectedPoints = named, orderedPoints = named)
            }
            val guided = GuidedInTown(plan, LAST_WALK, startsAt = ARRIVAL + 600_000L)
            guided.stand(place, seconds = 5)
            guided.move(METERS_PER_SECOND_ON_FOOT, place, at(10_780, 0))
            return guided.engine.progress.state
        }
        assertEquals(NavigationState.DWELLING, stateAfterWalking("京都站"))
        assertEquals("elsewhere it is far", NavigationState.COMPLETED, stateAfterWalking("神社"))
    }

    @Test
    fun `whoever has been at a later station for a while goes on from there`() {
        val guided = GuidedInTown(toTheStation(), WALK_TO_IT, startsAt = early)
        guided.stand(at(9_860, 0), seconds = 90)
        assertEquals("they could be coming by", WALK_TO_IT, guided.engine.progress.legIndex)
        guided.seen(at(9_860, 0))
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(emptySet<String>(), guided.engine.progress.completedPointIds)
    }

    /** Out of a tunnel, or straight into the station: the last exact position is from before the ride. */
    @Test
    fun `the way from that station is not measured from where the user was last seen exactly`() {
        val lastWalk = trip(withTimes, listOf(station, at(10_050, 0), place), streetNames = listOf("TEST_ONLY out", "TEST_ONLY on")).legs.last()
        val trip = toTheStation().let { it.copy(legs = it.legs.dropLast(1) + lastWalk) }
        val guided = GuidedInTown(trip, WALK_TO_IT, startsAt = early)
        guided.seen(at(-1_000, 0))
        guided.stand(at(10_100, 0), seconds = 91, accuracyMeters = 80.0)
        val update = guided.engine.onTick(early + 120_000L)
        assertEquals(LAST_WALK, guided.engine.progress.legIndex)
        assertEquals(600.0, update.remainingDistanceMeters, 1.0)
        assertEquals("no corner is known to be made", 0, guided.engine.progress.stepIndex)
        assertEquals(400.0, guided.seen(at(10_200, 0)).remainingDistanceMeters, 1.0)
    }

    @Test
    fun `a chosen place before that station is not skipped`() {
        val trip = toTheStation().let { trip -> trip.copy(legs = listOf(trip.legs[0].copy(destinationPointId = "a")) + trip.legs.drop(1)) }
        val guided = GuidedInTown(trip, WALK_TO_IT, startsAt = early)
        guided.stand(at(9_860, 0), seconds = 200)
        assertEquals(WALK_TO_IT, guided.engine.progress.legIndex)
    }

    /** They were taken to be at the station from 200 m away, and are still there when the train gets to its end. */
    @Test
    fun `whoever stays in the streets around the first station has not arrived with the train`() {
        val guided = GuidedInTown(toTheStation(), WALK_TO_IT, startsAt = DEPARTURE - 300_000L)
        guided.stand(at(-200, 0), seconds = 300)
        assertEquals("shown what leaves next", RIDE, guided.engine.progress.legIndex)
        guided.stand(at(-200, 0), seconds = 1_300)
        assertEquals(RIDE, guided.engine.progress.legIndex)
        guided.stand(at(-100, 0), seconds = 5)
        assertTrue("and once there they are told that it is gone", guided.engine.onTick(ARRIVAL + 110_000L).hasOldTimes)
    }

    @Test
    fun `whoever turned back before the station has not arrived with the train either`() {
        val guided = GuidedInTown(toTheStation(), WALK_TO_IT, startsAt = DEPARTURE - 600_000L)
        guided.stand(at(-250, 0), seconds = 160)
        assertEquals(RIDE, guided.engine.progress.legIndex)
        guided.move(METERS_PER_SECOND_ON_FOOT, at(-250, 0), at(-500, 0))
        guided.stand(at(-500, 0), seconds = 1_800)
        assertEquals(RIDE, guided.engine.progress.legIndex)
    }

    @Test
    fun `an ordinary trip on foot takes no notice of stations on the way`() {
        val plan = trip(withTimes, listOf(station, place)).let { trip ->
            trip.copy(mode = TravelMode.WALK, legs = listOf(leg(listOf(at(0, 0), at(1_000, 0))).copy(destinationPointId = "b")))
        }
        assertEquals(Goal.PLACE, plan.endOfLeg(0, timesHold = true)?.goal)
        assertEquals(null, plan.endOfLeg(1, timesHold = true))
    }

    @Test
    fun `a name says whether a place is a station`() {
        listOf("京都站", "京都駅", "JR京都駅", "豊郷駅", "丰乡站（近江铁道）", "宇治駅 (京阪)", "Kyoto Station", "东京火车站", "人民广场地铁站")
            .forEach { assertTrue(it, isStationName(it)) }
        listOf(
            "京都站前", "站前广场", "加油站", "公交站", "巴士站", "消防站", "変電所", "变电站", "道の駅", "道の駅 近江", "驿站",
            "Gas Station", "bus station", "Stationery", "车站旁的咖啡店", "豊郷小学校", "",
        ).forEach { assertFalse(it, isStationName(it)) }
    }
}
