package cn.anitabi.navigator.navigation.location

import cn.anitabi.navigator.core.navigation.LiveFix
import cn.anitabi.navigator.core.navigation.LocationOrigin
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** What one source sent within a minute. Nothing here says where the phone was. */
@Serializable
internal data class SourceMinute(
    val count: Int = 0,
    /** Null as long as the source never said how exact it is. */
    val bestMeters: Double? = null,
    val worstMeters: Double? = null,
    /** The longest wait for a position that ended in this minute. */
    val longestGapMillis: Long = 0L,
) {
    fun after(accuracyMeters: Double, gapMillis: Long): SourceMinute {
        val meters = accuracyMeters.takeIf { it.isFinite() && it >= 0 }
        return SourceMinute(
            count = count + 1,
            bestMeters = listOfNotNull(bestMeters, meters).minOrNull(),
            worstMeters = listOfNotNull(worstMeters, meters).maxOrNull(),
            longestGapMillis = max(longestGapMillis, gapMillis),
        )
    }
}

/** What the sources said within one minute, and what guidance made of it. */
@Serializable
internal data class TraceMinute(
    /** Minutes since 1970. */
    val minute: Long,
    val sources: Map<LocationOrigin, SourceMinute> = emptyMap(),
    /** How often Baidu answered with each error code and kind of position, those left out included. */
    val baiduAnswers: Map<String, Int> = emptyMap(),
    val guidanceUsed: Int = 0,
    val guidanceDropped: Int = 0,
)

/**
 * Remembers for some hours how often each source gave a position and how exact it was, so that a trip on
 * which none came can be explained afterwards. It holds no coordinates, stays on the phone and is only
 * read by the location check. Main thread only, but for the file.
 */
internal class LocationTrace(
    private val file: File,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val fileDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val fileLock = Mutex()
    private var minutes: List<TraceMinute> = emptyList()
    private var lastHeard: Map<LocationOrigin, Long> = emptyMap()

    fun heard(sample: LiveFix) {
        val gap = lastHeard[sample.origin]?.let { max(0L, sample.elapsedRealtimeMillis - it) } ?: 0L
        lastHeard = lastHeard + (sample.origin to sample.elapsedRealtimeMillis)
        note { minute ->
            val before = minute.sources[sample.origin] ?: SourceMinute()
            minute.copy(sources = minute.sources + (sample.origin to before.after(sample.accuracyMeters, gap)))
        }
    }

    /** Nobody listens any more, so the time until the next position is no gap. */
    fun stoppedListening() {
        lastHeard = emptyMap()
    }

    fun baiduAnswered(answer: BaiduAnswer) = note { minute ->
        minute.copy(baiduAnswers = minute.baiduAnswers + (answer.key to (minute.baiduAnswers[answer.key] ?: 0) + 1))
    }

    fun guided(isUsed: Boolean) = note { minute ->
        if (isUsed) minute.copy(guidanceUsed = minute.guidanceUsed + 1) else minute.copy(guidanceDropped = minute.guidanceDropped + 1)
    }

    /** The last hours, oldest first, with what was kept before the app was last closed. */
    suspend fun recent(): List<TraceMinute> {
        val inMemory = minutes
        return fileLock.withLock { withContext(fileDispatcher) { merged(inMemory) } }
    }

    private fun note(change: (TraceMinute) -> TraceMinute) {
        val now = nowMillis() / MILLIS_PER_MINUTE
        val current = minutes.lastOrNull()?.takeIf { it.minute == now }
        minutes = if (current != null) {
            minutes.dropLast(1) + change(current)
        } else {
            save(minutes)
            (minutes + change(TraceMinute(now))).filter { it.isRecent(now) }
        }
    }

    /** Once a minute, when the next one begins. What can not be written is still in memory. */
    private fun save(finished: List<TraceMinute>) {
        if (finished.isEmpty()) return
        scope.launch {
            fileLock.withLock {
                withContext(fileDispatcher) {
                    runCatching { replaceFile(JSON.encodeToString(merged(finished))) }
                }
            }
        }
    }

    /** In one step, so that an app closed meanwhile leaves the old record and not half of the new one. */
    private fun replaceFile(text: String) {
        val next = File(file.path + ".new")
        next.writeText(text)
        Files.move(next.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun merged(inMemory: List<TraceMinute>): List<TraceMinute> {
        val now = nowMillis() / MILLIS_PER_MINUTE
        val known = inMemory.map(TraceMinute::minute).toSet()
        return (stored().filter { it.minute !in known } + inMemory).filter { it.isRecent(now) }.sortedBy(TraceMinute::minute)
    }

    private fun stored(): List<TraceMinute> = try {
        if (file.exists()) JSON.decodeFromString(file.readText()) else emptyList()
    } catch (_: java.io.IOException) {
        emptyList()
    } catch (_: SerializationException) {
        // Cut off half way, or from another version: it only explains, so it is not worth keeping.
        emptyList()
    }

    private fun TraceMinute.isRecent(now: Long): Boolean = minute in now - KEPT_MINUTES + 1..now

    companion object {
        const val KEPT_MINUTES = 180L
        private val JSON = Json { ignoreUnknownKeys = true }
    }
}

/** An answer of Baidu's SDK without its position: the error code, 0 for none, and Baidu's number for how it was found. */
internal data class BaiduAnswer(
    val errorCode: Int,
    val type: Int,
    val accuracyMeters: Double?,
    val isRepeated: Boolean,
    val discarded: Boolean = false,
) {
    val key: String
        get() = when {
            errorCode != 0 -> "出错 $errorCode"
            isRepeated -> "类型 $type（重复，没有用）"
            discarded -> "类型 $type（过期或无效，没有用）"
            else -> "类型 $type"
        }
}

/** One line a minute, to read and paste. */
internal fun List<TraceMinute>.traceText(zone: ZoneId = ZoneId.systemDefault()): String =
    joinToString("\n") { minute ->
        val parts = minute.sources.entries.sortedBy { it.key }.map { (origin, heard) -> "${origin.label} ${heard.text()}" } +
            listOfNotNull(
                minute.baiduAnswers.takeIf { it.isNotEmpty() }?.entries?.sortedBy { it.key }
                    ?.joinToString("，", prefix = "百度回答 ") { (answer, count) -> "$answer ×$count" },
                "导航用 ${minute.guidanceUsed} 丢 ${minute.guidanceDropped}".takeIf { minute.guidanceUsed + minute.guidanceDropped > 0 },
            )
        "${CLOCK.format(Instant.ofEpochMilli(minute.minute * MILLIS_PER_MINUTE).atZone(zone))} ${parts.joinToString("；")}"
    }

private fun SourceMinute.text(): String {
    val exact = when {
        bestMeters == null || worstMeters == null -> "精度未知"
        meters(bestMeters) == meters(worstMeters) -> "${meters(bestMeters)} 米"
        else -> "${meters(bestMeters)}–${meters(worstMeters)} 米"
    }
    val gap = "，最长隔 ${longestGapMillis / 1_000} 秒".takeIf { longestGapMillis >= TOLD_GAP_MILLIS }.orEmpty()
    return "$count 次 $exact$gap"
}

private fun meters(value: Double): String = String.format(Locale.ROOT, "%.0f", value)

private val LocationOrigin.label: String
    get() = when (this) {
        LocationOrigin.PLATFORM_GPS -> "GPS"
        LocationOrigin.PLATFORM_NETWORK -> "网络"
        LocationOrigin.PLATFORM_FUSED -> "系统融合"
        LocationOrigin.GOOGLE_FUSED -> "Google"
        LocationOrigin.BAIDU -> "百度"
    }

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private const val MILLIS_PER_MINUTE = 60_000L
private const val TOLD_GAP_MILLIS = 5_000L
