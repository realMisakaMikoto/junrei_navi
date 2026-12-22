package cn.anitabi.navigator.ui.copy

import cn.anitabi.navigator.data.network.direct.UsageCounter
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** When an allowance starts anew, by the clock of this phone. */
internal data class QuotaResets(
    /** The servers and Transitous's count begin a new day at midnight UTC, which is 明天 09:00 in Tokyo. */
    val day: String,

    /** The servers' months end at midnight UTC as well; null when that is the moment in [day]. */
    val month: String?,

    /** The end of Google's month, which this phone counts for the user's own key. */
    val googleMonth: String,
) {
    /**
     * One of two allowances is used up and nobody says which, so the soonest and the latest date are
     * both told. [daily] and [monthly] name the two.
     */
    fun either(daily: String, monthly: String): String =
        if (month == null) "$day 恢复" else "$daily${day.apart()} 恢复，$monthly${month.apart()}恢复"

    /** A date in numbers keeps a space from the words before it, 明天 does not. */
    private fun String.apart(): String = if (first().isDigit()) " $this" else this
}

internal fun quotaResets(now: ZonedDateTime): QuotaResets {
    val today = now.toLocalDate()
    val utcToday = now.withZoneSameInstant(ZoneOffset.UTC).toLocalDate()
    fun startOf(utcDay: LocalDate) = utcDay.atStartOfDay(ZoneOffset.UTC).withZoneSameInstant(now.zone)
    fun moment(at: ZonedDateTime) = "${CommonCopy.day(at.toLocalDate(), today)} ${CLOCK.format(at)}"
    val nextDay = startOf(utcToday.plusDays(1))
    val nextMonth = startOf(utcToday.with(TemporalAdjusters.firstDayOfNextMonth()))
    return QuotaResets(
        day = moment(nextDay),
        month = if (nextMonth == nextDay) null else CommonCopy.day(nextMonth.toLocalDate(), today),
        googleMonth = moment(UsageCounter.GOOGLE_ROUTES.startsOver(now.toInstant()).atZone(now.zone)),
    )
}
