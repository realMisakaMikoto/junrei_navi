package cn.anitabi.navigator.navigation

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** What reads a sentence aloud. */
internal interface Speech {
    /** False until there is a voice for Chinese, which a phone may never have. */
    val isReady: Boolean
    val isSpeaking: Boolean

    /** Says [text] at once in place of what is being said, or [afterwards], when that has ended. */
    fun say(text: String, id: String, afterwards: Boolean)
    fun stop()
    fun close()
}

/** The phone's own text to speech. */
internal class PhoneSpeech(context: Context) : Speech {
    override var isReady = false
        private set
    private val engine: TextToSpeech = TextToSpeech(context, ::onInit)

    override val isSpeaking: Boolean get() = engine.isSpeaking

    private fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val result = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
        isReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
    }

    override fun say(text: String, id: String, afterwards: Boolean) {
        engine.speak(text, if (afterwards) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, id)
    }

    override fun stop() {
        engine.stop()
    }

    override fun close() {
        engine.stop()
        engine.shutdown()
    }
}
