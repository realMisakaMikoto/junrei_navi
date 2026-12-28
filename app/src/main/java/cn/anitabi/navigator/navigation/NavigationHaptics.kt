package cn.anitabi.navigator.navigation

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** The initial silence is zero. Every sequence finishes, including the one-stop warning. */
internal enum class Pulse(val pattern: LongArray) {
    SHORT(longArrayOf(0, 110)),
    TURN(longArrayOf(0, 420)),
    TWO_STOPS(longArrayOf(0, 140, 140, 140)),
    NEXT_STOP(longArrayOf(0, 440, 190, 440, 190, 440)),
}

internal class NavigationHaptics(context: Context) {
    @Suppress("DEPRECATION")
    private val vibrator = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else context.getSystemService(Vibrator::class.java)
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    @Suppress("DEPRECATION")
    fun play(pulse: Pulse) {
        runCatching {
            val motor = vibrator?.takeIf { it.hasVibrator() } ?: return
            motor.vibrate(VibrationEffect.createWaveform(pulse.pattern, -1), attributes)
        }
    }

    fun stop() { runCatching { vibrator?.cancel() } }
}
