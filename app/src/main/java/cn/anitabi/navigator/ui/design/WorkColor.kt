package cn.anitabi.navigator.ui.design

import androidx.compose.ui.graphics.Color
import cn.anitabi.navigator.ui.discovery.subjectColor
import kotlin.math.pow

/**
 * Resolves the color a work is drawn in: its own theme color when present,
 * otherwise the stable fallback palette from [subjectColor]. The result is
 * nudged darker (light theme) or lighter (dark theme) until it reaches
 * [MIN_CONTRAST] against the card surface, so dots, borders and tints stay visible.
 */
object WorkColors {
    const val MIN_CONTRAST = 3.0
    private const val STEP = 0.08
    private const val MAX_STEPS = 12

    fun resolveArgb(color: String?, id: Long, dark: Boolean): Int {
        return legible(subjectColor(color, id), dark)
    }

    /** [argb] nudged as described above; also for what is drawn on the map, whose ground is close to the card's. */
    fun legible(argb: Int, dark: Boolean): Int {
        val surface = if (dark) DARK_SURFACE else LIGHT_SURFACE
        val target = if (dark) WHITE else BLACK
        var current = argb
        repeat(MAX_STEPS) {
            if (contrast(current, surface) >= MIN_CONTRAST) return current
            current = blend(current, target, STEP * (it + 1))
        }
        return current
    }

    fun resolve(color: String?, id: Long, dark: Boolean): Color = Color(resolveArgb(color, id, dark))

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    fun luminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = channel((argb shr 16) and 0xff)
        val g = channel((argb shr 8) and 0xff)
        val b = channel(argb and 0xff)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun blend(from: Int, to: Int, amount: Double): Int {
        val t = amount.coerceIn(0.0, 1.0)
        fun mix(shift: Int): Int {
            val a = (from shr shift) and 0xff
            val b = (to shr shift) and 0xff
            return (a + (b - a) * t).toInt().coerceIn(0, 255)
        }
        return (0xff shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private const val LIGHT_SURFACE = 0xFFFFFFFF.toInt()
    private const val DARK_SURFACE = 0xFF1E1E20.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val BLACK = 0xFF000000.toInt()
}
