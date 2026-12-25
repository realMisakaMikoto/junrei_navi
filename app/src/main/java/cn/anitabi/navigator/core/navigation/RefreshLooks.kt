package cn.anitabi.navigator.core.navigation

/** What a new route is asked for, see [TransitRefreshPolicy.occasion]. */
data class RefreshOccasion(
    val placesReached: Int,
    val legIndex: Int,
    val departureTime: String? = null,
    val isGone: Boolean = false,
    val isCancelled: Boolean = false,
)

/**
 * The looks for other rides since guidance began, the newest last. An occasion is worth one. When
 * that reached nobody, as it happens underground, it is worth another as soon as the phone has a
 * network, but not before [RETRY_AFTER_MILLIS]: where the signal is weak each one takes a while.
 */
internal data class RefreshLooks(
    private val asked: List<RefreshOccasion> = emptyList(),
    private val unansweredAtMillis: Long? = null,
) {
    fun isWorthOne(occasion: RefreshOccasion, nowEpochMillis: Long, isOffline: () -> Boolean): Boolean = when {
        asked.count { it.placesReached == occasion.placesReached } >= MOST_BETWEEN_PLACES -> false
        occasion !in asked -> true
        else -> occasion == asked.last() && isTimeForAnother(nowEpochMillis) && !isOffline()
    }

    operator fun plus(occasion: RefreshOccasion): RefreshLooks = RefreshLooks(asked + occasion)

    /** The newest look came to nothing at [nowEpochMillis], because nobody could be reached. */
    fun unanswered(nowEpochMillis: Long): RefreshLooks = copy(unansweredAtMillis = nowEpochMillis)

    private fun isTimeForAnother(nowEpochMillis: Long): Boolean =
        unansweredAtMillis != null && nowEpochMillis - unansweredAtMillis >= RETRY_AFTER_MILLIS

    companion object {
        /** Every look is a paid query, and whoever lets more rides go by than this is staying for a while. */
        const val MOST_BETWEEN_PLACES = 4
        const val RETRY_AFTER_MILLIS = 30_000L
    }
}
