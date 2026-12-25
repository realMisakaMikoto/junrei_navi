package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.ui.design.SECOND_TAP_MILLIS

/**
 * Whether a tap outside the app's pages, on the floating window or a notification, is meant for what
 * lies there now. What has just changed under the finger takes none for a moment: the second of two
 * quick taps would press what the first one has brought. Times are uptime, as a touch has them.
 */
internal class TapRest {
    private var meaning: Any? = null
    private var endsAtMillis = Long.MIN_VALUE

    /** From now on it stands for [meaning]. Before the first one there was nothing to tap. */
    fun show(meaning: Any, nowMillis: Long) {
        if (this.meaning != null && this.meaning != meaning) endsAtMillis = nowMillis + SECOND_TAP_MILLIS
        this.meaning = meaning
    }

    fun isOver(atMillis: Long): Boolean = atMillis >= endsAtMillis
}
