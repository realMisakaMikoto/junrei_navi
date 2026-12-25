package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.RefreshLooks
import cn.anitabi.navigator.core.navigation.TransitRefreshPolicy
import cn.anitabi.navigator.core.navigation.stillWantsRoute
import cn.anitabi.navigator.core.routing.TourOptimizer
import java.time.Instant
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rides from a stop near a place, second by second: somebody boards or misses them while the way on
 * after the stay is looked up as [NavigationService] does it, and is found some seconds later. Seconds are
 * counted from when ride 1 should leave, and the next one leaves every ten minutes.
 */
class RidesAfterAStayTest {
    @Test
    fun `whoever boards beside the place is led on that ride, however fast and late it is and however long a look takes`() {
        for (speed in SPEEDS) for (late in listOf(0, 60, 105, 150)) for (answerAfter in ANSWERS) for (stayEndsAt in listOf(-60, UNTIL_THEY_GO)) {
            val case = "$speed m/s, $late s late, answer after $answerAfter s, stay until $stayEndsAt s"
            val town = Town(metersToStop = 40, speed)
            val guided = Guided(town, stayEndsAt, answerAfter)

            guided.go(until = 2_000, town.passenger(boardsAt = late))

            val aboard = guided.moments.filter { it.second in late + 35..town.rideSeconds - 10 }
            assertEquals(case, setOf("1"), aboard.map { it.line }.toSet())
            assertTrue("$case: it is not over", "harbour" in guided.placesReached)
        }
    }

    @Test
    fun `on the ride no other one is looked up, and a look under way is given up`() {
        val town = Town(metersToStop = 40, speed = 9.0)
        val aboard = Guided(town, UNTIL_THEY_GO, answerAfter = 4)
        aboard.go(until = 300, town.passenger(boardsAt = 0))
        assertEquals("the stay ends on the ride", emptyList<Look>(), aboard.looks)
        assertEquals("1", aboard.moments.last().line)

        val boarding = Guided(town, stayEndsAt = 5, answerAfter = 15)
        boarding.go(until = 300, town.passenger(boardsAt = 0))
        assertEquals(listOf(5), boarding.looks.map(Look::atSecond))
        assertEquals(emptyList<Look>(), boarding.taken)
        assertEquals("1", boarding.moments.last().line)
    }

    @Test
    fun `whoever takes a later ride is not led back, and gets off by position`() {
        for (speed in SPEEDS) for (answerAfter in ANSWERS) for (metersToStop in listOf(10, 40)) for (stayEndsAt in listOf(605, UNTIL_THEY_GO)) {
            val case = "$speed m/s, answer after $answerAfter s, stop $metersToStop m away, stay until $stayEndsAt s"
            // Within four or eight seconds nobody can tell yet that they are on it.
            if (stayEndsAt == 605 && answerAfter < 15) continue
            val town = Town(metersToStop, speed)
            val guided = Guided(town, stayEndsAt, answerAfter)

            guided.go(until = 2_600, town.passenger(boardsAt = 600))

            assertEquals(case, emptyList<Look>(), guided.taken)
            guided.assertGetsOffAtB(case)
        }
    }

    @Test
    fun `whoever is on foot when the stay ends takes the new way`() {
        for (answerAfter in ANSWERS) {
            val farStop = Town(metersToStop = 400, speed = 9.0)
            val walking = Guided(farStop, stayEndsAt = 30, answerAfter)
            walking.go(until = 700, farStop.passenger(boardsAt = 600))
            assertEquals("to a stop further away, after $answerAfter s", walking.looks, walking.taken)
            assertEquals("2", walking.moments.last().line)

            for (degrees in 0 until 360 step 45) for (setsOutAt in listOf(-300, 30)) {
                val town = Town(metersToStop = 40, speed = 9.0)
                val strolling = Guided(town, UNTIL_THEY_GO, answerAfter)
                strolling.go(until = setsOutAt + 200, town.stroller(setsOutAt, degrees))
                assertSame("strolling to $degrees° at $setsOutAt s, after $answerAfter s", strolling.looks.first(), strolling.taken.firstOrNull())
            }
        }
    }

    @Test
    fun `whoever went underground takes the new way as well`() {
        val town = Town(metersToStop = 40, speed = 9.0)
        val guided = Guided(town, stayEndsAt = -120, answerAfter = 8)

        guided.go(until = 60) { second -> town.place.takeIf { second < -125 } }

        assertEquals(listOf(-120), guided.looks.map(Look::atSecond))
        assertEquals(guided.looks, guided.taken)
        assertEquals("the timetable leads on", "1", guided.moments.last().line)
    }

    @Test
    fun `a ride missed beside the place is looked up once it is surely gone, and only once`() {
        for (answerAfter in ANSWERS) {
            val town = Town(metersToStop = 40, speed = 9.0)
            // Ride 1 can still be coming when the stay ends, so what is found then is not taken.
            val guided = Guided(town, stayEndsAt = 70, answerAfter)

            guided.go(until = 2_400, town.passenger(boardsAt = 600, atTheStopFrom = -100))

            assertEquals("after $answerAfter s", listOf(70, 181), guided.looks.map(Look::atSecond))
            assertEquals("after $answerAfter s", listOf(181), guided.taken.map(Look::atSecond))
            assertEquals("2", guided.moments.first { it.second == 700 }.line)
            guided.assertGetsOffAtB("after $answerAfter s")
        }
    }

    @Test
    fun `whoever comes to the stop a minute after the ride is led to the next one`() {
        val town = Town(metersToStop = 400, speed = 9.0)
        val guided = Guided(town, stayEndsAt = -330, answerAfter = 4)

        guided.go(until = 700, town.passenger(boardsAt = 600, atTheStopFrom = 60))

        assertEquals("at the end of the stay, and at the stop", listOf(-330, 181), guided.taken.map(Look::atSecond))
        assertEquals("2", guided.moments.last().line)
    }

    @Test
    fun `without a network nobody is told to get off at the stop where they wait`() {
        for (atTheStopFrom in listOf(-100, 60)) {
            val town = Town(metersToStop = 160, speed = 12.0)
            val guided = Guided(town, stayEndsAt = -250, answerAfter = 4, isOnline = { false })

            guided.go(until = 3_200, town.passenger(boardsAt = 1_800, atTheStopFrom))

            guided.assertGetsOffAtB("at the stop from $atTheStopFrom s")
        }
    }

    @Test
    fun `a ride missed without a network is looked up again as soon as there is one`() {
        for ((backAt, lookedUpAt) in listOf(190 to 215, 420 to 420)) {
            val town = Town(metersToStop = 40, speed = 9.0)
            val guided = Guided(town, stayEndsAt = 70, answerAfter = 4, isOnline = { it >= backAt })

            guided.go(until = 2_400, town.passenger(boardsAt = 600, atTheStopFrom = -100))

            assertEquals("back at $backAt s", listOf(70, 181, lookedUpAt), guided.looks.map(Look::atSecond))
            assertEquals("back at $backAt s", listOf(lookedUpAt), guided.taken.map(Look::atSecond))
            assertEquals("back at $backAt s", "2", guided.moments.first { it.second == 700 }.line)
            guided.assertGetsOffAtB("back at $backAt s")
        }
    }

    @Test
    fun `whoever lets one ride after the other go by is not looked up for each of them`() {
        val town = Town(metersToStop = 40, speed = 12.0)
        val guided = Guided(town, stayEndsAt = 70, answerAfter = 4)

        guided.go(until = 7_200) { town.place }

        assertEquals(RefreshLooks.MOST_BETWEEN_PLACES, guided.looks.size)
        assertEquals("nor told to get off", emptyList<Moment>(), guided.moments.filter { it.spoken == GET_OFF })
    }

    private fun Guided.assertGetsOffAtB(case: String) {
        val told = moments.filter { it.spoken == GET_OFF }.map { it.metersToB }
        assertTrue("$case: told to get off $told m before it", told.size == 1 && told.single() < 170.0)
        assertTrue("$case: it is not over", "harbour" in placesReached)
    }

    /** What is known at one moment: the ride guidance is on, if any, what was said, and how far the other stop is. */
    private data class Moment(val second: Int, val line: String?, val spoken: String?, val metersToB: Double)

    private class Look(val atSecond: Int, val askedAt: NavigationProgress, val answer: TourPlan)

    /** Guidance after the stay at the shrine, told each second what the phone sees, with the looks of the service. */
    private class Guided(
        private val town: Town,
        stayEndsAt: Int,
        private val answerAfter: Int,
        private val isOnline: (second: Int) -> Boolean = { true },
    ) {
        private var trip = town.trip
        private var engine = NavigationEngine(
            trip,
            NavigationProgress(
                trip.id,
                completedPointIds = setOf("shrine"),
                state = NavigationState.DWELLING,
                dwellingUntilEpochMillis = millisAt(stayEndsAt),
            ),
        )
        private var before = engine.progress
        private var pending: Look? = null
        private var asked = RefreshLooks()
        private var lastKey: String? = null
        private var here = town.place

        val looks = mutableListOf<Look>()
        val taken = mutableListOf<Look>()
        val moments = mutableListOf<Moment>()
        val placesReached: Set<String> get() = engine.progress.completedPointIds

        fun go(until: Int, whereabouts: (Int) -> GeoPoint?) = (-400..until).forEach { second ->
            pending?.takeIf { second >= it.atSecond + answerAfter }?.let { look ->
                pending = null
                comesBack(look, second)
            }
            whereabouts(second)?.let { seen ->
                here = seen
                listen(engine.onLocation(seen, millisAt(second), accuracyMeters = 10.0), second)
            }
            listen(engine.onTick(millisAt(second), holdsTimetable = pending != null), second)
        }

        private fun listen(update: NavigationUpdate, second: Int) {
            if (endsLook(trip, before, update)) pending = null
            before = update.progress
            val spoken = navigationSentence(trip, update).spoken.takeIf { update.announcementKey != lastKey }
            lastKey = update.announcementKey
            val leg = trip.legs.getOrNull(update.progress.legIndex)?.takeIf { update.progress.state == NavigationState.NAVIGATING }
            moments += Moment(second, leg?.transit?.line, spoken, TourOptimizer.haversineMeters(here, STOP_B))
            if (pending == null) look(update, second)
        }

        private fun look(update: NavigationUpdate, second: Int) {
            val now = millisAt(second)
            if (!TransitRefreshPolicy.shouldRefresh(trip, update.progress, update.targetPointId, now, update.boarding)) return
            val occasion = TransitRefreshPolicy.occasion(trip, update.progress, now)
            if (!asked.isWorthOne(occasion, now) { !isOnline(second) }) return
            asked += occasion
            val from = checkNotNull(TransitRefreshPolicy.origin(trip, update.progress, engine.lastUsableFix, now))
            pending = Look(second, update.progress, town.routeFrom(from, second)).also(looks::add)
        }

        private fun comesBack(look: Look, second: Int) {
            val now = millisAt(second)
            if (!isOnline(look.atSecond)) {
                asked = asked.unanswered(now)
                if (TransitRefreshPolicy.hasMissedRide(trip, look.askedAt, now)) engine.goOnWithOldTimes()
            } else if (trip.stillWantsRoute(look.answer, look.askedAt, engine.progress, now)) {
                taken += look
                trip = look.answer
                engine = NavigationEngine(trip, engine.progress.copy(legIndex = 0, stepIndex = 0, state = NavigationState.NAVIGATING))
                listen(engine.onTick(now), second)
            }
        }
    }

    /** A shrine, a stop [metersToStop] from it with rides to the north that make [speed] metres a second, and a harbour near the other stop. */
    private class Town(private val metersToStop: Int, speed: Double) {
        val place = at(0.0, metersToStop.toDouble())

        /** Metres made each second, speeding up by one a second. */
        private val metersMade = (1..1_200).runningFold(0.0) { meters, second -> meters + minOf(second.toDouble(), speed) }
        val rideSeconds = metersMade.indexOfFirst { it >= LINE_METERS }
        val trip = tripOf(listOf(walk(at(0.0, 2_000.0), place, "shrine")) + wayFrom(place, ride = 1))

        /** What a route service finds for somebody at [here]: the first ride they can catch on foot. */
        fun routeFrom(here: GeoPoint, second: Int): TourPlan {
            val atTheStop = second + TourOptimizer.haversineMeters(here, STOP_A) / WALKING_METERS_PER_SECOND
            return tripOf(wayFrom(here, ride = 1 + ceil(atTheStop / HEADWAY_SECONDS).toInt().coerceAtLeast(0)))
        }

        /** Walks to the stop, waits there and goes to the harbour by the ride that leaves at [boardsAt]. */
        fun passenger(boardsAt: Int, atTheStopFrom: Int = boardsAt - 60): (Int) -> GeoPoint = { second ->
            when {
                second < boardsAt -> onFoot(place, STOP_A, metersToStop - (atTheStopFrom - second) * WALKING_METERS_PER_SECOND)
                second < boardsAt + rideSeconds -> at(metersMade[second - boardsAt], 0.0)
                else -> onFoot(STOP_B, HARBOUR, (second - boardsAt - rideSeconds) * WALKING_METERS_PER_SECOND)
            }
        }

        /** Leaves the place at [setsOutAt] in any direction, and takes no ride. */
        fun stroller(setsOutAt: Int, degrees: Int): (Int) -> GeoPoint = { second ->
            val meters = (second - setsOutAt).coerceAtLeast(0) * WALKING_METERS_PER_SECOND
            val angle = Math.toRadians(degrees.toDouble())
            at(meters * cos(angle), metersToStop + meters * sin(angle))
        }

        private fun wayFrom(here: GeoPoint, ride: Int): List<TourLeg> =
            listOfNotNull(walk(here, STOP_A).takeIf { it.distanceMeters > 15.0 }, ride(ride), walk(STOP_B, HARBOUR, "harbour"))

        private fun ride(number: Int): TourLeg {
            val leaves = (number - 1) * HEADWAY_SECONDS
            val details = TransitLegDetails(
                vehicleMode = "BUS",
                line = "$number",
                departureStop = "A",
                arrivalStop = "B",
                departureTime = Instant.ofEpochMilli(millisAt(leaves)).toString(),
                arrivalTime = Instant.ofEpochMilli(millisAt(leaves + rideSeconds)).toString(),
            )
            return walk(STOP_A, STOP_B).copy(mode = TravelMode.TRANSIT, durationSeconds = rideSeconds.toDouble(), transit = details)
        }
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_195.0
        const val WALKING_METERS_PER_SECOND = 1.25
        const val LINE_METERS = 6_000.0
        const val HEADWAY_SECONDS = 600

        /** So long nobody stays: they are gone before, and the app has to notice. */
        const val UNTIL_THEY_GO = 7_200
        const val GET_OFF = "准备在 B 下车"

        val SPEEDS = listOf(6.0, 9.0, 12.0, 20.0)
        val ANSWERS = listOf(4, 8, 15, 40)
        val STOP_A = at(0.0, 0.0)
        val STOP_B = at(LINE_METERS, 0.0)
        val HARBOUR = at(LINE_METERS, 400.0)

        /** A made-up town in the sea of numbers only, measured in metres. */
        fun at(north: Double, east: Double) = GeoPoint(north / METERS_PER_DEGREE, east / METERS_PER_DEGREE)

        fun millisAt(second: Int): Long = Instant.parse("2026-12-24T02:00:00Z").toEpochMilli() + second * 1_000L

        fun onFoot(from: GeoPoint, to: GeoPoint, meters: Double): GeoPoint {
            val share = (meters / TourOptimizer.haversineMeters(from, to)).coerceIn(0.0, 1.0)
            return GeoPoint(
                from.latitude + (to.latitude - from.latitude) * share,
                from.longitude + (to.longitude - from.longitude) * share,
            )
        }

        fun walk(from: GeoPoint, to: GeoPoint, place: String? = null): TourLeg {
            val meters = TourOptimizer.haversineMeters(from, to)
            return TourLeg(
                from = from,
                to = to,
                mode = TravelMode.WALK,
                geometry = listOf(from, to),
                steps = emptyList(),
                distanceMeters = meters,
                durationSeconds = meters / WALKING_METERS_PER_SECOND,
                source = "TEST_ONLY",
                destinationPointId = place,
            )
        }

        fun tripOf(legs: List<TourLeg>): TourPlan {
            val places = legs.mapNotNull { leg -> leg.destinationPointId?.let { PilgrimagePoint(it, it, leg.to) } }
            return TourPlan(
                id = "trip",
                anime = Anime(1, "作品"),
                selectedPoints = places,
                orderedPoints = places,
                legs = legs,
                mode = TravelMode.TRANSIT,
                objective = RouteObjective.FASTEST,
                endPolicy = EndPolicy.OPEN,
                estimatedDurationSeconds = legs.sumOf(TourLeg::durationSeconds),
                attribution = emptyList(),
            )
        }
    }
}
