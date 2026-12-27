package cn.anitabi.navigator.data.network.direct

import android.content.SharedPreferences
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.QuotaStop
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

/** Google starts its free monthly amounts over at midnight Pacific time on the first. */
private val GOOGLE_BILLING_ZONE: ZoneId = ZoneId.of("America/Los_Angeles")

/**
 * What this phone counts for itself before it asks. Google would go on answering and charge for it,
 * so the app stops below the 10,000 free a month; Transitous is a volunteer service and is asked
 * sparingly. AMap refuses by itself once its free amount is gone and is not counted here.
 */
enum class UsageCounter(val limit: Int, val provider: MapProvider) {
    /** Requests for a route. */
    GOOGLE_ROUTES(9_000, MapProvider.GOOGLE),

    /** Travel times between stops: every start and end pair counts, so ten stops are a hundred. */
    GOOGLE_MATRIX(9_000, MapProvider.GOOGLE),
    TRANSITOUS(200, MapProvider.TRANSITOUS),
    ;

    internal fun period(now: Instant): String = when (provider) {
        MapProvider.GOOGLE -> googleMonth(now).toString()
        MapProvider.AMAP, MapProvider.BAIDU, MapProvider.TRANSITOUS ->
            now.atOffset(ZoneOffset.UTC).toLocalDate().toString()
    }

    /** When the period [now] is in ends and the count starts from nothing. */
    internal fun startsOver(now: Instant): Instant = when (provider) {
        MapProvider.GOOGLE -> googleMonth(now).plusMonths(1).atDay(1).atStartOfDay(GOOGLE_BILLING_ZONE).toInstant()
        MapProvider.AMAP, MapProvider.BAIDU, MapProvider.TRANSITOUS ->
            now.atOffset(ZoneOffset.UTC).toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()
    }

    private fun googleMonth(now: Instant): YearMonth = YearMonth.from(now.atZone(GOOGLE_BILLING_ZONE))
}

/** Holds one line of text for each counter. */
interface UsageStore {
    fun read(counter: UsageCounter): String?
    fun write(counter: UsageCounter, value: String): Boolean
}

class PreferencesUsageStore(private val preferences: SharedPreferences) : UsageStore {
    override fun read(counter: UsageCounter): String? = preferences.getString(counter.name, null)
    override fun write(counter: UsageCounter, value: String): Boolean =
        preferences.edit().putString(counter.name, value).commit()

    companion object {
        const val PREFERENCES_NAME = "provider_usage_v1"
    }
}

/**
 * Counts every request before it is sent, so a crash or a lost answer can only make the count too
 * high. It knows nothing of other phones using the same key and starts over with a new install.
 */
class ProviderUsageMeter(
    private val store: UsageStore,
    private val now: () -> Instant = Instant::now,
) {
    @Synchronized
    fun used(counter: UsageCounter): Int = usedIn(counter, counter.period(now()))

    /** Refuses the request when it would pass the limit or cannot be written down. */
    @Synchronized
    fun reserve(counter: UsageCounter, units: Int = 1) {
        require(units > 0) { "A request uses at least one unit" }
        val period = counter.period(now())
        val next = usedIn(counter, period) + units
        // A clock that is wrong for a while must not wipe what was counted before and after.
        val others = entries(counter).filterNot { it.startsWith("$period$SEPARATOR") }.takeLast(OTHER_PERIODS_KEPT)
        val line = (others + "$period$SEPARATOR$next").joinToString(ENTRY_SEPARATOR)
        if (next > counter.limit) throw ApiException.QuotaExhausted(counter.provider, QuotaStop.OWN_COUNT)
        if (!store.write(counter, line)) throw ApiException.QuotaExhausted(counter.provider, QuotaStop.NOT_COUNTED)
    }

    private fun usedIn(counter: UsageCounter, period: String): Int {
        val entry = entries(counter).find { it.startsWith("$period$SEPARATOR") } ?: return 0
        // A count that cannot be read must not open the gate again.
        return entry.substringAfter(SEPARATOR).toIntOrNull()?.takeIf { it >= 0 } ?: counter.limit
    }

    /** One entry for each month or day counted lately, the last used at the end. */
    private fun entries(counter: UsageCounter): List<String> = store.read(counter)?.split(ENTRY_SEPARATOR).orEmpty()

    private companion object {
        const val SEPARATOR = "|"
        const val ENTRY_SEPARATOR = ";"
        const val OTHER_PERIODS_KEPT = 2
    }
}
