package cn.anitabi.navigator.data.network.baidu

import cn.anitabi.navigator.core.geo.BaiduMeters
import cn.anitabi.navigator.data.network.web.MapFailure
import cn.anitabi.navigator.data.network.web.changed
import cn.anitabi.navigator.data.network.web.text
import kotlin.math.abs
import kotlinx.serialization.json.JsonElement

internal const val MAX_POINTS = 50_000
private const val DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
private const val WRAP = 1 shl 23
private const val MAX_ENCODED = 4_000_000

internal fun compressedPoint(value: JsonElement?): BaiduMeters? = optional {
    val point = compressed(value.text() ?: changed()).first()
    point.takeUnless { it.x == 0.0 && it.y == 0.0 }
}

internal inline fun <T> optional(block: () -> T): T? = try {
    block()
} catch (failure: MapFailure) {
    if (failure.kind != MapFailure.Kind.CHANGED) throw failure
    null
} catch (_: IllegalArgumentException) {
    null
}

/** Decode the place marker, ignoring the remaining points. */
private fun compressed(value: String): List<BaiduMeters> {
    if (value.length !in 1..MAX_ENCODED) changed()
    val points = ArrayList<BaiduMeters>()
    for (part in value.splitToSequence('|')) {
        if (part.isEmpty()) continue
        if (part[0] !in ".-*") changed()
        var at = 1
        fun read(size: Int): Long {
            if (at + size > part.length) changed()
            var result = 0L
            repeat(size) { position ->
                val digit = DIGITS.indexOf(part[at++])
                if (digit < 0) changed()
                result = result or (digit.toLong() shl (position * 6))
            }
            return result
        }
        fun relative(): Long = read(4).let { if (it > WRAP) WRAP - it else it }
        var x = 0L
        var y = 0L
        var anchored = false
        while (at < part.length) {
            when (part[at]) {
                '=' -> {
                    at++
                    x = read(6)
                    y = read(6)
                    anchored = true
                }
                ';' -> {
                    at++
                    anchored = false
                    continue
                }
                else -> {
                    if (!anchored) changed()
                    x += relative()
                    y += relative()
                }
            }
            if (points.size >= MAX_POINTS) changed()
            points.add(BaiduMeters(x / 100.0, y / 100.0))
        }
    }
    if (points.isEmpty()) changed()
    return points
}
