package cn.anitabi.navigator.navigation

/** Once nothing has gone on for longer than this, the next fix goes on whatever its source. */
internal const val FIX_SOURCE_SILENCE_MILLIS = 6_000L

/**
 * Picks, from the fixes several providers send side by side, the ones guidance gets to see.
 * A fix goes on when it comes from the same source as the last one that went on, when it is at
 * least as exact as that one, or when that one is more than six seconds old. A coarse network
 * fix therefore never interrupts satellites that still report, and takes over soon after they stop.
 */
internal class LocationFixSelector(private val silenceMillis: Long = FIX_SOURCE_SILENCE_MILLIS) {
    private var last: Forwarded? = null

    /**
     * True when the fix should go on; it is then what later fixes are measured against.
     * [nowMillis] is when the fix arrived, on any clock that only runs forwards.
     */
    fun accepts(source: LocationSourceKind, accuracyMeters: Double, nowMillis: Long): Boolean {
        val previous = last
        val accepted = previous == null ||
            source == previous.source ||
            accuracyMeters <= previous.accuracyMeters ||
            nowMillis - previous.atMillis > silenceMillis
        if (accepted) last = Forwarded(source, accuracyMeters, nowMillis)
        return accepted
    }

    private data class Forwarded(val source: LocationSourceKind, val accuracyMeters: Double, val atMillis: Long)
}
