package cn.anitabi.navigator.navigation

import android.content.Context
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.DirectionReading
import cn.anitabi.navigator.core.navigation.DirectionWatch
import cn.anitabi.navigator.core.navigation.NavigationUpdate
import cn.anitabi.navigator.core.navigation.RideCheckpoint
import cn.anitabi.navigator.core.navigation.RideReading
import cn.anitabi.navigator.core.navigation.RideTracker

/** No locations, station names or timetables are stored here. */
private fun activeRideTracker(context: Context): RideTracker {
    val memory = context.getSharedPreferences("active-ride", Context.MODE_PRIVATE)
    return RideTracker(
        restore = {
            memory.getString("id", null)?.let {
                RideCheckpoint(it, memory.getInt("index", 0), memory.getInt("remaining", 3))
            }
        },
        save = { record ->
            val edit = memory.edit()
            if (record == null) edit.clear()
            else edit.putString("id", record.key).putInt("index", record.lastStop)
                .putInt("remaining", record.fewestAnnounced)
            edit.apply()
        },
    )
}

internal class TripFeedback(private val rides: RideTracker) {
    constructor(context: Context) : this(activeRideTracker(context))
    private val directions = DirectionWatch()

    fun confirm(key: String, ordinal: Int) = rides.confirm(key, ordinal)

    fun reset(clearRide: Boolean = false) {
        directions.reset()
        if (clearRide) rides.clear()
    }

    fun read(plan: TourPlan, update: NavigationUpdate, now: Long): TripPrompt {
        val ride = rides.update(plan, update, now)
        val turn = directions.update(plan, update)
        val regular = navigationSentence(plan, update)
        val gates = plan.walkGates(update.progress.legIndex)
        val guided = when {
            ride?.position?.onBoard == true -> regular.copy(shown = ride.position.label)
            turn != null -> NavigationSentence(turn.guidance.spoken(), spoken =
                regular.spoken?.takeIf { turn.cue == null && gates.isNotEmpty() && update.progress.stepIndex == 0 })
            directions.controls(plan, update) && !regular.isNews -> regular.copy(spoken = null)
            else -> regular
        }
        return TripPrompt(guided, ride, turn)
    }
}

internal data class TripPrompt(
    val sentence: NavigationSentence,
    val ride: RideReading?,
    val change: DirectionReading?,
) {
    fun deliver(voice: NavigationVoice, plan: TourPlan, update: NavigationUpdate) {
        val cue = change?.cue
        val remaining = ride?.alert
        when {
            remaining != null -> {
                val stop = plan.legs[ride.position.legIndex].transit?.arrivalStop
                val estimate = if (ride.position.estimated) "按时刻表预计，" else ""
                val words = if (remaining == 2) {
                    stop?.let { "还有两站到$it" } ?: "还有两站下车"
                } else {
                    stop?.let { "下一站是$it，请准备下车" } ?: "下一站请准备下车"
                }
                voice.tell(estimate + words, if (remaining == 2) Pulse.TWO_STOPS else Pulse.NEXT_STOP)
            }
            cue != null -> voice.speak(cue.spoken, cue.id, isNews = true, pulse = if (cue.immediate) Pulse.TURN else Pulse.SHORT)
            ride?.position?.onBoard == true -> voice.speak(null, update.announcementKey)
            else -> voice.speak(sentence.spoken, update.announcementKey, sentence.isNews)
        }
    }
}
