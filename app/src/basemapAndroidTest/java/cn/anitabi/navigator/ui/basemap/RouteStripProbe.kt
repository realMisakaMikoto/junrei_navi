package cn.anitabi.navigator.ui.basemap

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.PixelCopy
import android.view.View
import android.view.Window
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.discovery.map.discoveryUserLocationColor
import kotlin.math.abs
import kotlin.math.roundToInt

/** Read an eight-pixel strip through our northbound test line from the presented
 * window. Keep only counts. No screenshots, coordinates or image files. */
internal class RouteStripProbe(
    private val window: Window,
    private val view: View,
    private val expected: Int,
) : Choreographer.FrameCallback {
    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    var pending = false
        private set
    var hits = 0
        private set
    var misses = 0
        private set
    var errors = 0
        private set
    var noSurface = 0
        private set
    var firstLineAt = 0L
        private set
    var firstEnabledAt = 0L
        private set
    var solidStrips = 0
        private set
    var blackStrips = 0
        private set
    private var checking = false
    private var left = Int.MAX_VALUE
    private var right = -1
    val travel get() = if (right < 0) 0 else right - left
    var longestMiss = 0
        private set
    private var streak = 0

    fun start() {
        running = true
        Choreographer.getInstance().postFrameCallback(this)
    }

    fun beginDrag() {
        checking = true
        hits = 0
        misses = 0
        errors = 0
        noSurface = 0
        firstLineAt = 0L
        firstEnabledAt = 0L
        solidStrips = 0
        blackStrips = 0
        streak = 0
        longestMiss = 0
        left = Int.MAX_VALUE
        right = -1
    }

    fun stop() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        Choreographer.getInstance().postFrameCallback(this)
        if (firstEnabledAt == 0L && view.isEnabled && view.isShown) firstEnabledAt = SystemClock.elapsedRealtime()
        if (pending || !view.isAttachedToWindow || view.width <= 0 || view.height <= 0) return
        if (!view.isShown || view.windowVisibility != View.VISIBLE) {
            noSurface++
            return
        }
        val origin = IntArray(2).also(view::getLocationInWindow)
        val y = origin[1] + (view.height * .30f).toInt()
        val strip = Rect(origin[0] + view.width / 8, y, origin[0] + view.width * 7 / 8, y + 8)
        val bitmap = Bitmap.createBitmap(strip.width(), strip.height(), Bitmap.Config.ARGB_8888)
        pending = true
        val during = checking
        val reader = PixelCopy.OnPixelCopyFinishedListener { status ->
            try {
                if (during == checking) {
                    if (status != PixelCopy.SUCCESS) errors++
                    else if (containsLine(bitmap)) {
                        if (firstLineAt == 0L) firstLineAt = SystemClock.elapsedRealtime()
                        hits++
                        streak = 0
                    } else {
                        misses++
                        longestMiss = maxOf(longestMiss, ++streak)
                    }
                }
            } finally {
                bitmap.recycle()
                pending = false
            }
        }
        try {
            PixelCopy.request(window, strip, bitmap, reader, handler)
        } catch (invalid: IllegalArgumentException) {
            bitmap.recycle()
            pending = false
            // An Activity can be RESUMED before there is a window surface to copy.
            // Keep timing from resume. Losing an established surface still fails.
            if (checking || hits > 0 || misses > 0) throw invalid
            noSurface++
        }
    }

    private fun containsLine(image: Bitmap): Boolean {
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        // These flags describe only this narrow sample, never the rest of the display.
        if (pixels.all { it == pixels[0] }) solidStrips++
        if (pixels.all { it and 0x00ffffff == 0 }) blackStrips++
        // Require a run of interior pixels on two separate rows. A single speck or
        // the user's blue location dot below the probe must not count as the route.
        fun runAt(row: Int): Int {
            var run = 0
            for (x in 0 until image.width) {
                val value = pixels[row * image.width + x]
                if (sameColor(value, expected)) {
                    if (++run >= 4) return x
                } else run = 0
            }
            return -1
        }
        val x = runAt(2)
        val second = runAt(5)
        if (x < 0 || second < 0 || abs(second - x) > 3) return false
        left = minOf(left, x)
        right = maxOf(right, x)
        return true
    }
}

/** Two 3x3 patches on the sides of the triangle, outside both the dot and the route stroke.
 * Test-only, on an authored route. Only the pass/fail result survives the window read. */
internal fun arrowMatches(window: Window, center: ScreenPoint, scale: Float, dark: Boolean, right: Boolean): Boolean {
    val expected = discoveryUserLocationColor(dark)
    return listOf(-4f, 4f).all { shoulder ->
        val x = center.x + (if (right) 10.5f else shoulder) * scale
        val y = center.y + (if (right) shoulder else -10.5f) * scale
        val left = x.roundToInt() - 1
        val top = y.roundToInt() - 1
        val image = Bitmap.createBitmap(3, 3, Bitmap.Config.ARGB_8888)
        val read = java.util.concurrent.CompletableFuture<Boolean>()
        PixelCopy.request(window, Rect(left, top, left + 3, top + 3), image, { status ->
            val found = status == PixelCopy.SUCCESS && sameColor(image.getPixel(1, 1), expected)
            image.recycle()
            read.complete(found)
        }, Handler(Looper.getMainLooper()))
        read.get(2, java.util.concurrent.TimeUnit.SECONDS)
    }
}

private fun sameColor(pixel: Int, expected: Int): Boolean {
    fun close(shift: Int) = abs((pixel ushr shift and 255) - (expected ushr shift and 255)) <= 12
    return close(0) && close(8) && close(16)
}
