package cn.anitabi.navigator.ui.basemap

import android.os.SystemClock
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.OverScroller
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.log2

/** One gesture owner for the whole stream. No native gesture can race the coverage check. */
internal class LabGestures(
    private val view: View,
    private val begin: () -> Unit,
    private val change: (ScreenPoint, ScreenPoint, Float, Float) -> Unit,
    private val end: () -> Unit,
    private val tap: (ScreenPoint) -> Unit,
    private val hold: (ScreenPoint) -> Unit = {},
) {
    private val scroller = OverScroller(view.context)
    private var last = ScreenPoint(0f, 0f)
    private var previous: Pair<ScreenPoint, ScreenPoint>? = null
    private var twoDown: Pair<ScreenPoint, ScreenPoint>? = null
    private var smallerAt: ScreenPoint? = null
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var multiple = false
    private var touching = false
    private var downTime = -1L
    private var confirmedOnUp: ScreenPoint? = null
    private val detector = GestureDetector(view.context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!multiple) change(ScreenPoint(distanceX, distanceY), ScreenPoint(0f, 0f), 0f, 0f)
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (multiple) return false
            last = ScreenPoint(0f, 0f)
            scroller.fling(0, 0, velocityX.toInt(), velocityY.toInt(), -view.width * 3, view.width * 3,
                -view.height * 3, view.height * 3)
            view.postOnAnimation(fling)
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (e.downTime != downTime || multiple) return false
            val point = ScreenPoint(e.x, e.y)
            // If the finger is still down at the double-tap timeout, Android confirms the
            // single tap synchronously during UP. Let the owner lift the press before hit-testing.
            if (touching) confirmedOnUp = point else tap(point)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (touching && !multiple && e.downTime == downTime) hold(ScreenPoint(e.x, e.y))
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val focus = ScreenPoint(e.x, e.y)
            change(focus, focus, 1f, 0f)
            return true
        }
    })

    private val fling = object : Runnable {
        override fun run() {
            if (!scroller.computeScrollOffset()) return end()
            val next = ScreenPoint(scroller.currX.toFloat(), scroller.currY.toFloat())
            change(last, next, 0f, 0f)
            last = next
            view.postOnAnimation(this)
        }
    }

    fun cancel() {
        // A search, button zoom or pause ends the detector's own double-tap window too.
        if (downTime >= 0L) {
            val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { detector.onTouchEvent(event) } finally { event.recycle() }
        }
        reset()
    }

    private fun reset() {
        view.removeCallbacks(fling)
        scroller.forceFinished(true)
        touching = false
        downTime = -1L
        confirmedOnUp = null
        twoDown = null
        smallerAt = null
        previous = null
        multiple = false
    }

    fun touch(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            reset()
            touching = true
            downTime = event.downTime
            begin()
        }
        if (!touching) return
        if (event.pointerCount >= 2) multiple = true
        if (event.pointerCount > 2 || event.eventTime - event.downTime > ViewConfiguration.getDoubleTapTimeout()) {
            twoDown = null
            smallerAt = null
        }
        detector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    smallerAt?.let { change(it, it, -1f, 0f) }
                }
                smallerAt = null
                touching = false
                previous = null
                if (scroller.isFinished) end()
                if (event.actionMasked == MotionEvent.ACTION_UP && event.downTime == downTime) {
                    confirmedOnUp?.let(tap)
                } else {
                    downTime = -1L
                }
                confirmedOnUp = null
            }
            MotionEvent.ACTION_POINTER_UP -> {
                twoDown?.let { (a, b) ->
                    if (event.pointerCount == 2 && event.near(a, b)) {
                        smallerAt = ScreenPoint((a.x + b.x) / 2, (a.y + b.y) / 2)
                    }
                }
                twoDown = null
                previous = null
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> if (event.pointerCount == 2) {
                val a = ScreenPoint(event.getX(0), event.getY(0))
                val b = ScreenPoint(event.getX(1), event.getY(1))
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
                    event.eventTime - event.downTime <= ViewConfiguration.getTapTimeout()) twoDown = a to b
                twoDown?.let { (first, second) ->
                    if (event.near(first, second)) {
                        previous = first to second
                        return
                    }
                    twoDown = null
                }
                val before = previous
                if (before != null) transform(before.first, before.second, a, b)
                previous = a to b
            } else previous = null
        }
    }

    private fun MotionEvent.near(a: ScreenPoint, b: ScreenPoint) =
        hypot(getX(0) - a.x, getY(0) - a.y) <= slop && hypot(getX(1) - b.x, getY(1) - b.y) <= slop

    private fun transform(a: ScreenPoint, b: ScreenPoint, c: ScreenPoint, d: ScreenPoint) {
        fun centre(x: ScreenPoint, y: ScreenPoint) = ScreenPoint((x.x + y.x) / 2, (x.y + y.y) / 2)
        fun span(x: ScreenPoint, y: ScreenPoint) = hypot(x.x - y.x, x.y - y.y)
        fun angle(x: ScreenPoint, y: ScreenPoint) = atan2(y.y - x.y, y.x - x.x)
        val from = span(a, b)
        val to = span(c, d)
        if (minOf(from, to) < 4f) return
        val rotation = Math.toDegrees((angle(a, b) - angle(c, d)).toDouble()).toFloat()
        change(centre(a, b), centre(c, d), log2(to / from), rotation)
    }
}
