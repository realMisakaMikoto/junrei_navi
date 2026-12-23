package cn.anitabi.navigator.ui.map

import androidx.compose.runtime.withFrameMillis

/**
 * The closest a map goes to frame several places, in MapLibre zoom levels: a street with its
 * houses. Places a few metres apart would otherwise fill the screen with one doorstep.
 */
internal const val MAX_FRAME_ZOOM = 16.0

/**
 * A new map stays hidden until it is where it should be, but no longer than this: a card may never
 * come to rest, and places may never load. It is counted in [drawn time][waitForDrawnTime].
 */
internal const val MAP_WAIT_MILLIS = 1_000L

/** A frame that took longer was held up by something, and the card with it. */
private const val LONGEST_FRAME_MILLIS = 50L

/**
 * Waits until the screen has drawn for [millis]. The card moves with the frames, and there are none
 * while the app is in the background and hardly any while the main thread makes a map. By the clock
 * the wait would be over before the card has moved at all.
 */
internal suspend fun waitForDrawnTime(millis: Long) {
    var left = millis
    var last = withFrameMillis { it }
    while (left > 0) {
        val now = withFrameMillis { it }
        left -= (now - last).coerceAtMost(LONGEST_FRAME_MILLIS)
        last = now
    }
}
