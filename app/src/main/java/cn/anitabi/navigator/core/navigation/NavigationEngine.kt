package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.model.TurnKind
import cn.anitabi.navigator.core.routing.TourOptimizer
import kotlin.math.max

/**
 * Follows the user along the route of [plan]. [hasOldTimes] says that its rides are gone and no
 * others were found, or that the user is on a later one than planned: it still leads there, but its
 * timetable tells nothing any more.
 */
class NavigationEngine(
    private var plan: TourPlan,
    initialProgress: NavigationProgress = NavigationProgress(tourId = plan.id),
    private var hasOldTimes: Boolean = false,
) {
    var progress: NavigationProgress = initialProgress
        private set

    /** Whether the way to a start that was left out has been asked for, which happens once. */
    private var hasAskedForStart = false

    /**
     * The last fix that at least told the station, and when it came. The next ride is judged from
     * it, and a transit route that is planned again may start there. Kept in memory only.
     */
    var lastUsableFix: TimedLocation? = null
        private set

    /** The last precise fix, so a timer tick keeps showing guidance measured from where the user is. */
    private val deviation = TransitDeviation()
    private var lastPreciseFix: TimedLocation? = null
    private val lastPreciseLocation: GeoPoint? get() = lastPreciseFix?.coordinate

    /** Kept in memory only: the first engine of a trip starts out trusting the position for a while. */
    private var freshness = LocationFreshness()

    /** When the shown position was last renewed. On a ride also a rough fix does that, which decides nothing. */
    private var shownFreshness = LocationFreshness()

    /** Where the ride under way was seen since the last exact position. Kept in memory only. */
    private var rideSight: RideSight? = null

    /** The measured way of each leg, made when it is first asked for. */
    private val lines = mutableMapOf<Int, RouteLine>()

    /** Where on its leg each step starts, measured once too: a long drive has many of both. */
    private val stepStarts = mutableMapOf<Int, List<Double>>()

    /** Where on which leg the user was last taken to be, and how far along it they have been: a route may use a street twice. */
    private var lastAlong: LegPlace? = null

    /** The last exact position when a transit trip came to the leg under way: it tells no place on that one. Memory only. */
    private var fixBeforeLeg: TimedLocation? = null

    /** How close the user has surely been to the station of the walk under way since its ride left. Memory only. */
    private var approach: Approach? = null

    /** What the positions said so far about the user and the ride ahead. Kept in memory only. */
    private var watchedRide: WatchedRide? = null

    /** What the positions said about the walks behind the leg under way. Kept in memory only. */
    private var walkWatch = WalkWatch()

    /** How long the user has been around the end of the leg under way, and around a later station. Kept in memory only. */
    private var arrivals = ArrivalWatch()
    private var laterStation = LaterStationWatch()

    /** The corner on the other side of the street that the user has come to, and when. Memory only. */
    private var cornerAcross: Pair<LegStep, Long>? = null

    /** The step whose turn was told last, which can be the one before the step under way. */
    private var toldStep: LegStep? = null

    /** The turn that was announced a second time from close by. */
    private var nearTurn: LegStep? = null

    /** Since when the user has been going on after a turn that no position came near. Memory only. */
    private var missedTurnSinceEpochMillis: Long? = null

    /**
     * Where the user was when the stay began, and since when they have been walking away. Null as
     * long as only the timetable says that they are at the place: a late ride is still on its way.
     */
    private var stayedAt: GeoPoint? = null
    private var leavingSinceEpochMillis: Long? = null

    /** Where the user was seen when the leg under way ended. Null where the timetable has ended it. */
    private var arrivedAt: GeoPoint? = null

    /**
     * Where a stay takes place that was under way when the app was closed. The rest of the trip was
     * planned again since then, so no leg leads to that place any more: it is the place reached
     * last. The one the trip began at was ticked off without a stay.
     */
    private val reopenedStay: PilgrimagePoint? by lazy {
        val placesById = plan.selectedPoints.associateBy { it.id }
        initialProgress.completedPointIds.mapNotNull(placesById::get).lastOrNull { it.coordinate != plan.initialStart }
    }

    /**
     * A trip stopped during a stay is saved on the leg to the place it had reached, and goes on with
     * the next one, see [legToGoOnWith]. One that was reopened during that stay has no leg under way
     * at all, and goes on with the first.
     */
    fun start(): NavigationUpdate {
        require(progress.state == NavigationState.PLANNED) { "Only a planned tour can be started" }
        val legIndex = plan.legToGoOnWith(progress)
        progress = when {
            legIndex == progress.legIndex -> progress.copy(state = NavigationState.NAVIGATING)
            legIndex > plan.legs.lastIndex -> progress.copy(legIndex = plan.legs.lastIndex.coerceAtLeast(0)).withLegBehind()
            else -> progress.copy(state = NavigationState.NAVIGATING, legIndex = legIndex, stepIndex = 0)
        }
        return snapshot()
    }

    /**
     * [accuracyMeters] says how far the fix is trusted. A precise one drives everything. One that
     * only tells the station moves the shown position and the decisions made at the size of a
     * station. A coarser one only moves the shown position along a ride, see [RideSight], and
     * otherwise changes nothing. A caller that passes none is taken at its word.
     */
    fun onLocation(location: GeoPoint, nowEpochMillis: Long, accuracyMeters: Double = 0.0): NavigationUpdate {
        noteTime(nowEpochMillis)
        val quality = locationFixQuality(accuracyMeters)
        if (plan.mode == TravelMode.TRANSIT &&
            (quality != LocationFixQuality.PRECISE || lastPreciseFix?.let { nowEpochMillis - it.atEpochMillis > LOCATION_STALE_AFTER_MILLIS } == true)
        ) {
            deviation.reset()
            if (progress.offRouteSinceEpochMillis != null) progress = progress.copy(offRouteSinceEpochMillis = null)
        }
        if (quality == LocationFixQuality.UNUSABLE) return snapshot(seenOnRide(location, accuracyMeters, nowEpochMillis))
        val blindMillis = freshness.unknownForMillis
        freshness.onUsableFix(nowEpochMillis)
        shownFreshness.onUsableFix(nowEpochMillis)
        val seenBefore = lastUsableFix?.coordinate
        lastUsableFix = TimedLocation(location, nowEpochMillis)
        val isPrecise = quality == LocationFixQuality.PRECISE
        if (isPrecise) {
            lastPreciseFix = lastUsableFix
            rideSight = null
        }
        val shown = ShownFix(location, accuracyMeters)
        val hasBoarded = watchRideAhead(shown, isPrecise, nowEpochMillis)
        if (progress.state == NavigationState.DWELLING && isPrecise) leaveWhenWalkingAway(location, nowEpochMillis)
        if (progress.state != NavigationState.NAVIGATING) return snapshot(shown, hasBoarded = hasBoarded)
        lookForStart(shown, isPrecise, blindMillis)
        val laterLeg = laterLegIndex(shown, isPrecise, seenBefore, nowEpochMillis)
        (rideTaken() ?: laterLeg)?.let { takeUp(it, location) }
        val leg = currentLeg() ?: return complete(shown)
        val hasLeftRoute = isPrecise && followRoute(shown, leg, nowEpochMillis)
        if (isAtEndOfLeg(shown, nowEpochMillis) && !isComingBy(leg, nowEpochMillis)) {
            arrivedAt = location
            progress = progress.copy(state = NavigationState.ARRIVING, offRouteSinceEpochMillis = null)
        }
        val requestReroute = isPrecise && needsWayToStart(nowEpochMillis) || hasLeftRoute
        val onRide = if (isPrecise) null else seenOnRide(location, accuracyMeters, nowEpochMillis)
        return snapshot(onRide ?: shown, requestReroute, hasBoarded)
    }

    /** Whoever was last seen exactly before the ride got on where it begins, and can not have come any distance since. */
    private fun boardingSight(line: RouteLine): RideSight? {
        val before = fixBeforeLeg ?: return null
        val start = line.points.firstOrNull() ?: return null
        return sightOn(progress.legIndex, line, start, STATION_FIX_ACCURACY_METERS, before.atEpochMillis, aroundMeters = 0.0)
    }

    private fun noteTime(nowEpochMillis: Long) {
        freshness.onTime(nowEpochMillis)
        shownFreshness.onTime(nowEpochMillis)
    }

    /** Where to show the user on the ride under way for a fix that is not exact; null when it says nothing about one. */
    private fun seenOnRide(location: GeoPoint, accuracyMeters: Double, nowEpochMillis: Long): ShownFix? {
        val leg = currentLeg()?.takeIf { progress.state == NavigationState.NAVIGATING } ?: return null
        if (leg.transit == null && leg.mode != TravelMode.TRANSIT) return null
        val line = lineOf(progress.legIndex)
        val before = rideSight?.takeIf { it.legIndex == progress.legIndex } ?: lastExactSight(line) ?: boardingSight(line)
        val sight = if (before != null) {
            before.after(line, location, accuracyMeters, nowEpochMillis)
        } else {
            sightOn(progress.legIndex, line, location, accuracyMeters, nowEpochMillis, beginningOf(progress.stepIndex))
        } ?: return null
        rideSight = sight
        shownFreshness.onUsableFix(nowEpochMillis)
        return ShownFix(sight.position.point, accuracyMeters)
    }

    /** Where on the ride under way the last exact position was, for the rough ones that follow it. */
    private fun lastExactSight(line: RouteLine): RideSight? {
        val last = lastAlong?.takeIf { it.legIndex == progress.legIndex } ?: return null
        return sightOn(progress.legIndex, line, last.seen.coordinate, PRECISE_FIX_ACCURACY_METERS, last.seen.atEpochMillis, last.alongMeters)
    }

    /**
     * Looks whether the user set out at the place the trip begins at; only a precise fix can deny
     * it, and none can once another place is reached. Coming by a start that was left out later on
     * reaches it as well, but only by being seen there: a time without any position tells nothing.
     */
    private fun lookForStart(fix: ShownFix, isPrecise: Boolean, blindMillis: Long) {
        val unseen = plan.startUnseen(progress)
        val start = unseen ?: plan.startLeftOut(progress) ?: return
        val unknownMillis = if (unseen == null) 0L else blindMillis
        progress = when {
            canHaveSetOutAt(start.coordinate, fix.coordinate, fix.accuracyMeters, plan.mode, unknownMillis) ->
                progress.withStartReached(start)
            isPrecise -> progress.withStartAhead(start)
            else -> return
        }
    }

    /** So long without any position, as underground, nobody can tell any more whether the user was at the start. */
    private fun giveUpOnStart() {
        val isUnknown = progress.isStartUnseen && freshness.unknownForMillis > START_GIVEN_UP_AFTER_MILLIS
        if (isUnknown) progress = progress.copy(isStartUnseen = false)
    }

    /** True once: the user is on the way, and nothing leads them to the start they have not been at. */
    private fun needsWayToStart(nowEpochMillis: Long): Boolean {
        if (hasAskedForStart || progress.state != NavigationState.NAVIGATING || plan.startLeftOut(progress) == null) return false
        hasAskedForStart = true
        progress = progress.copy(lastRerouteEpochMillis = nowEpochMillis)
        return true
    }

    /** Moves along the steps and keeps the off-route clock. True when the route should be planned again. */
    private fun followRoute(fix: ShownFix, leg: TourLeg, nowEpochMillis: Long): Boolean {
        val location = fix.coordinate
        val reached = if (plan.mode == TravelMode.TRANSIT) cornerReached(fix, leg, nowEpochMillis) else advancedStepIndex(location, leg, progress.stepIndex)
        progress = progress.copy(stepIndex = passedStepIndex(leg, reached, nowEpochMillis) ?: reached)
        val offset = distanceFromLegMeters(progress.legIndex, location)
        val isOnRoute = if (plan.mode == TravelMode.TRANSIT) {
            plan.startLeftOut(progress) != null || !deviation.isOffRoute(leg, offset, TimedLocation(location, nowEpochMillis))
        } else {
            offset <= plan.mode.offRouteThresholdMeters()
        }
        if (isOnRoute) {
            progress = progress.copy(offRouteSinceEpochMillis = null)
            return false
        }
        val offRouteSince = progress.offRouteSinceEpochMillis ?: nowEpochMillis
        val sustained = nowEpochMillis - offRouteSince >= OFF_ROUTE_CONFIRMATION_MILLIS
        val cooledDown = progress.lastRerouteEpochMillis?.let {
            nowEpochMillis - it >= REROUTE_COOLDOWN_MILLIS
        } ?: true
        val requestReroute = sustained && cooledDown &&
            (plan.mode != TravelMode.TRANSIT || deviation.canStartHere(leg))
        progress = progress.copy(
            offRouteSinceEpochMillis = offRouteSince,
            lastRerouteEpochMillis = if (requestReroute) nowEpochMillis else progress.lastRerouteEpochMillis,
        )
        return requestReroute
    }

    /**
     * [holdsTimetable] says that the timetable of this route no longer holds. It must not move the
     * trip on then: a new route that is asked for starts where the trip was at that moment, and would
     * lead back; and with old times the user is not where the timetable has them.
     */
    fun onTick(nowEpochMillis: Long, holdsTimetable: Boolean = false): NavigationUpdate {
        noteTime(nowEpochMillis)
        giveUpOnStart()
        giveUpTimesOfMissedRide()
        val leg = currentLeg()
        progress = when (progress.state) {
            NavigationState.NAVIGATING -> {
                if (!holdsTimetable && (hasRideArrived(nowEpochMillis) || isNextRideLeaving(nowEpochMillis))) {
                    arrivedAt = null
                    progress.copy(state = NavigationState.ARRIVING)
                } else {
                    progress
                }
            }
            NavigationState.ARRIVING -> {
                val pointId = leg?.destinationPointId
                if (pointId == null) {
                    progress.withStartReachedAtTheEnd().withLegBehind()
                } else {
                    stayedAt = arrivedAt
                    leavingSinceEpochMillis = null
                    progress.copy(
                        state = NavigationState.DWELLING,
                        completedPointIds = progress.completedPointIds + pointId,
                        dwellingUntilEpochMillis = nowEpochMillis + plan.stayAt(pointId) * 60_000L,
                        isStartUnseen = false,
                    )
                }
            }
            NavigationState.DWELLING -> {
                if (nowEpochMillis >= (progress.dwellingUntilEpochMillis ?: nowEpochMillis)) progress.withLegBehind() else progress
            }
            NavigationState.NEXT_STOP -> {
                val nextLegIndex = rideTaken() ?: (progress.legIndex + 1)
                if (nextLegIndex >= plan.legs.size) {
                    progress.copy(legIndex = plan.legs.lastIndex.coerceAtLeast(0)).withLegBehind()
                } else {
                    missedTurnSinceEpochMillis = null
                    if (plan.mode == TravelMode.TRANSIT) fixBeforeLeg = lastPreciseFix
                    progress.copy(
                        state = NavigationState.NAVIGATING,
                        legIndex = nextLegIndex,
                        offRouteSinceEpochMillis = null,
                        stepIndex = 0,
                    )
                }
            }
            else -> progress
        }
        return snapshot()
    }

    fun manualArrival(): NavigationUpdate {
        if (progress.state == NavigationState.NAVIGATING) {
            arrivedAt = lastPreciseLocation
            progress = progress.copy(state = NavigationState.ARRIVING, offRouteSinceEpochMillis = null)
        }
        return snapshot()
    }

    /**
     * On to the next leg. After the last one there is none, so the tour is complete at once: nobody
     * is told to go where they have just been. Only a start that was left out is still to come then,
     * and the trip waits for the way there, see [isRouteUsedUp].
     */
    private fun NavigationProgress.withLegBehind(): NavigationProgress {
        val isLast = legIndex >= plan.legs.lastIndex && plan.startLeftOut(this) == null
        return copy(
            state = if (isLast) NavigationState.COMPLETED else NavigationState.NEXT_STOP,
            dwellingUntilEpochMillis = null,
        )
    }

    /** The last leg of a round trip leads back to the start, also for somebody who set out somewhere else. */
    private fun NavigationProgress.withStartReachedAtTheEnd(): NavigationProgress {
        val start = plan.startLeftOut(this)?.takeIf { legIndex == plan.legs.lastIndex } ?: return this
        return withStartReached(start)
    }

    /** Takes the place of [before] on a new route. How long no position was known does not depend on the way. */
    fun goOnFrom(before: NavigationEngine) {
        freshness = before.freshness
        shownFreshness = before.shownFreshness
    }

    /**
     * Takes the place of [before], after a change of the later stops. That one has seen which turn is
     * made already, whether the user is on a ride and where they stood, which the stored progress does
     * not tell. It counts as long as the way is the same.
     */
    fun takeOverFrom(before: NavigationEngine) {
        goOnFrom(before)
        val legBefore = before.currentLeg()
        if (legBefore == null || legBefore != currentLeg() || before.progress.legIndex != progress.legIndex) return
        toldStep = before.toldStep
        lastAlong = before.lastAlong
        lastPreciseFix = before.lastPreciseFix
        fixBeforeLeg = before.fixBeforeLeg
        rideSight = before.rideSight
        lastUsableFix = before.lastUsableFix
        walkWatch = before.walkWatch
        arrivals = before.arrivals
        arrivedAt = before.arrivedAt
        stayedAt = before.stayedAt
        watchedRide = before.watchedRide?.takeIf { before.plan.legs[it.legIndex] == plan.legs.getOrNull(it.legIndex) }
    }

    /** A transfer changed downstream. The current ride is now the first leg of the remaining route. */
    internal fun continueRideFrom(before: NavigationEngine) {
        goOnFrom(before)
        if (currentLeg() != before.currentLeg()) return
        lastPreciseFix = before.lastPreciseFix
        lastUsableFix = before.lastUsableFix
        fixBeforeLeg = before.fixBeforeLeg
        watchedRide = before.watchOfRideUnderWay()?.let { WatchedRide(progress.legIndex, it) }
    }

    /** Goes on by [newPlan], which leads the same way at other times. Everything seen so far still counts. */
    fun takeNewTimes(newPlan: TourPlan) {
        require(newPlan.legs.map { it.copy(transit = null) } == plan.legs.map { it.copy(transit = null) }) { "Only times may change" }
        plan = newPlan
    }

    /** The next ride has left without the user, and no other could be found. Where they are on the way stays as it is. */
    fun goOnWithOldTimes() {
        hasOldTimes = true
    }

    /** Ends the stay at a place before its time is up. The trip goes on as it does after a full stay. */
    fun leaveStop(): NavigationUpdate {
        if (progress.state == NavigationState.DWELLING) progress = progress.withLegBehind()
        return snapshot()
    }

    /**
     * Nobody should have to tell the app that they have left. Someone who keeps away from the
     * place, and from where they stood when the stay began, for a few seconds has moved on. The
     * second condition is for a place marked as reached from afar, because it can not be entered:
     * the stay there must not end at once. Places can also lie closer together than that; then
     * standing at the next one is what tells it. Nobody leaves a place before being seen there.
     */
    private fun leaveWhenWalkingAway(location: GeoPoint, nowEpochMillis: Long) {
        val place = currentLeg()?.to ?: reopenedStay?.coordinate ?: plan.legs.firstOrNull()?.from ?: return
        val radius = plan.leaveRadiusMeters(currentLeg()?.destinationPointId ?: reopenedStay?.id)
        val stayed = stayedAt ?: location.takeIf { TourOptimizer.haversineMeters(it, place) <= radius } ?: return
        stayedAt = stayed
        val isAway = listOf(stayed, place).all { TourOptimizer.haversineMeters(location, it) > radius }
        val since = if (isAway || isAtNextPlace(location, place)) leavingSinceEpochMillis ?: nowEpochMillis else null
        leavingSinceEpochMillis = since
        if (since != null && nowEpochMillis - since >= plan.mode.leaveConfirmationMillis()) leaveStop()
    }

    private fun isAtNextPlace(location: GeoPoint, place: GeoPoint): Boolean {
        val next = plan.legs.getOrNull(progress.legIndex + 1)?.takeIf { it.destinationPointId != null }?.to ?: return false
        val distance = TourOptimizer.haversineMeters(location, next)
        return distance <= ARRIVAL_RADIUS_METERS && distance < TourOptimizer.haversineMeters(location, place)
    }

    /** To be asked at every position, because how long the user has been around there counts as well. */
    private fun isAtEndOfLeg(fix: ShownFix, nowEpochMillis: Long): Boolean {
        val seenBefore = listOfNotNull(stayedAt, fixBeforeLeg?.coordinate)
        val end = plan.endOfLeg(progress.legIndex, timesHold = !hasOldTimes && !isOnEarlierRide(), seenBefore) ?: return false
        val hasTurnAhead = progress.stepIndex < plan.legs[progress.legIndex].steps.lastIndex
        arrivals = arrivals.after(end, ArrivalWatch.Fix(fix.coordinate, fix.accuracyMeters, nowEpochMillis, hasTurnAhead))
        return arrivals.hasReached
    }

    /** Whoever was seen to set out long before the ride under way leaves gets there before it as well. */
    private fun isOnEarlierRide(): Boolean {
        val departure = currentLeg()?.transit?.earliestDepartureMillis() ?: return false
        val leftAt = watchOfRideAhead()?.takeIf { it.legIndex == progress.legIndex }?.watch?.leftAtMillis ?: return false
        return departure - leftAt > TransitRefreshPolicy.MISSED_CONNECTION_GRACE_MILLIS
    }

    /**
     * A bus comes by the place as well, before its stop or behind it, and nobody aboard has reached the
     * place. Where hardly any walk is left from the stop, the place is where the bus stops.
     */
    private fun isComingBy(leg: TourLeg, nowEpochMillis: Long): Boolean =
        plan.mode == TravelMode.TRANSIT && leg.mode == TravelMode.WALK &&
            (leg.destinationPointId != null || progress.legIndex == plan.legs.lastIndex) &&
            TourOptimizer.haversineMeters(leg.from, leg.to) > ARRIVAL_RADIUS_METERS &&
            walkWatch.hasRidden(COMING_BY_MILLIS, nowEpochMillis)

    /** Goes on with a later leg. A walk can be taken up in its middle, with its first corners behind the user. */
    private fun takeUp(legIndex: Int, location: GeoPoint) {
        progress = progress.copy(legIndex = legIndex, stepIndex = 0, offRouteSinceEpochMillis = null)
        // After a rough position the last exact one can be from far away, before this leg, and no corner is known to be made.
        val isFromFarAway = lastPreciseLocation?.let { TourOptimizer.haversineMeters(it, location) > STATION_RADIUS_METERS } == true
        if (isFromFarAway) fixBeforeLeg = lastPreciseFix
        val walk = plan.legs[legIndex].takeIf { it.transit == null && lastPreciseFix == lastUsableFix } ?: return
        val along = lineOf(legIndex).locate(location)?.alongMeters ?: return
        val step = walk.steps.indices.lastOrNull { walk.steps[it].coordinate != null && alongOfStep(it, walk) <= along } ?: 0
        progress = progress.copy(stepIndex = step)
    }

    /**
     * The later leg the user is already on, when guidance missed the change to it because GPS is poor
     * inside stations: a ride, or a walk behind one, also while the ride before it is still to leave.
     * A chosen place in between is never skipped, and whoever is at the next one by now is there,
     * whichever way they came.
     */
    private fun laterLegIndex(fix: ShownFix, isPrecise: Boolean, seenBefore: GeoPoint?, nowEpochMillis: Long): Int? {
        val leg = currentLeg()?.takeIf { plan.mode == TravelMode.TRANSIT } ?: return null
        val hasSetOff = leg.transit != null || hasLeftStation(leg, fix, seenBefore, nowEpochMillis)
        val isOffLeg = distanceFromLegMeters(progress.legIndex, fix.coordinate) > STATION_RADIUS_METERS
        val last = progress.legIndex + plan.wayFrom(progress.legIndex).lastIndex
        laterStation = laterStation.after(ArrivalWatch.Fix(fix.coordinate, fix.accuracyMeters, nowEpochMillis), plan.ridesIn(progress.legIndex + 1..last))
        laterStation.rideBehind(nowEpochMillis)?.let { return minOf(it + 1, last) }
        val ride = (last downTo progress.legIndex + 1).firstOrNull { isOffLeg && isRidden(it, fix.coordinate, nowEpochMillis, hasSetOff) }
        // A rough fix neither tells that somebody is on a walk nor that they are not.
        if (!isPrecise) return ride
        val isAtPlace = TourOptimizer.haversineMeters(fix.coordinate, plan.legs[last].to) <= ARRIVAL_RADIUS_METERS
        val walksHere = (progress.legIndex + 1..last).filter {
            isOnWalk(it, fix.coordinate) && (isOffLeg || isAtPlace && it == last)
        }.toSet()
        walkWatch = walkWatch.after(WalkWatch.Seen(fix.coordinate, fix.accuracyMeters, nowEpochMillis), walksHere)
        return ride ?: walkWatch.walkUnderWay(nowEpochMillis)
    }

    private fun isOnWalk(legIndex: Int, location: GeoPoint): Boolean {
        val walk = plan.legs[legIndex].takeIf { it.transit == null } ?: return false
        return minOf(distanceFromLegMeters(legIndex, location), TourOptimizer.haversineMeters(location, walk.to)) <= BESIDE_WALK_METERS
    }

    /**
     * A street can follow the whole line. So being along it only puts somebody on the ride who
     * [hasSetOff], and only once it has left. Anybody else has to be at its last station, and without
     * a departure time that is all there is to go by.
     */
    private fun isRidden(legIndex: Int, location: GeoPoint, nowEpochMillis: Long, hasSetOff: Boolean): Boolean {
        val leg = plan.legs[legIndex]
        val ride = leg.transit ?: return false
        val isAtItsEnd = TourOptimizer.haversineMeters(location, leg.to) <= STATION_RADIUS_METERS
        val departure = ride.departureTime?.let(::timetableMillisOrNull) ?: return isAtItsEnd
        return nowEpochMillis >= departure && (hasSetOff || isAtItsEnd) &&
            distanceFromLegMeters(legIndex, location) <= STATION_RADIUS_METERS
    }

    /**
     * Whether the user has got away from the station that [walk] leads to since its ride left. Whoever
     * is late comes towards it, also on a street beside the tracks, and has to be told there that the
     * ride is gone. How far a position can be off does not count as a way made. It begins with where
     * they were [seenBefore]; a new engine knows only where the walk began. To be asked at every
     * position, because the closest one is remembered.
     */
    private fun hasLeftStation(walk: TourLeg, fix: ShownFix, seenBefore: GeoPoint?, nowEpochMillis: Long): Boolean {
        val departure = plan.nextRideDepartureMillis(progress.legIndex)
        if (departure != null && nowEpochMillis < departure) return false
        val closest = approach?.takeIf { it.legIndex == progress.legIndex }?.closestMeters
            ?: TourOptimizer.haversineMeters(seenBefore ?: walk.from, walk.to)
        val distance = TourOptimizer.haversineMeters(fix.coordinate, walk.to)
        approach = Approach(progress.legIndex, minOf(closest, distance + fix.accuracyMeters))
        return distance - fix.accuracyMeters - closest >= LEFT_STATION_METERS
    }

    /** The leg of the ride under way, or of the next one before the next place. */
    private fun rideAhead(): Int? {
        val first = plan.legAhead(progress).coerceAtLeast(0)
        return plan.wayFrom(first).indexOfFirst { it.transit != null }.takeIf { it >= 0 }?.let { first + it }
    }

    /** What is known of the user and [rideAhead]; what was known of the ride before it says nothing any more. */
    private fun watchOfRideAhead(): WatchedRide? = watchedRide?.takeIf { it.legIndex == rideAhead() }

    internal fun confirmCurrentRide(nowEpochMillis: Long) {
        if (progress.state != NavigationState.NAVIGATING || progress.isPaused || currentLeg()?.transit == null) return
        val confirmed = (watchOfRideUnderWay() ?: StationWatch()).confirmed(nowEpochMillis)
        watchedRide = WatchedRide(progress.legIndex, confirmed)
    }

    /** Follows the user around the station of [rideAhead], also during a stay beside it. True when this [fix] puts them on the ride. */
    private fun watchRideAhead(fix: ShownFix, isPrecise: Boolean, nowEpochMillis: Long): Boolean {
        val legIndex = rideAhead() ?: return false
        val before = watchOfRideAhead()?.watch ?: StationWatch()
        val distance = TourOptimizer.haversineMeters(fix.coordinate, plan.legs[legIndex].from)
        val after = if (isPrecise) {
            before.seenAt(distance, fix.accuracyMeters, isAlongRide(legIndex, fix.coordinate), nowEpochMillis)
        } else {
            before.seenRoughlyAt(distance, nowEpochMillis)
        }
        watchedRide = WatchedRide(legIndex, after)
        return after.hasLeft && !before.hasLeft
    }

    /** Whether the ride comes past [location]. Around its first station that means in the direction it leaves. */
    private fun isAlongRide(legIndex: Int, location: GeoPoint): Boolean {
        val place = lineOf(legIndex).locate(location) ?: return false
        return place.offsetMeters <= minOf(place.alongMeters, STATION_RADIUS_METERS)
    }

    /** The next ride, once the user is on it while guidance is still at the stay or the walk before it. */
    private fun rideTaken(): Int? = watchOfRideAhead()?.takeIf { it.watch.hasLeft && it.legIndex > progress.legIndex }?.legIndex

    private fun boarding(): Boarding {
        val ride = watchOfRideAhead() ?: return Boarding.UNKNOWN
        val lastThere = ride.watch.lastThereAtMillis
        val isMissed = TransitRefreshPolicy.isMissed(plan.legs[ride.legIndex], lastThere)
        return when {
            ride.watch.hasLeft -> Boarding.ABOARD
            isMissed && lastThere == lastUsableFix?.atEpochMillis -> Boarding.MISSED
            else -> Boarding.UNKNOWN
        }
    }

    /** What is known of the user and the ride guidance is on. */
    private fun watchOfRideUnderWay(): StationWatch? =
        watchOfRideAhead()?.takeIf { progress.state == NavigationState.NAVIGATING && it.legIndex == progress.legIndex }?.watch

    /** Whoever was still at the station when the ride under way was long gone is on a later one, if on any. */
    private fun giveUpTimesOfMissedRide() {
        val ride = currentLeg() ?: return
        if (TransitRefreshPolicy.isMissed(ride, watchOfRideUnderWay()?.lastThereAtMillis)) hasOldTimes = true
    }

    /**
     * Whether the ride under way is at its last station by now, as far as the timetable knows. Nobody
     * is on it who was just seen at its first, and a late one that is still seen on its way is not there.
     */
    private fun hasRideArrived(nowEpochMillis: Long): Boolean {
        val leg = currentLeg() ?: return false
        val ride = leg.transit?.takeUnless { hasOldTimes } ?: return false
        val arrival = ride.arrivalTime?.let(::timetableMillisOrNull) ?: return false
        if (nowEpochMillis < arrival || isStillRiding(leg, nowEpochMillis)) return false
        val departure = ride.departureTime?.let(::timetableMillisOrNull) ?: return true
        if (!freshness.isStale && lastUsableFix?.let { leg.isStillAhead(it.coordinate) } == true) return false
        val lastThere = watchOfRideUnderWay()?.lastThereAtMillis ?: return true
        return lastThere < departure || nowEpochMillis - lastThere > LOCATION_STALE_AFTER_MILLIS
    }

    /**
     * Whether the user was seen riding along [leg] until just now, with more of it to go than the size
     * of a station. A rough position, as under the roof of one, is enough to tell that they are there.
     */
    private fun isStillRiding(leg: TourLeg, nowEpochMillis: Long): Boolean {
        val location = lastPreciseLocation ?: return false
        val latest = lastUsableFix?.coordinate ?: location
        return !freshness.isStale && walkWatch.hasRidden(STILL_RIDING_MILLIS, nowEpochMillis) &&
            TourOptimizer.haversineMeters(latest, leg.to) > STATION_RADIUS_METERS &&
            distanceFromLegMeters(progress.legIndex, location) <= STATION_RADIUS_METERS
    }

    /**
     * The walk to a ride is over once the ride leaves, if the user was last seen at its station.
     * When no position has come for a while, as underground, the timetable is all there is, and
     * the walk is over when the ride leaves wherever the user was last seen. With old times only
     * the position tells it: another ride is looked up at the station for the one that is gone.
     */
    private fun isNextRideLeaving(nowEpochMillis: Long): Boolean {
        val departure = plan.nextRideDepartureMillis(progress.legIndex) ?: return false
        if (nowEpochMillis < departure) return false
        if (freshness.isStale) return !hasOldTimes
        val station = currentLeg()?.to ?: return false
        val location = lastUsableFix?.coordinate ?: return false
        return TourOptimizer.haversineMeters(location, station) <= STATION_RADIUS_METERS
    }

    private fun currentLeg(): TourLeg? = plan.legs.getOrNull(progress.legIndex)

    private fun lineOf(legIndex: Int): RouteLine = lines.getOrPut(legIndex) { plan.legs[legIndex].routeLine() }

    private fun distanceFromLegMeters(legIndex: Int, location: GeoPoint): Double =
        lineOf(legIndex).locate(location)?.offsetMeters ?: Double.POSITIVE_INFINITY

    /**
     * Where on the leg under way the user was last seen exactly; null before that. An engine that has not
     * seen them yet, as after a trip was ended and continued, knows that they came to the beginning of the
     * step. Seen off the route, as at the station before the ride, or where nobody comes to so soon, the place
     * found is not remembered: that would have them further along than they ever were.
     */
    private fun routePosition(): RoutePosition? {
        val leg = currentLeg() ?: return null
        val fix = lastPreciseFix?.takeIf { it != fixBeforeLeg } ?: return null
        val last = lastAlong?.takeIf { it.legIndex == progress.legIndex }
        val begun = beginningOf(progress.stepIndex)
        val found = lineOf(progress.legIndex).locate(fix.coordinate, last?.alongMeters ?: begun, last?.furthestMeters ?: begun) ?: return null
        val isOffRoute = found.offsetMeters > leg.mode.offRouteThresholdMeters()
        if (isOffRoute || last != null && leg.mode.hasGoneAstray(last.seen, fix)) return found
        lastAlong = LegPlace(progress.legIndex, found.alongMeters, max(found.alongMeters, last?.furthestMeters ?: 0.0), fix)
        return found
    }

    /** Where on the leg under way the user is with the last exact position; null when that was not remembered. */
    private fun believedPosition(): RoutePosition? =
        routePosition()?.takeIf { lastAlong?.legIndex == progress.legIndex && lastAlong?.seen == lastPreciseFix }

    /**
     * Where on the leg the step at [index] begins. The first position is looked for around it, so that a
     * route coming back past its start is not taken up near its end.
     */
    private fun beginningOf(index: Int): Double? {
        val leg = currentLeg() ?: return null
        val isPlaced = leg.steps.getOrNull(index)?.coordinate != null
        return if (isPlaced) alongOfStep(index, leg) else 0.0.takeIf { index == 0 }
    }

    private fun advancedStepIndex(location: GeoPoint, leg: TourLeg, currentIndex: Int): Int {
        var index = currentIndex.coerceIn(0, leg.steps.lastIndex.coerceAtLeast(0))
        while (index < leg.steps.lastIndex && leg.metersToStep(index + 1, location) <= STEP_ADVANCE_RADIUS_METERS) index += 1
        return index
    }

    private fun TourLeg.metersToStep(index: Int, location: GeoPoint): Double = steps.getOrNull(index)?.coordinate
        ?.let { TourOptimizer.haversineMeters(location, it) } ?: Double.POSITIVE_INFINITY

    /**
     * The step under way on a walk of a transit trip. While a detour is being confirmed, one
     * missed turn must not hold the rest back. Of corners close together each is told: the next one
     * waits until the last is no longer nearer. One across the street can still be a long way ahead, up
     * to a crossing and back, unless the user has crossed over already: then it is for some seconds
     * nearer than the side of the street they are taken to be on.
     */
    private fun cornerReached(fix: ShownFix, leg: TourLeg, nowEpochMillis: Long): Int {
        val index = progress.stepIndex.coerceIn(0, leg.steps.lastIndex.coerceAtLeast(0))
        val place = routePosition() ?: return index
        val reach = minOf(STEP_ADVANCE_RADIUS_METERS, leg.metersToStep(index, fix.coordinate))
        val near = (index + 1..leg.steps.lastIndex).filter { leg.metersToStep(it, fix.coordinate) <= reach }
        val ahead = near.firstOrNull { alongOfStep(it, leg) <= place.alongMeters + STEP_ADVANCE_RADIUS_METERS }
        val across = near.firstOrNull { leg.metersToStep(it, fix.coordinate) + CROSSED_ACCURACY_SHARE * fix.accuracyMeters < place.offsetMeters }
            ?.let { LegStep(progress.legIndex, it) }?.takeIf { ahead == null }
        val since = cornerAcross?.takeIf { it.first == across }?.second ?: nowEpochMillis
        cornerAcross = across?.let { it to since }
        return ahead ?: across?.stepIndex?.takeIf { nowEpochMillis - since >= CROSSED_MILLIS } ?: index
    }

    /**
     * The last step after [currentIndex] whose turn lies well behind the user on the route, once
     * that has held for a few seconds. After a gap in the positions or a short cut no position came
     * near the turn, and being on the route again the user would be told that turn for ever.
     * Beside the route it takes as long as giving the route up further away, because there it can
     * also be the satellites; in between no new route is asked for, so the old turn would stay.
     */
    private fun passedStepIndex(leg: TourLeg, currentIndex: Int, nowEpochMillis: Long): Int? {
        val place = believedPosition()?.takeIf { plan.mode != TravelMode.TRANSIT }
        val passed = place?.let {
            (currentIndex + 1..leg.steps.lastIndex).lastOrNull { step -> it.alongMeters - alongOfStep(step, leg) > STEP_ADVANCE_RADIUS_METERS }
        }
        val isBeside = place != null && place.offsetMeters > STEP_ADVANCE_RADIUS_METERS
        val confirmation = if (isBeside) OFF_ROUTE_CONFIRMATION_MILLIS else MISSED_TURN_CONFIRMATION_MILLIS
        val since = missedTurnSinceEpochMillis ?: nowEpochMillis
        val isSure = passed != null && nowEpochMillis - since >= confirmation
        missedTurnSinceEpochMillis = since.takeIf { passed != null && !isSure }
        return passed?.takeIf { isSure }
    }

    private fun complete(shown: ShownFix?): NavigationUpdate {
        progress = progress.copy(state = NavigationState.COMPLETED)
        return snapshot(shown)
    }

    /** [shown] is the fix this update puts on the map; without one the position stays where it was. */
    private fun snapshot(shown: ShownFix? = null, requestReroute: Boolean = false, hasBoarded: Boolean = false): NavigationUpdate {
        val leg = currentLeg()
        val onRide = rideSight?.takeIf { it.legIndex == progress.legIndex }?.position
        val onRoute = onRide ?: routePosition()
        // So rough a position never tells that the last station is any closer than the size of one.
        val rideLeft = onRide?.let { it.leftMeters.coerceAtLeast(minOf(STATION_RADIUS_METERS, it.lengthMeters)) }
        val legLeft = rideLeft ?: leg?.let { legMetersLeft(it, onRoute) } ?: 0.0
        val remaining = legLeft + plan.legs.drop(progress.legIndex + 1).sumOf(TourLeg::distanceMeters)
        val candidate = leg?.let { guidanceFor(it, onRoute) }
        // A projected position can jump ahead of a turn before the missed-turn timer confirms it.
        // Keep the step for a possible return fix, but never point back farther than this leg has left.
        val confirmingPosition = candidate != null && (requestReroute || progress.offRouteSinceEpochMillis != null ||
            candidate.distanceMeters?.let { it > legLeft + 0.5 } == true)
        val guidance = candidate.takeUnless { confirmingPosition }
        val told = stepTold()
        val nearMark = if (isNearTurn(guidance, told)) NEAR_TURN_MARK else ""
        return NavigationUpdate(
            progress = progress,
            currentLocation = shown?.coordinate,
            currentLocationAccuracyMeters = shown?.accuracyMeters,
            isLocationStale = shownFreshness.isStale,
            isLocationLost = freshness.isStale,
            target = leg?.to,
            targetPointId = leg?.destinationPointId,
            remainingDistanceMeters = remaining,
            instruction = if (confirmingPosition) "" else guidance?.spoken()
                ?: leg?.steps?.getOrNull(progress.stepIndex)?.instruction.orEmpty(),
            confirmingPosition = confirmingPosition,
            requestReroute = requestReroute,
            announcementKey = "${progress.state}:${progress.legIndex}:$told$nearMark",
            guidance = guidance,
            routePosition = onRoute,
            hasOldTimes = hasOldTimes,
            isOnEarlierRide = isOnEarlierRide(),
            boarding = boarding(),
            hasBoarded = hasBoarded,
        )
    }

    /**
     * Whether the turn that [guidance] tells with the step at [stepIndex] was close by at any time.
     * Someone waiting at the lights wavers around that distance, and hears of the turn once all the
     * same. Near the place itself there is no turn left, and the one made last is not told again.
     */
    private fun isNearTurn(guidance: Guidance?, stepIndex: Int): Boolean {
        guidance ?: return false
        val turn = LegStep(progress.legIndex, stepIndex)
        val metersToTurn = guidance.distanceMeters.takeIf { guidance.isInstructionAhead }
        if (metersToTurn != null && metersToTurn <= plan.mode.preannounceMeters()) nearTurn = turn
        return nearTurn == turn
    }

    /** How far the end of [leg] still is along the route; beside the route never less than straight there. */
    private fun legMetersLeft(leg: TourLeg, onRoute: RoutePosition?): Double {
        val location = lastPreciseLocation
        if (onRoute == null || location == null) return leg.distanceMeters
        return max(onRoute.leftMeters, TourOptimizer.haversineMeters(location, leg.to))
    }

    /**
     * The turn ahead on a road leg. Google names a step by the maneuver at its start, so the next
     * step tells the turn ahead, and on the last step the user is already making its turn; AMap and
     * Baidu name a step by the maneuver at its end, so the current step tells the turn ahead. The
     * maneuver's normalized words or turn kind are used; the address road is not searched for it.
     * After the last turn the place itself is what is ahead. Transit legs are followed by stop,
     * not by turn.
     */
    private fun guidanceFor(leg: TourLeg, onRoute: RoutePosition?): Guidance? {
        if (plan.mode == TravelMode.TRANSIT || progress.state != NavigationState.NAVIGATING) return null
        val index = toldStepIndex(leg, onRoute)
        val current = leg.steps.getOrNull(index) ?: return null
        val next = leg.steps.getOrNull(index + 1)
        val namesItsEnd = when (leg.provider) {
            MapProvider.GOOGLE -> false
            MapProvider.AMAP, MapProvider.BAIDU, MapProvider.TRANSITOUS -> true
        }
        val told = if (namesItsEnd || next == null) current else next
        // What AMap says of its last step is that the place is reached, whatever words it uses.
        val isLastTurn = index + 1 == leg.steps.lastIndex
        val after = leg.steps.getOrNull(index + if (namesItsEnd) 1 else 2)
        return Guidance(
            turn = if (next == null) TurnKind.ARRIVE else told.turn,
            instruction = told.instruction,
            distanceMeters = metersUntil(index + 1, leg, onRoute),
            then = when {
                next == null -> null
                isLastTurn -> TurnKind.ARRIVE
                else -> after?.turn
            },
            // Google's last step is about a turn already being made, so no distance belongs to it. That
            // much is only known with a position: a step under way may have begun before its turn.
            isInstructionAhead = namesItsEnd || next != null || onRoute == null && index > 0,
            wayMeters = told.distanceMeters.takeIf { namesItsEnd },
        )
    }

    /**
     * The step whose turn the user is told. A step counts as begun some way before its turn, and
     * until the turn is made the user still has to see it, so the one before is told for as long
     * as the turn lies ahead. Once made, a turn is not told again when the position wavers. Without a
     * position nobody knows whether it is made, as when guidance takes in a change just before a turn.
     */
    private fun toldStepIndex(leg: TourLeg, onRoute: RoutePosition?): Int {
        fun isAhead(step: Int): Boolean = onRoute != null && leg.steps.getOrNull(step)?.coordinate != null &&
            alongOfStep(step, leg) - onRoute.alongMeters > TURN_MADE_METERS

        val told = toldStep?.takeIf { it.legIndex == progress.legIndex }?.stepIndex ?: 0
        var index = progress.stepIndex
        while (index > told && isAhead(index)) index -= 1
        if (onRoute != null) toldStep = LegStep(progress.legIndex, index)
        return index
    }

    /** The step told last; where no turns are told, as on the walks of a transit trip, the one under way. */
    private fun stepTold(): Int = toldStep?.takeIf { it.legIndex == progress.legIndex }?.stepIndex ?: progress.stepIndex

    /** How far the start of the step at [index], or the end of the leg after the last one, still is along the route. */
    private fun metersUntil(index: Int, leg: TourLeg, onRoute: RoutePosition?): Double? {
        val location = lastPreciseLocation ?: return null
        val straight = TourOptimizer.haversineMeters(location, leg.steps.getOrNull(index)?.coordinate ?: leg.to)
        if (onRoute == null) return straight
        return max(straight, alongOfStep(index, leg) - onRoute.alongMeters)
    }

    /** Where on the line the step at [index] starts; the end of the line after the last step, or without a place. */
    private fun alongOfStep(index: Int, leg: TourLeg): Double =
        stepStarts.getOrPut(progress.legIndex) { lineOf(progress.legIndex).startsOfSteps(leg.steps) }.getOrNull(index)
            ?: lineOf(progress.legIndex).lengthMeters

    /** A fix exact enough to be put on the map, with how exact it is. */
    private data class ShownFix(val coordinate: GeoPoint, val accuracyMeters: Double)
    private data class LegPlace(val legIndex: Int, val alongMeters: Double, val furthestMeters: Double, val seen: TimedLocation)
    private data class Approach(val legIndex: Int, val closestMeters: Double)
    private data class WatchedRide(val legIndex: Int, val watch: StationWatch)
    private data class LegStep(val legIndex: Int, val stepIndex: Int)

    companion object {
        const val ARRIVAL_RADIUS_METERS = 35.0

        /** A station is large and GPS only returns at its exit. */
        const val STATION_RADIUS_METERS = 150.0
        const val STEP_ADVANCE_RADIUS_METERS = 30.0

        /** As far beside a walk, or from where it leads to, somebody is still taken to be on it. */
        const val BESIDE_WALK_METERS = 60.0

        /** On the way to a station nobody gets so much further away from it. */
        const val LEFT_STATION_METERS = 300.0

        /** As close to a turn as a position can tell that it is being made. */
        const val TURN_MADE_METERS = 10.0
        const val MISSED_TURN_CONFIRMATION_MILLIS = 5_000L

        /** How long, and by how much of what the position can be off, a corner is nearer for whoever has crossed over to it. */
        const val CROSSED_MILLIS = 3_000L
        const val CROSSED_ACCURACY_SHARE = 0.75

        /** Whoever was seen riding so shortly ago comes by a place. A bus stop can be right beside it, so not much longer. */
        const val COMING_BY_MILLIS = 10_000L

        /** A ride stands at a stop or at the lights for so long and is still on its way. */
        const val STILL_RIDING_MILLIS = 2 * 60_000L
        const val OFF_ROUTE_CONFIRMATION_MILLIS = 15_000L
        const val REROUTE_COOLDOWN_MILLIS = 60_000L
        const val START_GIVEN_UP_AFTER_MILLIS = 5 * 60_000L
    }
}
