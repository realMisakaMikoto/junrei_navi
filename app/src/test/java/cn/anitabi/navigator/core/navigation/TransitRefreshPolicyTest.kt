package cn.anitabi.navigator.core.navigation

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
import cn.anitabi.navigator.navigation.ride
import cn.anitabi.navigator.navigation.rideLeg
import cn.anitabi.navigator.navigation.testTrip
import cn.anitabi.navigator.navigation.walkLeg
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransitRefreshPolicyTest {
    @Test
    fun `completed pilgrimage stop refreshes remaining transit itinerary`() {
        val plan = transitPlan(cancelled = false)
        val progress = NavigationProgress(
            tourId = plan.id,
            state = NavigationState.NEXT_STOP,
            completedPointIds = setOf("stop"),
        )

        assertTrue(TransitRefreshPolicy.shouldRefresh(plan, progress, targetPointId = "stop"))
    }

    @Test
    fun `new times can be asked for on the way but not at a place, where they would end the stay`() {
        val plan = transitPlan(cancelled = false)
        val allowed = NavigationState.entries.filter { TransitRefreshPolicy.canBeAskedFor(plan, it) }

        assertEquals(listOf(NavigationState.NAVIGATING, NavigationState.ARRIVING, NavigationState.NEXT_STOP), allowed)
        assertFalse("a trip without progress has not begun", TransitRefreshPolicy.canBeAskedFor(plan, null))
        assertFalse(TransitRefreshPolicy.canBeAskedFor(plan.copy(mode = TravelMode.WALK), NavigationState.NAVIGATING))
    }

    @Test
    fun `internal transfer and road legs do not refresh at next stop state`() {
        val transit = transitPlan(cancelled = false)
        val progress = NavigationProgress(tourId = transit.id, state = NavigationState.NEXT_STOP)

        assertFalse(TransitRefreshPolicy.shouldRefresh(transit, progress, targetPointId = null))
        assertFalse(
            TransitRefreshPolicy.shouldRefresh(
                transit.copy(mode = TravelMode.WALK),
                progress,
                targetPointId = "stop",
            ),
        )
    }

    @Test
    fun `cancelled current transit leg refreshes immediately`() {
        val plan = transitPlan(cancelled = true)
        val progress = NavigationProgress(tourId = plan.id, state = NavigationState.NAVIGATING)

        assertTrue(TransitRefreshPolicy.shouldRefresh(plan, progress, targetPointId = null))
    }

    @Test
    fun `missed next departure after an internal transfer refreshes automatically`() {
        val departure = java.time.OffsetDateTime.parse("2026-07-29T09:10:00+09:00").toInstant().toEpochMilli()
        val plan = twoLegTransitPlan(nextDeparture = "2026-07-29T09:10:00+09:00")
        val progress = NavigationProgress(
            tourId = plan.id,
            legIndex = 0,
            state = NavigationState.NEXT_STOP,
        )

        assertTrue(
            TransitRefreshPolicy.shouldRefresh(
                plan,
                progress,
                targetPointId = null,
                nowEpochMillis = departure + TransitRefreshPolicy.MISSED_CONNECTION_GRACE_MILLIS + 1,
            ),
        )
    }

    @Test
    fun `connection inside grace period does not refresh`() {
        val departure = java.time.OffsetDateTime.parse("2026-07-29T09:10:00+09:00").toInstant().toEpochMilli()
        val plan = twoLegTransitPlan(nextDeparture = "2026-07-29T09:10:00+09:00")
        val progress = NavigationProgress(
            tourId = plan.id,
            legIndex = 0,
            state = NavigationState.NEXT_STOP,
        )

        assertFalse(
            TransitRefreshPolicy.shouldRefresh(
                plan,
                progress,
                targetPointId = null,
                nowEpochMillis = departure + TransitRefreshPolicy.MISSED_CONNECTION_GRACE_MILLIS,
            ),
        )
    }

    @Test
    fun `with a last fix five minutes old a new route starts where the plan says the user is`() {
        val leg = transitPlan(cancelled = false).legs.single()
        val fiveMinutesAgo = TimedLocation(SEEN, NOW - 300_000L)

        assertEquals(leg.to, TransitRefreshPolicy.origin(leg, NavigationState.NEXT_STOP, fiveMinutesAgo, NOW))
        assertEquals(leg.from, TransitRefreshPolicy.origin(leg, NavigationState.NAVIGATING, fiveMinutesAgo, NOW))
    }

    @Test
    fun `a new route starts at a fix from the last minute`() {
        val leg = transitPlan(cancelled = false).legs.single()
        fun origin(state: NavigationState, fixAgeMillis: Long) =
            TransitRefreshPolicy.origin(leg, state, TimedLocation(SEEN, NOW - fixAgeMillis), NOW)

        listOf(NavigationState.NAVIGATING, NavigationState.NEXT_STOP).forEach { state ->
            assertEquals(SEEN, origin(state, fixAgeMillis = 0L))
            assertEquals(SEEN, origin(state, TransitRefreshPolicy.ORIGIN_FIX_MAX_AGE_MILLIS))
        }
        assertEquals(leg.from, origin(NavigationState.NAVIGATING, TransitRefreshPolicy.ORIGIN_FIX_MAX_AGE_MILLIS + 1))
        assertEquals(leg.to, origin(NavigationState.NEXT_STOP, TransitRefreshPolicy.ORIGIN_FIX_MAX_AGE_MILLIS + 1))
        // A fix dated after now means the clock was set back, so nothing says how old it is.
        assertEquals(leg.from, origin(NavigationState.NAVIGATING, fixAgeMillis = -1L))
    }

    @Test
    fun `without any fix a new route starts at the end of a finished leg, or at the start of the one under way`() {
        val leg = transitPlan(cancelled = false).legs.single()

        assertEquals(leg.from, TransitRefreshPolicy.origin(leg, NavigationState.NAVIGATING, null, NOW))
        listOf(NavigationState.ARRIVING, NavigationState.DWELLING, NavigationState.NEXT_STOP).forEach { state ->
            assertEquals("$state", leg.to, TransitRefreshPolicy.origin(leg, state, null, NOW))
        }
    }

    @Test
    fun `without a leg only a fix from the last minute gives a new route its start`() {
        assertNull(TransitRefreshPolicy.origin(null, NavigationState.NAVIGATING, null, NOW))
        assertNull(TransitRefreshPolicy.origin(null, NavigationState.NAVIGATING, TimedLocation(SEEN, NOW - 300_000L), NOW))
        assertEquals(SEEN, TransitRefreshPolicy.origin(null, NavigationState.NAVIGATING, TimedLocation(SEEN, NOW - 1_000L), NOW))
    }

    @Test
    fun `a route planned again at a completed stop still applies once guidance moves into the next leg`() {
        val plan = twoStopTransitPlan()
        val engine = NavigationEngine(plan, NavigationProgress(tourId = plan.id, state = NavigationState.ARRIVING))
        engine.onTick(NOW)
        val atStop = engine.onTick(NOW + 1_000L)
        assertEquals(NavigationState.NEXT_STOP, atStop.progress.state)
        assertTrue(TransitRefreshPolicy.shouldRefresh(plan, atStop.progress, atStop.targetPointId, NOW + 1_000L))

        // The service ticks once a second, so guidance is here before any route comes back.
        engine.onTick(NOW + 2_000L)

        assertEquals(NavigationState.NAVIGATING, engine.progress.state)
        assertEquals(1, engine.progress.legIndex)
        assertTrue(TransitRefreshPolicy.stillApplies(askedAt = atStop.progress, current = engine.progress))
    }

    @Test
    fun `a route planned again after a missed connection still applies once guidance moves onto the ride`() {
        val departure = java.time.OffsetDateTime.parse("2026-07-29T09:10:00+09:00").toInstant().toEpochMilli()
        val late = departure + TransitRefreshPolicy.MISSED_CONNECTION_GRACE_MILLIS + 1
        val plan = twoLegTransitPlan(nextDeparture = "2026-07-29T09:10:00+09:00")
        val engine = NavigationEngine(plan, NavigationProgress(tourId = plan.id, state = NavigationState.ARRIVING))
        val atChange = engine.onTick(late)
        assertEquals(NavigationState.NEXT_STOP, atChange.progress.state)
        assertTrue(TransitRefreshPolicy.shouldRefresh(plan, atChange.progress, atChange.targetPointId, late))

        engine.onTick(late + 1_000L)

        assertEquals(NavigationState.NAVIGATING, engine.progress.state)
        assertEquals(1, engine.progress.legIndex)
        assertTrue(TransitRefreshPolicy.stillApplies(askedAt = atChange.progress, current = engine.progress))
    }

    @Test
    fun `a route planned again at a stop is dropped once guidance has gone past the start of the next leg`() {
        val plan = twoStopTransitPlan()
        val engine = NavigationEngine(plan, NavigationProgress(tourId = plan.id, state = NavigationState.ARRIVING))
        engine.onTick(NOW)
        val atStop = engine.onTick(NOW + 1_000L).progress
        engine.onTick(NOW + 2_000L)

        // The user reaches the next place before the new route comes back.
        engine.onLocation(plan.legs[1].to, NOW + 3_000L, accuracyMeters = 5.0)
        assertEquals(NavigationState.ARRIVING, engine.progress.state)
        assertFalse(TransitRefreshPolicy.stillApplies(askedAt = atStop, current = engine.progress))
        engine.onTick(NOW + 4_000L)
        assertFalse(TransitRefreshPolicy.stillApplies(askedAt = atStop, current = engine.progress))

        val onNextLeg = atStop.copy(legIndex = 1, state = NavigationState.NAVIGATING)
        listOf(
            onNextLeg.copy(legIndex = 2),
            onNextLeg.copy(completedPointIds = atStop.completedPointIds + "next"),
            atStop.copy(state = NavigationState.COMPLETED),
            onNextLeg.copy(tourId = "other"),
        ).forEach { current ->
            assertFalse("$current", TransitRefreshPolicy.stillApplies(askedAt = atStop, current = current))
        }
    }

    @Test
    fun `a route planned again at the end of a leg still applies while the user is at that end`() {
        val dwelling = NavigationProgress(
            tourId = "tour",
            state = NavigationState.DWELLING,
            completedPointIds = setOf("stop"),
            dwellingUntilEpochMillis = NOW,
        )
        val leaving = dwelling.copy(state = NavigationState.NEXT_STOP, dwellingUntilEpochMillis = null)

        assertTrue(TransitRefreshPolicy.stillApplies(askedAt = dwelling, current = leaving))
        assertTrue(
            TransitRefreshPolicy.stillApplies(
                askedAt = dwelling,
                current = leaving.copy(legIndex = 1, state = NavigationState.NAVIGATING),
            ),
        )
        // A change of trains completes nothing, but arriving at a place completes it, and a route
        // planned before that still leads there.
        val arriving = NavigationProgress(tourId = "tour", state = NavigationState.ARRIVING)
        assertTrue(TransitRefreshPolicy.stillApplies(askedAt = arriving, current = arriving.copy(state = NavigationState.NEXT_STOP)))
        assertFalse(TransitRefreshPolicy.stillApplies(askedAt = arriving, current = dwelling))
    }

    @Test
    fun `a route planned again while a leg is under way applies while the user is on that leg`() {
        val askedAt = NavigationProgress(tourId = "tour", legIndex = 1, state = NavigationState.NAVIGATING)

        assertTrue(TransitRefreshPolicy.stillApplies(askedAt = askedAt, current = askedAt))
        assertTrue(
            "walking past a turn meanwhile leads to the same place",
            TransitRefreshPolicy.stillApplies(askedAt = askedAt, current = askedAt.copy(stepIndex = 1)),
        )
        listOf(
            askedAt.copy(state = NavigationState.ARRIVING),
            askedAt.copy(legIndex = 2),
            askedAt.copy(completedPointIds = setOf("stop")),
        ).forEach { current ->
            assertFalse("$current", TransitRefreshPolicy.stillApplies(askedAt = askedAt, current = current))
        }
    }

    @Test
    fun `a route planned after leaving a road is dropped once the user is back on it`() {
        val offRoute = NavigationProgress(
            tourId = "tour",
            state = NavigationState.NAVIGATING,
            offRouteSinceEpochMillis = NOW,
            lastRerouteEpochMillis = NOW + 15_000L,
        )

        assertFalse(TransitRefreshPolicy.stillApplies(askedAt = offRoute, current = offRoute.copy(offRouteSinceEpochMillis = null)))
        // The road was only touched for a moment.
        assertTrue(TransitRefreshPolicy.stillApplies(askedAt = offRoute, current = offRoute.copy(offRouteSinceEpochMillis = NOW + 16_000L)))
    }

    @Test
    fun `while a new route is asked for the old timetable does not move the trip past where it starts`() {
        val departure = java.time.OffsetDateTime.parse("2026-07-29T09:10:00+09:00").toInstant().toEpochMilli()
        val plan = twoLegTransitPlan(nextDeparture = "2026-07-29T09:10:00+09:00").let { plan ->
            val late = plan.legs[1].run { copy(transit = transit?.copy(arrivalTime = "2026-07-29T09:12:30+09:00")) }
            plan.copy(legs = listOf(plan.legs[0], late, late))
        }
        val missed = departure + TransitRefreshPolicy.MISSED_CONNECTION_GRACE_MILLIS + 1
        fun engineAt() = NavigationEngine(plan, NavigationProgress(tourId = plan.id, state = NavigationState.ARRIVING))

        val waiting = engineAt()
        val askedAt = waiting.onTick(missed).progress
        (1L..60L).forEach { second -> waiting.onTick(missed + second * 1_000L, holdsTimetable = true) }
        assertEquals(NavigationState.NAVIGATING, waiting.progress.state)
        assertTrue(TransitRefreshPolicy.stillApplies(askedAt = askedAt, current = waiting.progress))
        // The timetable counts again after the look, unless the engine is told that it found nothing.
        assertEquals(NavigationState.ARRIVING, waiting.onTick(missed + 61_000L).progress.state)

        val movedOn = engineAt()
        movedOn.onTick(missed)
        (1L..60L).forEach { second -> movedOn.onTick(missed + second * 1_000L) }
        assertFalse("the missed ride is taken as ridden", TransitRefreshPolicy.stillApplies(askedAt = askedAt, current = movedOn.progress))
    }

    @Test
    fun `two connections missed one after the other are two reasons for a new route`() {
        fun missed(plan: TourPlan) = NavigationProgress(tourId = plan.id, state = NavigationState.NEXT_STOP).let { TransitRefreshPolicy.occasion(plan, it) }
        val first = twoLegTransitPlan(nextDeparture = "2026-07-29T09:10:00+09:00")
        // The route that came instead has a leg with the same number, and its ride is missed as well.
        val second = twoLegTransitPlan(nextDeparture = "2026-07-29T09:40:00+09:00")

        assertNotEquals(missed(first), missed(second))
        assertEquals("nobody asks for the same ride twice", missed(first), missed(first))
    }

    @Test
    fun `a closed line is asked about once between two places`() {
        fun cancelled(departure: String) = transitPlan(cancelled = true).let { plan ->
            plan.copy(legs = plan.legs.map { it.copy(transit = it.transit?.copy(departureTime = departure)) })
        }
        val riding = NavigationProgress(tourId = "tour", state = NavigationState.NAVIGATING)
        val ten = TransitRefreshPolicy.occasion(cancelled("2026-07-29T10:00:00+09:00"), riding)

        assertEquals("every new route may bring one more", ten, TransitRefreshPolicy.occasion(cancelled("2026-07-29T10:30:00+09:00"), riding))
        assertNotEquals("each place left is a reason of its own", ten, TransitRefreshPolicy.occasion(cancelled("2026-07-29T10:00:00+09:00"), riding.copy(completedPointIds = setOf("stop"))))
    }

    @Test
    fun `whoever is on the next ride already when the stay ends needs no new route`() {
        val leaving = NavigationProgress(dayOut.id, legIndex = 2, state = NavigationState.NEXT_STOP, completedPointIds = setOf("shrine"))
        fun isAskedFor(boarding: Boarding) = TransitRefreshPolicy.shouldRefresh(dayOut, leaving, targetPointId = "shrine", NOW, boarding)

        assertTrue(isAskedFor(Boarding.UNKNOWN))
        assertFalse(isAskedFor(Boarding.ABOARD))
    }

    @Test
    fun `whoever is still at the station of a ride that is gone needs a new route`() {
        val onTheTrain = NavigationProgress(dayOut.id, legIndex = 1, state = NavigationState.NAVIGATING)
        fun isAskedFor(progress: NavigationProgress, boarding: Boarding) =
            TransitRefreshPolicy.shouldRefresh(dayOut, progress, targetPointId = null, NOW, boarding)

        assertTrue(isAskedFor(onTheTrain, Boarding.MISSED))
        listOf(Boarding.ABOARD, Boarding.UNKNOWN).forEach { assertFalse("$it", isAskedFor(onTheTrain, it)) }
        assertFalse("on foot to a place no ride is waited for", isAskedFor(onTheTrain.copy(legIndex = 2), Boarding.MISSED))
    }

    @Test
    fun `a ride counts as missed by whoever is at its station three minutes after it left`() {
        val train = dayOut.legs[1]
        fun isMissed(lastThereAt: String, ride: TourLeg = train) =
            TransitRefreshPolicy.isMissed(ride, OffsetDateTime.parse("2026-12-24T$lastThereAt+09:00").toInstant().toEpochMilli())

        assertFalse("before it left", isMissed("10:19:00"))
        assertFalse("late, and still at the lights behind the station", isMissed("10:23:00"))
        assertTrue(isMissed("10:23:01"))
        assertFalse("nobody was seen there", TransitRefreshPolicy.isMissed(train, lastThereAtMillis = null))
        assertFalse("without a time nobody knows", isMissed("23:00:00", train.copy(transit = train.transit?.copy(departureTime = null))))
        assertFalse("a walk leaves with nobody", isMissed("23:00:00", dayOut.legs[0]))
    }

    @Test
    fun `a ride that is gone is one reason, whether it is missed on the way to its station or there`() {
        fun occasion(state: NavigationState, legIndex: Int, at: String) = TransitRefreshPolicy.occasion(
            plan = dayOut,
            progress = NavigationProgress(dayOut.id, legIndex, state = state),
            nowEpochMillis = OffsetDateTime.parse("2026-12-24T$at+09:00").toInstant().toEpochMilli(),
        )
        val missed = occasion(NavigationState.NEXT_STOP, legIndex = 0, at = "10:23:10")

        assertEquals(missed, occasion(NavigationState.NAVIGATING, legIndex = 1, at = "10:23:11"))
        assertNotEquals("it could still come when the stay ended", missed, occasion(NavigationState.NEXT_STOP, legIndex = 0, at = "10:21:00"))
    }

    @Test
    fun `at the end of the route there is nothing to refresh when the start is still to come`() {
        val plan = transitPlan(cancelled = false).let { plan ->
            val start = PilgrimagePoint("start", "Start", plan.legs.first().from)
            plan.copy(selectedPoints = listOf(start) + plan.selectedPoints, orderedPoints = listOf(start) + plan.orderedPoints, initialStart = start.coordinate)
        }
        val leaving = NavigationProgress(plan.id, state = NavigationState.NEXT_STOP, completedPointIds = setOf("stop"), isStartAStop = true)

        assertTrue(plan.isRouteUsedUp(leaving))
        assertFalse(TransitRefreshPolicy.shouldRefresh(plan, leaving, targetPointId = "stop", nowEpochMillis = NOW))
    }

    @Test
    fun `positions still move the trip on while a new route is asked for`() {
        val plan = twoStopTransitPlan()
        val engine = NavigationEngine(plan, NavigationProgress(tourId = plan.id, state = NavigationState.NAVIGATING))
        engine.onLocation(plan.legs[0].to, NOW, accuracyMeters = 5.0)
        assertEquals(NavigationState.ARRIVING, engine.progress.state)
        assertEquals(NavigationState.DWELLING, engine.onTick(NOW + 1_000L, holdsTimetable = true).progress.state)
    }

    @Test
    fun `a stopped trip has lost its ride once that got there or left without the user`() {
        fun isRideGone(at: String, legIndex: Int, vararg reached: String) = TransitRefreshPolicy.isRideGone(
            plan = dayOut,
            progress = NavigationProgress(dayOut.id, legIndex, completedPointIds = reached.toSet()),
            nowEpochMillis = OffsetDateTime.parse("2026-12-24T$at:00+09:00").toInstant().toEpochMilli(),
        )

        assertFalse("on the way to a train that is still to come", isRideGone("10:10", legIndex = 0))
        assertFalse("trains are late at times", isRideGone("10:21", legIndex = 0))
        assertTrue("it has left", isRideGone("10:23", legIndex = 0))
        assertFalse("on the train", isRideGone("10:45", legIndex = 1))
        assertTrue("the train has got there", isRideGone("12:30", legIndex = 1))
        assertFalse("on foot to a place no train is waited for", isRideGone("23:00", legIndex = 2))
        assertTrue("stopped at a place, the way goes on from there", isRideGone("16:03", legIndex = 2, "shrine"))
        assertFalse(isRideGone("15:00", legIndex = 2, "shrine"))
        assertFalse("nothing is left", isRideGone("23:00", legIndex = 9))
    }

    @Test
    fun `a look that finds nothing ends the old times for whoever has missed the next ride`() {
        fun hasMissed(at: String, legIndex: Int, state: NavigationState, plan: TourPlan = dayOut) = TransitRefreshPolicy.hasMissedRide(
            plan = plan,
            askedAt = NavigationProgress(dayOut.id, legIndex, state = state),
            nowEpochMillis = OffsetDateTime.parse("2026-12-24T$at:00+09:00").toInstant().toEpochMilli(),
        )

        assertTrue("at the station, and the train has left", hasMissed("10:23", legIndex = 0, NavigationState.NEXT_STOP))
        assertTrue("on foot to it", hasMissed("10:23", legIndex = 0, NavigationState.NAVIGATING))
        assertFalse("trains are late at times", hasMissed("10:21", legIndex = 0, NavigationState.NEXT_STOP))
        assertFalse("new times asked for on a train, which can be late", hasMissed("11:30", legIndex = 1, NavigationState.NAVIGATING))
        assertTrue("the stay took longer, and the bus after it has left", hasMissed("16:03", legIndex = 2, NavigationState.NEXT_STOP))
        assertFalse(hasMissed("15:00", legIndex = 2, NavigationState.NEXT_STOP))
        assertFalse("on foot to a place no train is waited for", hasMissed("23:00", legIndex = 2, NavigationState.NAVIGATING))
        assertFalse("nothing is left", hasMissed("23:00", legIndex = 4, NavigationState.NEXT_STOP))
        val untimed = dayOut.copy(legs = dayOut.legs.map { it.copy(transit = it.transit?.copy(departureTime = null)) })
        assertFalse("without a time nobody knows", hasMissed("23:00", legIndex = 0, NavigationState.NEXT_STOP, untimed))
    }

    @Test
    fun `whoever has walked to the station while its next ride was looked up takes it when the old one had left`() {
        atTheBusStop.forEach { current ->
            assertTrue("$current", isWanted(current, "16:03:00"))
            assertFalse("they can be on it by now: $current", isWanted(current, "16:01:00"))
            assertFalse("another place is reached: $current", isWanted(current.copy(completedPointIds = setOf("shrine", "harbour")), "16:03:00"))
        }
        assertTrue("on the way there it is wanted anyway", isWanted(leavingShrine.copy(legIndex = 3, state = NavigationState.NAVIGATING), "15:00:00"))
        val byWayOfTheBridge = dayOut.copy(legs = dayOut.legs.mapIndexed { index, leg -> if (index == 3) leg.copy(destinationPointId = "bridge") else leg })
        assertFalse("on foot to a place it would lead back", isWanted(atTheBusStop.last(), "16:03:00", plan = byWayOfTheBridge))
    }

    @Test
    fun `whoever has left a place early takes an earlier ride that was looked up, although they are at the station by now`() {
        atTheBusStop.forEach { current ->
            assertTrue("nobody is on the bus of 16:00 yet: $current", isWanted(current, "15:41:00", busOf("15:45")))
            assertFalse("it may be there, and some get on: $current", isWanted(current, "15:59:30", busOf("15:59")))
            assertFalse("another place is reached: $current", isWanted(current.copy(completedPointIds = setOf("shrine", "harbour")), "15:41:00", busOf("15:45")))
        }
    }

    /** The route service reckons with a slow walker, and they stand there in time already. */
    @Test
    fun `nobody at the station is sent to a later ride while the old one is still to come`() {
        atTheBusStop.forEach { current ->
            assertFalse("$current", isWanted(current, "15:58:30", busOf("16:20")))
            assertFalse("the same one: $current", isWanted(current, "15:58:30", busOf("16:00")))
            assertFalse("no bus at all: $current", isWanted(current, "15:58:30", dayOut.copy(legs = listOf(walkLeg(to = "harbour")))))
            assertTrue("it has left: $current", isWanted(current, "16:03:00", busOf("16:20")))
        }
    }

    @Test
    fun `without a time of its own no ride is gone, and on a road there is none`() {
        val noon = OffsetDateTime.parse("2026-12-24T23:00:00+09:00").toInstant().toEpochMilli()
        val untimed = dayOut.copy(legs = dayOut.legs.map { leg -> leg.copy(transit = leg.transit?.copy(departureTime = null, arrivalTime = null)) })

        assertFalse(TransitRefreshPolicy.isRideGone(untimed, NavigationProgress(dayOut.id), noon))
        assertFalse(TransitRefreshPolicy.isRideGone(dayOut.copy(mode = TravelMode.WALK), NavigationProgress(dayOut.id), noon))
    }

    @Test
    fun `after a stay that was reopened the way on is planned again, from where that plan starts`() {
        val plan = twoStopTransitPlan().let { it.copy(legs = it.legs.drop(1)) }
        val left = NavigationProgress(tourId = plan.id, legIndex = -1, state = NavigationState.NEXT_STOP, completedPointIds = setOf("stop"))

        assertTrue(TransitRefreshPolicy.shouldRefresh(plan, left, targetPointId = null, nowEpochMillis = NOW))
        assertEquals(plan.legs[0].from, TransitRefreshPolicy.origin(plan, left, lastUsableFix = null, nowEpochMillis = NOW))
        assertEquals(SEEN, TransitRefreshPolicy.origin(plan, left, TimedLocation(SEEN, NOW), NOW + 1_000L))
        assertNull(
            "a trip past its last leg has no such start",
            TransitRefreshPolicy.origin(plan, left.copy(legIndex = 5), lastUsableFix = null, nowEpochMillis = NOW),
        )
    }

    /** The stay at the shrine is over, and new times are asked for; the bus from the stop near by leaves at 16:00. */
    private val leavingShrine by lazy {
        NavigationProgress(dayOut.id, legIndex = 2, state = NavigationState.NEXT_STOP, completedPointIds = setOf("shrine"))
    }

    /** Where guidance can be when they have come to that stop. */
    private val atTheBusStop by lazy {
        listOf(
            leavingShrine.copy(legIndex = 3, state = NavigationState.ARRIVING),
            leavingShrine.copy(legIndex = 3),
            leavingShrine.copy(legIndex = 4, state = NavigationState.NAVIGATING),
        )
    }

    /** Whether [answer], asked for at the shrine, is still wanted at [current], when it comes [at] that time. */
    private fun isWanted(current: NavigationProgress, at: String, answer: TourPlan = busOf("16:20"), plan: TourPlan = dayOut): Boolean =
        plan.stillWantsRoute(answer, leavingShrine, current, OffsetDateTime.parse("2026-12-24T$at+09:00").toInstant().toEpochMilli())

    /** What is left after the shrine, with the bus at that time. */
    private fun busOf(departure: String): TourPlan = dayOut.copy(legs = listOf(
        walkLeg(),
        rideLeg(ride().copy(departureTime = "2026-12-24T$departure:00+09:00", arrivalTime = null), to = "harbour"),
    ))

    /** On foot to a train, by train, on foot to the shrine; from there on foot to a bus, and by bus to the harbour. */
    private val dayOut = testTrip(
        TravelMode.TRANSIT,
        walkLeg(),
        rideLeg(ride().copy(departureTime = "2026-12-24T10:20:00+09:00", arrivalTime = "2026-12-24T11:00:00+09:00")),
        walkLeg(to = "shrine"),
        walkLeg(),
        rideLeg(ride().copy(departureTime = "2026-12-24T16:00:00+09:00", arrivalTime = "2026-12-24T16:30:00+09:00"), to = "harbour"),
    )

    /** A ride to the place "stop", then a ride on to the place "next", with no time spent at either. */
    private fun twoStopTransitPlan(): TourPlan {
        val plan = transitPlan(cancelled = false)
        val toStop = plan.legs.single()
        val next = PilgrimagePoint("next", "Next", GeoPoint(35.2, 139.2))
        val onward = toStop.copy(
            from = toStop.to,
            to = next.coordinate,
            geometry = listOf(toStop.to, next.coordinate),
            destinationPointId = next.id,
        )
        return plan.copy(
            selectedPoints = plan.selectedPoints + next,
            orderedPoints = plan.orderedPoints + next,
            legs = listOf(toStop, onward),
            dwellMinutes = 0,
        )
    }

    private fun transitPlan(cancelled: Boolean): TourPlan {
        val from = GeoPoint(35.0, 139.0)
        val to = GeoPoint(35.1, 139.1)
        val point = PilgrimagePoint("stop", "Stop", to)
        return TourPlan(
            id = "tour",
            anime = Anime(1, "Test"),
            selectedPoints = listOf(point),
            orderedPoints = listOf(point),
            legs = listOf(
                TourLeg(
                    from = from,
                    to = to,
                    mode = TravelMode.TRANSIT,
                    geometry = listOf(from, to),
                    steps = emptyList(),
                    distanceMeters = 1_000.0,
                    durationSeconds = 600.0,
                    source = "Google Routes API",
                    transit = TransitLegDetails(vehicleMode = "TRAIN", cancelled = cancelled),
                    destinationPointId = "stop",
                ),
            ),
            mode = TravelMode.TRANSIT,
            objective = RouteObjective.FASTEST,
            endPolicy = EndPolicy.OPEN,
            estimatedDurationSeconds = 600.0,
            attribution = emptyList(),
        )
    }

    private fun twoLegTransitPlan(nextDeparture: String): TourPlan {
        val plan = transitPlan(cancelled = false)
        val transfer = GeoPoint(35.05, 139.05)
        val first = plan.legs.single().copy(
            to = transfer,
            geometry = listOf(plan.legs.single().from, transfer),
            transit = plan.legs.single().transit?.copy(arrivalTime = "2026-07-29T09:05:00+09:00"),
            destinationPointId = null,
        )
        val second = plan.legs.single().copy(
            from = transfer,
            geometry = listOf(transfer, plan.legs.single().to),
            transit = plan.legs.single().transit?.copy(departureTime = nextDeparture),
        )
        return plan.copy(legs = listOf(first, second))
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        val SEEN = GeoPoint(35.02, 139.02)
    }
}
