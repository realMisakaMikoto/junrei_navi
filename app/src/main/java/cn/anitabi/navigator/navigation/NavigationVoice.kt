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

    /** A turn that has come close is told once more, unless that would be the same words again. */
    fun isDue(key: String, isOn: Boolean, text: String? = null): Boolean {
        if (!isOn || key == lastKey) return false
        val isSameHint = lastKey == null || key == lastKey + NEAR_TURN_MARK
        val isRepeated = isSameHint && text != null && text == lastText
        lastKey = key
        lastText = text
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
}

/** Reads navigation hints aloud, each one once, as long as [isOn] says the user wants to hear them. */
internal class NavigationVoice(
    private val speech: Speech,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    private val isOn: () -> Boolean,
) {
    private val hints = SpokenHints()
    private var lastSpokenAtMillis = 0L
    private var lastNewsAtMillis: Long? = null

    /**
     * Says [text], or nothing when that is null. [isNews] marks what has happened, as an arrival:
     * it is heard to the end, and what is due a second later waits for it. A direction does not
     * wait and is not waited for, because the newer one is the one to follow.
     */
    fun speak(text: String?, key: String, isNews: Boolean = false) {
        if (!speech.isReady) return
        val isWanted = isOn()
        if (!isWanted && speech.isSpeaking) speech.stop()
        if (text == null || !hints.isDue(key, isWanted, text)) return
        val now = clock()
        val isTellingNews = lastNewsAtMillis?.let { now - it < NEWS_MILLIS } == true && speech.isSpeaking
        speech.say(text, id = "navigation-$key", afterwards = isTellingNews)
        lastSpokenAtMillis = now
        if (isNews) lastNewsAtMillis = now
    }

    /** Tells everything from the beginning: a trip starts, or it goes on by another road. */
    fun startOver() = hints.forget()

    /** The trip goes on by a new timetable, which often begins with the same ride at another time. */
    fun takeNewTimetable() = hints.forgetKey()

    /** Waits until the sentence that was just given is heard, but not for ever. */
    suspend fun letFinish() {
        if (hints.lastKey == null) return
        // The phone needs a moment before it counts as speaking.
        delay(lastSpokenAtMillis + SHORTEST_SENTENCE_MILLIS - clock())
        while (speech.isSpeaking && clock() - lastSpokenAtMillis < LONGEST_SENTENCE_MILLIS) delay(CHECK_MILLIS)
    }

    fun close() = speech.close()

    private companion object {
        /** After this long the news is over, or something else is being said. */
        const val NEWS_MILLIS = 5_000L
        const val SHORTEST_SENTENCE_MILLIS = 2_000L

        /** Long enough for an arrival at a place with a long name and the end of the trip after it. */
        const val LONGEST_SENTENCE_MILLIS = 8_000L
        const val CHECK_MILLIS = 200L
    }
}
