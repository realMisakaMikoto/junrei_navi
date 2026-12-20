package cn.anitabi.navigator.navigation

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Which hint is due: each one once. While the voice is off nothing is due and nothing counts as
 * said, so switching it on again says at once what is ahead.
 */
internal class SpokenHints {
    var lastKey: String? = null
        private set

    fun isDue(key: String, isOn: Boolean): Boolean {
        if (!isOn || key == lastKey) return false
        lastKey = key
        return true
    }

    fun forget() {
        lastKey = null
    }
}

/** Reads navigation hints aloud, each one once, as long as [isOn] says the user wants to hear them. */
internal class NavigationVoice(context: Context, private val isOn: () -> Boolean) {
    private val hints = SpokenHints()
    private var isReady = false
    private var lastSpokenAtMillis = 0L
    private val engine: TextToSpeech = TextToSpeech(context, ::onInit)

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val result = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
        isReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
    }

    fun speak(text: String, key: String) {
        if (!isReady) return
        val isWanted = isOn()
        if (!isWanted && engine.isSpeaking) engine.stop()
        if (!hints.isDue(key, isWanted)) return
        lastSpokenAtMillis = SystemClock.elapsedRealtime()
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "navigation-$key")
    }

    /** A trip that starts again is told from the beginning. */
    fun startOver() = hints.forget()

    /** Waits long enough for a hint that was just spoken. */
    suspend fun letFinish() {
        if (hints.lastKey != null) delay(lastSpokenAtMillis + HINT_MILLIS - SystemClock.elapsedRealtime())
    }

    fun close() {
        engine.stop()
        engine.shutdown()
    }

    private companion object {
        const val HINT_MILLIS = 2_000L
    }
}
