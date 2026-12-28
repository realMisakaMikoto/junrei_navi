package cn.anitabi.navigator.core.navigation

import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitLegDetails

/** Ordinals are calls of this vehicle, including the boarding stop at zero. */
data class RideProgress(
    val legIndex: Int,
    val stop: Int,
    val total: Int?,
    val onBoard: Boolean,
    val fraction: Float = 0f,
    val estimated: Boolean = false,
    val locating: Boolean = false,
    val lastName: String? = null,
    val nextName: String? = null,
) {
    val remaining: Int? get() = total?.minus(stop)?.takeIf { onBoard && !locating && it >= 0 }
    fun heading(): String {
        if (!onBoard) return lastName?.let { "候车 · $it" } ?: "候车中"
        if (locating) return lastName?.let { "定位中 · 已过$it" } ?: "正在定位"
        val name = when {
            fraction == 0f && lastName != null -> "当前站 $lastName"
            nextName != null -> "下一站 $nextName"
            else -> "乘车中"
        }
        return if (estimated) "预计 · $name" else name
    }
    val spokenPosition: String get() {
        if (!onBoard || locating || fraction == 0f || lastName == null || nextName == null) return label
        return label.replace("$lastName → $nextName", "已过$lastName，下一站$nextName")
    }
    val label: String get() {
        if (!onBoard) return "候车中"
        val position = when {
            locating -> lastName?.let { "定位中 · 上次确认在$it" } ?: "暂时无法确认站数，请留意车内报站"
            fraction == 0f && lastName != null -> "当前站 $lastName"
            lastName != null && nextName != null -> "$lastName → $nextName"
            nextName != null -> "下一站 $nextName"
            else -> "乘车中"
        }
        return listOfNotNull("按时刻表预计".takeIf { estimated }, position,
            remaining?.let { if (it == 0) "请下车" else "还剩 $it 站" }).joinToString(" · ")
    }
}

internal data class RideCheckpoint(val key: String, val lastStop: Int, val fewestAnnounced: Int = 3)
internal data class RideReading(val position: RideProgress, val alert: Int? = null, val key: String)

internal val TransitLegDetails.calls: Int?
    get() = stopCount?.takeIf { it in 1..1000 }
        ?: intermediateStops.takeIf { it.isNotEmpty() }?.let { it.size + 1 }

/**
 * Tracks just the active ride. Station order is never inferred from spacing, a vehicle
 * forecast or a line name. A schedule is useful only after boarding is confirmed.
 */
internal class RideTracker(
    private val restore: () -> RideCheckpoint? = { null },
    private val save: (RideCheckpoint?) -> Unit = {},
) {
    private var key = ""
    private var leg: TourLeg? = null
    private var anchors: List<Double>? = null
    private var checkpoint: RideCheckpoint? = null
    private var previous: RideProgress? = null
    private var correction: Int? = null
    private var lastFixAt = 0L

    fun confirm(key: String, ordinal: Int): Boolean {
        if (key.isEmpty() || key != this.key || previous == null || ordinal !in 0 until (leg?.transit?.calls ?: 1)) return false
        correction = ordinal
        return true
    }

    fun clear() {
        if (checkpoint != null || restore() != null) save(null)
        leg = null
        key = ""
        checkpoint = null
        previous = null
        correction = null
    }

    fun update(plan: TourPlan, update: NavigationUpdate, now: Long): RideReading? {
        val progress = update.progress
        val index = progress.legIndex
        val active = plan.legs.getOrNull(index)
        val ride = active?.transit
        if (active == null || ride == null || ride.cancelled || progress.state != NavigationState.NAVIGATING) {
            if (progress.state == NavigationState.COMPLETED || progress.state == NavigationState.ENDED) clear()
            previous = null
            correction = null
            return null
        }
        if (progress.isPaused) return null
        val total = ride.calls
        if (leg !== active || previous?.legIndex != index) {
            val newKey = rideKey(plan, index, ride)
            if (newKey != key) {
                key = newKey
                checkpoint = restore()?.takeIf { it.key == key }
                previous = null
                correction = null
                lastFixAt = 0
            }
            leg = active
            anchors = total?.let { active.stopOffsets(ride, it) }
        }
        fun nameAt(i: Int) = when {
            i == 0 -> ride.departureStop
            i == total -> ride.arrivalStop
            ride.intermediateStops.size + 1 == total -> ride.intermediateStops.getOrNull(i - 1)?.name
            else -> null
        }
        fun position(stop: Int, fraction: Float = 0f, estimated: Boolean = false, locating: Boolean = false) =
            RideProgress(index, stop, total, true, fraction, estimated, locating, nameAt(stop), nameAt(stop + 1))

        val manual = correction.also { correction = null }
        val last = checkpoint
        val aboard = manual != null || last != null || update.hasBoarded || update.boarding == Boarding.ABOARD
        if (!aboard) {
            val waiting = RideProgress(index, 0, total, false, lastName = ride.departureStop)
            previous = waiting
            return RideReading(waiting, key = key)
        }
        val exact = update.routePosition?.takeIf {
            update.currentLocation != null && !update.isLocationLost && !update.isLocationStale &&
                (update.currentLocationAccuracyMeters ?: Double.MAX_VALUE) <= PRECISE_FIX_ACCURACY_METERS &&
                it.offsetMeters <= 65.0
        }
        val stops = anchors
        val at = when {
            manual != null -> {
                lastFixAt = now
                position(manual)
            }
            total == null -> position(last?.lastStop ?: 0, locating = true)
            exact != null && stops != null -> {
                lastFixAt = now
                val along = exact.alongMeters
                val ordinal = stops.indexOfLast { it <= along }.coerceIn(0, total - 1)
                val from = stops[ordinal]
                val length = stops[ordinal + 1] - from
                val near = minOf(22.0, length * 0.12)
                val measured = when {
                    stops[ordinal + 1] - along <= near -> position(ordinal + 1)
                    along - from <= near -> position(ordinal)
                    else -> position(ordinal, ((along - from) / length).toFloat().coerceIn(0.02f, 0.98f))
                }
                if (last != null && measured.stop < last.lastStop && previous?.estimated != true) {
                    previous?.takeIf { it.onBoard } ?: position(last.lastStop, locating = true)
                } else measured
            }
            previous?.onBoard == true && !previous!!.locating && !previous!!.estimated && !update.isLocationLost && !update.isLocationStale &&
                now - lastFixAt in 0..LOCATION_STALE_AFTER_MILLIS -> previous!!.copy(legIndex = index)
            else -> {
                val clock = if (update.hasOldTimes || update.isOnEarlierRide) null else ride.byClock(now, total)
                when {
                    clock != null && clock.first >= (last?.lastStop ?: 0) -> position(clock.first, clock.second, estimated = true)
                    last == null && (update.hasBoarded || update.boarding == Boarding.ABOARD) -> {
                        lastFixAt = now
                        // Boarding confirms the beginning. Do not invent a halfway point in a tunnel.
                        position(0, locating = total > 2 && stops == null)
                    }
                    else -> position(last?.lastStop ?: 0, locating = true)
                }
            }
        }
        val before = last?.fewestAnnounced ?: 3
        val announce = at.remaining?.takeIf { it in 1 until before }
        val record = RideCheckpoint(key, at.stop, if (at.remaining == 0) 0 else announce ?: before)
        if (record != checkpoint) {
            checkpoint = record
            save(record)
        }
        previous = at
        return RideReading(at, announce, key)
    }
}

/** Match repeated station names by trip, ordered ride and scheduled departure, not the predicted ETA. */
private fun rideKey(plan: TourPlan, index: Int, ride: TransitLegDetails): String {
    val destination = plan.legs.drop(index).firstNotNullOfOrNull { it.destinationPointId }
    val sequence = plan.legs.drop(index).takeWhile { it.destinationPointId == null }.count { it.transit != null }
    val info = listOf(plan.id, destination, sequence, ride.line, ride.direction, ride.departureStop, ride.arrivalStop,
        ride.scheduledDepartureTime ?: ride.departureTime?.takeUnless { ride.realtime }, ride.calls)
    return java.security.MessageDigest.getInstance("SHA-256")
        .digest(info.joinToString("|").toByteArray()).take(16).joinToString("") { "%02x".format(it) }
}

private fun TourLeg.stopOffsets(ride: TransitLegDetails, total: Int): List<Double>? {
    if (ride.intermediateStops.size != total - 1 || geometry.size < 2) return null
    val line = routeLine()
    val offsets = mutableListOf(0.0)
    for (stop in ride.intermediateStops) {
        val point = stop.coordinate ?: return null
        val position = line.firstPassage(point, offsets.last() + 12) ?: return null
        if (position.offsetMeters > 120.0) return null
        offsets.add(position.alongMeters)
    }
    return (offsets + line.lengthMeters).takeIf { line.lengthMeters - offsets.last() > 12 }
}

private fun TransitLegDetails.byClock(now: Long, total: Int): Pair<Int, Float>? {
    if (isExample || intermediateStops.size != total - 1) return null
    var departure = departureTime?.let(::timetableMillisOrNull) ?: return null
    val end = arrivalTime?.let(::timetableMillisOrNull) ?: return null
    if (now !in departure until end) return null
    var result: Pair<Int, Float>? = null
    for (i in 0 until total) {
        val next = intermediateStops.getOrNull(i)
        val arrival = if (next == null) end else
            (next.arrivalTime ?: next.departureTime)?.let(::timetableMillisOrNull) ?: return null
        if (arrival <= departure || arrival > end) return null
        val onward = next?.departureTime?.let(::timetableMillisOrNull) ?: arrival
        if (onward < arrival || onward > end) return null
        if (now in departure until arrival) result =
            i to ((now - departure).toFloat() / (arrival - departure)).coerceIn(0f, .98f)
        if (now in arrival until onward) result = (i + 1) to 0f
        departure = onward
    }
    return result
}
