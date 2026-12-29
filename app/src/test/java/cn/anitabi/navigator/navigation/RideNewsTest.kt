package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.NoticePresentation
import cn.anitabi.navigator.core.model.RideNotice
import cn.anitabi.navigator.core.model.RideStop
import cn.anitabi.navigator.core.model.RouteObjective
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.navigation.LiveLooks
import cn.anitabi.navigator.core.navigation.NavigationEngine
import cn.anitabi.navigator.core.navigation.RideToFollow
import cn.anitabi.navigator.core.navigation.isSameWayAs
import cn.anitabi.navigator.core.navigation.rideToFollow
import cn.anitabi.navigator.core.navigation.withNewsOf
import cn.anitabi.navigator.core.navigation.withNewsSince
import cn.anitabi.navigator.core.routing.ProviderAwareTransitJourneyProvider
import cn.anitabi.navigator.core.routing.RoadRoute
import cn.anitabi.navigator.core.routing.RoadRoutingProvider
import cn.anitabi.navigator.core.routing.RoutingProviderContext
import cn.anitabi.navigator.core.routing.TourPlanner
import cn.anitabi.navigator.core.routing.TransitJourney
import cn.anitabi.navigator.core.routing.TransitJourneyQuery
import cn.anitabi.navigator.core.routing.TravelMatrix
import cn.anitabi.navigator.data.network.ApiException
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** On the way the app asks how the next train is running, and tells what is new about it. */
class RideNewsTest {
    private val train = ride("合成线", "北", from = "南站", to = "中站").copy(
        departureTime = at("08:37"), arrivalTime = at("08:55"), departureTimeZone = "Asia/Tokyo", arrivalTimeZone = "Asia/Tokyo",
        departurePlatform = "3", intermediateStops = listOf(RideStop("小站")),
    )
    private val bus = ride("7", from = "中站前", to = "北站").copy(
        departureTime = at("09:05"), arrivalTime = at("09:20"), departureTimeZone = "Asia/Tokyo",
    )
    private val trip = testTrip(
        TravelMode.TRANSIT, walkLeg("向北走"), rideLeg(train), walkLeg("换乘"), rideLeg(bus), walkLeg("到了", to = "神社"), rideLeg(train), walkLeg(to = "寺"),
    )
    private val lateTrain = train.copy(
        departureTime = at("08:42"), scheduledDepartureTime = at("08:37"), arrivalTime = at("08:59"), scheduledArrivalTime = at("08:55"),
        realtime = true, departurePlatform = null, arrivalPlatform = "1", intermediateStops = emptyList(), laterDepartures = listOf(at("08:52")),
    )

    @Test
    fun `the next ride is followed from shortly before it leaves until it is there`() {
        val onFoot = progress(0)
        assertNull(trip.rideToFollow(onFoot, millis("08:16")))
        assertEquals(RideToFollow(1, 0, millis("08:37")), trip.rideToFollow(onFoot, millis("08:17")))
        assertEquals(1, trip.rideToFollow(progress(1), millis("08:50"))?.legIndex)
        assertEquals("it may be late", 1, trip.rideToFollow(progress(1), millis("09:00"))?.legIndex)
        assertNull(trip.rideToFollow(progress(1), millis("09:01")))
        assertEquals("off the train the bus is next", 3, trip.rideToFollow(progress(1, NavigationState.NEXT_STOP), millis("08:56"))?.legIndex)
    }

    @Test
    fun `nobody asks for a ride that is not next, not known or not in Japan`() {
        assertNull("the way after a place is planned again there", trip.rideToFollow(progress(4), millis("08:30")))
        assertNull(trip.rideToFollow(progress(4, NavigationState.DWELLING), millis("08:30")))
        assertNull(trip.withRide(1) { it.copy(departureTimeZone = "Europe/Berlin") }.rideToFollow(progress(0), millis("08:30")))
        assertNull(trip.withRide(1) { it.copy(departureTime = null) }.rideToFollow(progress(0), millis("08:30")))
        assertNull(trip.withRide(1) { it.copy(cancelled = true) }.rideToFollow(progress(0), millis("08:30")))
        assertNull(testTrip(TravelMode.WALK, walkLeg(to = "神社")).rideToFollow(progress(0), millis("08:30")))
    }

    @Test
    fun `a ride that nobody follows is asked about once, and any other not too often`() {
        val ride = RideToFollow(1, 0, millis("08:37"))
        val asked = LiveLooks().also { assertTrue(it.isWorthOne(ride, 0)) }.asked(ride, 0)
        assertFalse(asked.isWorthOne(ride, LiveLooks.INTERVAL_MILLIS - 1))
        assertTrue("nobody answered yet", asked.isWorthOne(ride, LiveLooks.INTERVAL_MILLIS))
        assertFalse(asked.answered(isFollowed = false).isWorthOne(ride, LiveLooks.INTERVAL_MILLIS))
        assertTrue("the next one is another", asked.answered(isFollowed = false).isWorthOne(ride.copy(legIndex = 3), 1))
        assertFalse("on board only the arrival can change", asked.isWorthOne(ride, LiveLooks.INTERVAL_MILLIS, isUnderWay = true))
        assertTrue(asked.isWorthOne(ride, LiveLooks.INTERVAL_UNDER_WAY_MILLIS, isUnderWay = true))
        val often = (1 until LiveLooks.MOST_FOR_A_RIDE).fold(asked) { looks, _ -> looks.answered(isFollowed = true).asked(ride, 0) }
        assertFalse(often.isWorthOne(ride, Long.MAX_VALUE))
    }

    @Test
    fun `the same train takes over what is new and keeps what is not told`() {
        val new = trip.withNewsOf(legs(lateTrain, bus.copy(line = "8")), 1)
        val ride = requireNotNull(new.legs[1].transit)
        assertEquals(at("08:42") to at("08:59"), ride.departureTime to ride.arrivalTime)
        assertEquals("3" to "1", ride.departurePlatform to ride.arrivalPlatform)
        assertEquals(listOf(RideStop("小站")), ride.intermediateStops)
        assertEquals(listOf(at("08:52")), ride.laterDepartures)
        assertEquals("another line tells nothing", bus, new.legs[3].transit)
        assertEquals("beyond the place nothing changes", train, new.legs[5].transit)
        assertEquals("the way is the same", trip.legs.map { it.copy(transit = null) }, new.legs.map { it.copy(transit = null) })
    }

    @Test
    fun `another train of the line only tells what is wrong on it`() {
        val next = lateTrain.copy(scheduledDepartureTime = at("08:52"), notices = listOf(RideNotice("合成线晚点")))
        assertEquals(train.copy(notices = listOf(RideNotice("合成线晚点"))), trip.withNewsOf(legs(next), 1).legs[1].transit)
        assertEquals(trip, trip.withNewsOf(emptyList(), 1))
    }

    @Test
    fun `a train nobody sees for a moment stays as late as it was`() {
        val late = trip.withRide(1) { lateTrain }
        val unseen = lateTrain.copy(
            departureTime = at("08:37"), arrivalTime = at("08:55"), realtime = false,
            notices = listOf(RideNotice("合成线晚点")), laterDepartures = listOf(at("08:57")),
        )
        val expected = lateTrain.copy(notices = listOf(RideNotice("合成线晚点")), laterDepartures = listOf(at("08:57")))
        assertEquals(expected, late.withNewsOf(legs(unseen), 1).legs[1].transit)
        val cancelled = late.withNewsOf(legs(unseen.copy(cancelled = true)), 1).legs[1].transit
        assertEquals("but that it does not run is news", true, cancelled?.cancelled)
    }

    @Test
    fun `a trip with news is still the same way, and another one can take them over`() {
        val late = trip.withRide(1) { lateTrain }
        assertTrue(late.isSameWayAs(trip))
        assertFalse("another train", trip.withRide(1) { it.copy(departureTime = at("08:47")) }.isSameWayAs(trip))
        val edited = trip.copy(attribution = listOf("edited"), legs = trip.legs.take(5))
        val upToDate = edited.withNewsSince(trip, late)
        assertEquals(lateTrain, upToDate.legs[1].transit)
        assertEquals(edited, upToDate.withRide(1) { train })
        assertEquals("nothing is new", edited, edited.withNewsSince(trip, trip))
    }

    @Test
    fun `good news of the line is not told aloud`() {
        val longer = trip.withRide(1) { it.copy(notices = listOf(RideNotice("合成线延时运营"))) }
        assertNull(rideNews(trip, longer, progress(0), Instant.ofEpochMilli(millis("08:30"))))
    }

    @Test
    fun anOldArchiveWithAnImplicitTrueIsNotProofOfRideImpact() {
        val previous = kotlinx.serialization.json.Json.decodeFromString<RideNotice>(
            """{"title":"京成线：暂停运行","affectsRide":true,"updatedAt":"2026-12-24T19:01:00Z"}""",
        )
        assertEquals(true, previous.unverifiedLegacyWarning)
        val loaded = trip.withRide(1) { it.copy(notices = listOf(previous)) }
        assertNull(rideNews(trip, loaded, progress(0), Instant.ofEpochMilli(millis("08:30"))))
    }

    @Test
    fun mapsLineNoticesOnlyBelongToTheDeparturesThatActuallyReturnThem() {
        val notices = listOf(
            RideNotice("京成线：暂停运营", presentation = NoticePresentation.GOOGLE_WARNING),
            RideNotice("京成线：暂停运行", presentation = NoticePresentation.GOOGLE_WARNING),
        )
        val today = train.copy(notices = notices)
        val shown = trip.withNewsOf(legs(today), 1)
        assertEquals(notices, shown.legs[1].transit?.notices)
        assertNull(rideNews(trip, shown, progress(0), Instant.ofEpochMilli(millis("08:30"))))
        assertEquals(emptyList<RideNotice>(), shown.withNewsOf(legs(train), 1).legs[1].transit?.notices)
        assertEquals(emptyList<RideNotice>(), shown.withNewsOf(emptyList(), 1).legs[1].transit?.notices)
        val next = today.copy(scheduledDepartureTime = at("08:52"))
        assertEquals(emptyList<RideNotice>(), shown.withNewsOf(legs(next), 1).legs[1].transit?.notices)
    }

    @Test
    fun `a delay and a disruption are told once`() {
        val late = trip.withRide(1) { lateTrain }
        val now = Instant.ofEpochMilli(millis("08:30"))
        assertEquals("合成线 晚点 5 分，原定 08:37", rideNews(trip, late, progress(0), now))
        assertNull("told already", rideNews(late, late, progress(0), now))
        val alittleLater = late.withRide(1) { it.copy(departureTime = at("08:43")) }
        assertNull("one minute more is no news", rideNews(late, alittleLater, progress(0), now))
        val closed = late.withRide(1) { it.copy(notices = listOf(RideNotice("合成线停运", presentation = NoticePresentation.RIDE_WARNING))) }
        assertEquals("合成线停运", rideNews(late, closed, progress(0), now))
        assertEquals("合成线 晚点 5 分，原定 08:37，合成线停运", rideNews(trip, closed, progress(0), now))
    }

    @Test
    fun `on board it is told when the train gets there`() {
        val late = trip.withRide(1) { lateTrain }
        assertEquals("合成线 晚点 4 分，原定 08:55", rideNews(trip, late, progress(1), Instant.ofEpochMilli(millis("08:50"))))
    }

    @Test
    fun `the way is asked for as the timetable had it`() = runBlocking {
        val provider = RecordedJourney(legs(lateTrain))
        val new = planner(provider).planWithNewsOf(trip, RideToFollow(1, 0, millis("08:37")))
        assertEquals("2026-12-27T23:32:00Z", provider.asked.single().third.departureTime)
        assertEquals(trip.legs[1].from to trip.legs[4].to, provider.asked.single().run { first to second })
        assertEquals(at("08:42"), new?.legs?.get(1)?.transit?.departureTime)
        assertNull("nobody could be asked", planner(RecordedJourney(null)).planWithNewsOf(trip, RideToFollow(1, 0, millis("08:37"))))
    }

    @Test
    fun `guidance goes on where it was with the new times`() {
        val engine = NavigationEngine(trip, progress(1))
        engine.takeNewTimes(trip.withRide(1) { lateTrain })
        val underground = engine.onTick(millis("08:56"))
        assertEquals("by the old times it would be there", NavigationState.NAVIGATING, underground.progress.state)
        assertThrows(IllegalArgumentException::class.java) { engine.takeNewTimes(testTrip(TravelMode.TRANSIT, walkLeg(to = "神社"))) }
    }

    private fun planner(provider: ProviderAwareTransitJourneyProvider) = TourPlanner(roadProvider = NoRoads, transitProvider = provider)

    private fun legs(vararg rides: TransitLegDetails): List<TourLeg> = rides.map { rideLeg(it) }

    private fun TourPlan.withRide(index: Int, change: (TransitLegDetails) -> TransitLegDetails) = copy(
        legs = legs.mapIndexed { at, leg -> if (at == index) leg.copy(transit = leg.transit?.let(change)) else leg },
    )

    private fun progress(legIndex: Int, state: NavigationState = NavigationState.NAVIGATING) =
        NavigationProgress(tourId = "trip", legIndex = legIndex, state = state)

    private fun at(clock: String) = "2026-12-28T$clock:00+09:00"

    private fun millis(clock: String) = Instant.parse(at(clock)).toEpochMilli()
}

/** Answers every question with the same [rides]; without any nobody can be reached. */
private class RecordedJourney(private val rides: List<TourLeg>?) : ProviderAwareTransitJourneyProvider {
    val asked = mutableListOf<Triple<GeoPoint, GeoPoint, TransitJourneyQuery>>()

    override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery): TransitJourney {
        asked += Triple(from, to, query)
        return TransitJourney(rides ?: throw ApiException.UpstreamUnavailable(), "", "")
    }

    override suspend fun journey(from: GeoPoint, to: GeoPoint, query: TransitJourneyQuery, context: RoutingProviderContext) =
        journey(from, to, query)
}

private object NoRoads : RoadRoutingProvider {
    override suspend fun matrix(mode: TravelMode, points: List<GeoPoint>, objective: RouteObjective): TravelMatrix = error("No road is asked for")
    override suspend fun directions(mode: TravelMode, points: List<GeoPoint>): RoadRoute = error("No road is asked for")
}
