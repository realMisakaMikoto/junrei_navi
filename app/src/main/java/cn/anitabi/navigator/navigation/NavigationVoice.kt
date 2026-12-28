package cn.anitabi.navigator.navigation

import android.os.SystemClock
import cn.anitabi.navigator.core.navigation.NEAR_TURN_MARK
import kotlinx.coroutines.delay

/**
 * Which hint is due: each one once. While the voice is off nothing is due and nothing counts as
 * said, so switching it on again says at once what is ahead.
 */
internal class SpokenHints {
    var lastKey: String? = null
        private set
    private var lastText: String? = null
    private var lastSaidAtMillis = 0L

    /** A turn that has come close is told once more, unless the very same words have only just been said. */
    fun isDue(key: String, isOn: Boolean, nowMillis: Long, text: String? = null): Boolean {
        if (!isOn || key == lastKey) return false
        val hasJustComeClose = key == lastKey + NEAR_TURN_MARK && nowMillis - lastSaidAtMillis < JUST_SAID_MILLIS
        val isRepeated = (lastKey == null || hasJustComeClose) && text != null && text == lastText
        lastKey = key
        lastText = text
        if (!isRepeated) lastSaidAtMillis = nowMillis
        return !isRepeated
    }

    /** Everything is due again. */
    fun forget() {
        forgetKey()
        lastText = null
    }

    /** The hints are counted anew. One with the very words that were said last is still no news. */
    fun forgetKey() {
        lastKey = null
    }

    private companion object {
        const val JUST_SAID_MILLIS = 30_000L
    }
}

/** Reads navigation hints aloud, each one once, as long as [isOn] says the user wants to hear them. */
internal class NavigationVoice(
    private val speech: Speech,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val vibrate: (Pulse) -> Unit = {},
    private val stopPulse: () -> Unit = {},
    private val isOn: () -> Boolean,
) {
    private val hints = SpokenHints()
    private val pulses = SpokenHints()
    private var lastPrompt: Pair<String, Pulse>? = null
    private var lastSpokenAtMillis = 0L
    private var lastNewsAtMillis: Long? = null

    /**
     * Says [text], or nothing when that is null. [isNews] marks what has happened, as an arrival:
     * it is heard to the end, and what is due a second later waits for it. A direction does not
     * wait and is not waited for, because the newer one is the one to follow.
     */
    fun speak(text: String?, key: String, isNews: Boolean = false, pulse: Pulse = Pulse.SHORT) {
        val isWanted = isOn()
        if (!isWanted && speech.isSpeaking) speech.stop()
        val now = clock()
        if (text.isNullOrBlank()) return
        val shouldVibrate = pulses.isDue(key, true, now, text)
        if (shouldVibrate) lastPrompt = text to pulse
        if ((!speech.isReady && !speech.isStarting) || !hints.isDue(key, isWanted, now, text)) {
            if (shouldVibrate) vibrate(pulse)
            return
        }
        val isTellingNews = lastNewsAtMillis?.let { now - it < NEWS_MILLIS } == true && speech.isSpeaking
        speech.sayWithCue(text, id = "navigation-$key", afterwards = isTellingNews) {
            if (shouldVibrate) vibrate(pulse)
        }
        lastSpokenAtMillis = now
        if (isNews) lastNewsAtMillis = now
    }

    /** Tells news from outside, as that a train is late. The hints of the way go on where they were. */
    fun tell(news: String, pulse: Pulse = Pulse.SHORT) {
        lastPrompt = news to pulse
        if ((!speech.isReady && !speech.isStarting) || !isOn()) {
            vibrate(pulse)
            return
        }
        speech.sayWithCue(news, id = "navigation-news", afterwards = speech.isSpeaking) { vibrate(pulse) }
        lastSpokenAtMillis = clock()
        lastNewsAtMillis = lastSpokenAtMillis
    }

    /** Tells everything from the beginning: a trip starts, or it goes on by another road. */
    fun replay(fallback: String) {
        val prompt = lastPrompt
        if (prompt != null) tell(prompt.first, prompt.second) else if (fallback.isNotBlank()) tell(fallback)
    }

    fun cancelQueued() {
        speech.stop()
        stopPulse()
        lastPrompt = null
        lastNewsAtMillis = null
    }

    fun startOver() {
        cancelQueued()
        hints.forget()
        pulses.forget()
    }

    /** The trip goes on by a new timetable or to other places later on, and often with the same ride or street first. */
    fun takeNewPlan() {
        hints.forgetKey()
        pulses.forgetKey()
    }

    /** Waits until the sentence that was just given is heard, but not for ever. */
    suspend fun letFinish() {
        if (hints.lastKey == null) return
        // The phone needs a moment before it counts as speaking.
        delay(lastSpokenAtMillis + SHORTEST_SENTENCE_MILLIS - clock())
        while (speech.isSpeaking && clock() - lastSpokenAtMillis < LONGEST_SENTENCE_MILLIS) delay(CHECK_MILLIS)
    }

    fun close() {
        stopPulse()
        speech.close()
    }

    private companion object {
        /** After this long the news is over, or something else is being said. */
        const val NEWS_MILLIS = 5_000L
        const val SHORTEST_SENTENCE_MILLIS = 2_000L

        /** Long enough for an arrival at a place with a long name and the end of the trip after it. */
        const val LONGEST_SENTENCE_MILLIS = 8_000L
        const val CHECK_MILLIS = 200L
    }
}
