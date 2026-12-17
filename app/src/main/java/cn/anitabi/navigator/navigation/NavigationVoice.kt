package cn.anitabi.navigator.navigation

import android.content.Context
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import java.util.Locale
import kotlinx.coroutines.delay

/** Reads navigation hints aloud, each one once. */
internal class NavigationVoice(context: Context) {
    private var isReady = false
    private var lastSpokenKey: String? = null
    private var lastSpokenAtMillis = 0L
    private val engine: TextToSpeech = TextToSpeech(context, ::onInit)

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val result = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
        isReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
    }

    fun speak(text: String, key: String) {
        if (!isReady || key == lastSpokenKey) return
        lastSpokenKey = key
        lastSpokenAtMillis = SystemClock.elapsedRealtime()
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "navigation-$key")
    }

    /** Waits long enough for a hint that was just spoken. */
    suspend fun letFinish() {
        if (lastSpokenKey != null) delay(lastSpokenAtMillis + HINT_MILLIS - SystemClock.elapsedRealtime())
    }

    fun close() {
        engine.stop()
        engine.shutdown()
    }

    private companion object {
        const val HINT_MILLIS = 2_000L
    }
}
