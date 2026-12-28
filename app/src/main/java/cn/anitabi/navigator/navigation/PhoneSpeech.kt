package cn.anitabi.navigator.navigation

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale

/** What reads a sentence aloud. */
internal interface Speech {
    /** False until there is a voice for Chinese, which a phone may never have. */
    val isReady: Boolean
    /** A one-off turn or station alert can arrive before the engine has connected. */
    val isStarting: Boolean get() = false
    val isSpeaking: Boolean

    /** Says [text] at once in place of what is being said, or [afterwards], when that has ended. */
    fun say(text: String, id: String, afterwards: Boolean)
    fun sayWithCue(text: String, id: String, afterwards: Boolean, onStart: () -> Unit) {
        onStart()
        say(text, id, afterwards)
    }
    fun stop()
    fun close()
}

/** Hold only the latest instruction during startup. A timeout still gives one tactile cue. */
internal class SpeechStartup {
    var starting = true
        private set
    private var queued: ((Boolean) -> Unit)? = null
    val hasPrompt get() = queued != null

    fun hold(prompt: (Boolean) -> Unit) { queued = prompt }
    fun cancel() { queued = null }
    fun finish(ready: Boolean) {
        starting = false
        val prompt = queued
        queued = null
        prompt?.invoke(ready)
    }
}

/** The phone's own text to speech. */
internal class PhoneSpeech(context: Context) : Speech {
    override var isReady = false
        private set
    private val pending = ConcurrentHashMap<String, () -> Unit>()
    private var serial = 0L
    private val main = Handler(Looper.getMainLooper())
    private val startup = SpeechStartup()
    private val timeout = Runnable { startup.finish(false) }
    private var closed = false
    override val isStarting get() = startup.starting
    private val engine: TextToSpeech = TextToSpeech(context) { status ->
        main.post { if (!closed) onInit(status) }
    }.apply {
        setAudioAttributes(android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
            .build())
        setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) { pending.remove(utteranceId)?.invoke() }
            override fun onDone(utteranceId: String) { pending.remove(utteranceId) }
            override fun onStop(utteranceId: String, interrupted: Boolean) { pending.remove(utteranceId) }
            @Deprecated("Called by some older voices")
            override fun onError(utteranceId: String) { pending.remove(utteranceId)?.invoke() }
        })
    }

    init { main.postDelayed(timeout, 1_500L) }

    override val isSpeaking: Boolean get() = startup.hasPrompt || engine.isSpeaking

    private fun onInit(status: Int) {
        main.removeCallbacks(timeout)
        isReady = status == TextToSpeech.SUCCESS && engine.setLanguage(Locale.SIMPLIFIED_CHINESE) >= TextToSpeech.LANG_AVAILABLE
        startup.finish(isReady)
    }

    override fun say(text: String, id: String, afterwards: Boolean) {
        sayWithCue(text, id, afterwards) {}
    }

    override fun sayWithCue(text: String, id: String, afterwards: Boolean, onStart: () -> Unit) {
        if (isStarting) {
            startup.hold { ready ->
                if (ready) sayWithCue(text, id, false, onStart) else onStart()
            }
            return
        }
        if (!afterwards) pending.clear()
        val token = id + "-" + serial++
        pending[token] = onStart
        val result = engine.speak(text, if (afterwards) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, token)
        if (result == TextToSpeech.ERROR) pending.remove(token)?.invoke()
    }

    override fun stop() {
        startup.cancel()
        pending.clear()
        engine.stop()
    }

    override fun close() {
        closed = true
        main.removeCallbacks(timeout)
        stop()
        engine.shutdown()
    }
}
