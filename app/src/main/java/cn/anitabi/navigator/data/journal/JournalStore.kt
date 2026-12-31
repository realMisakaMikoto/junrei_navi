package cn.anitabi.navigator.data.journal

import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.offline.replaceBytes
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** Separate from disposable maps, discovery cache and route responses. Media never relies on a gallery permission. */
internal class JournalStore(private val folder: File) {
    // IDs and timestamps have dynamic defaults. Always store their actual values.
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val legacy = File(folder, "journal-v1.json")
    private val index = File(folder, "journal-v2.json")
    private val lock = Mutex()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val data = MutableStateFlow(Journal())
    val state = data.asStateFlow()
    val error = MutableStateFlow<String?>(null)
    val ready = MutableStateFlow(false)

    init { scope.launch { lock.withLock { load() } } }

    private fun load() {
        if (ready.value) return
        try {
            // Keep the original index untouched. A failed v2 read must not silently roll back to v1.
            val source = if (index.exists()) index else legacy
            if (source.exists()) {
                data.value = json.decodeFromString<Journal>(source.readText()).also { it.validateRecords() }
            }
            ready.value = true
        } catch (_: Exception) {
            error.value = "手帳暂时无法读取，已保留手机上的原文件。"
        }
    }

    fun media(file: FrameFile): File {
        require(file.name.matches(Regex("[a-f0-9-]{36}[.](jpg|png|webp|heic|img)")))
        return File(folder, "photos/" + file.name)
    }

    fun change(edit: (Journal) -> Journal) {
        scope.launch { update(edit) }
    }

    suspend fun update(edit: (Journal) -> Journal): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            load()
            if (!ready.value) return@withLock false
            try {
                val current = data.value
                val result = edit(current)
                if (result != current) {
                    result.validateRecords()
                    index.replaceBytes(json.encodeToString(result).encodeToByteArray())
                    data.value = result
                }
                error.value = null
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error.value = "手帳未能保存，请检查手机剩余空间。"
                false
            }
        }
    }

    /** A navigation arrival records the visit once. It cannot mark a photograph as shot. */
    fun arrived(plan: TourPlan, before: NavigationProgress, after: NavigationProgress) {
        val added = after.completedPointIds - before.completedPointIds
        if (added.isEmpty()) return
        val schedule = plan.schedule
        change { book ->
            val day = schedule?.dayId?.let { book.day(it) }
            var next = book
            for (id in added) {
                val rule = schedule?.rules?.get(id)
                val stop = day?.stops?.find { it.id == rule?.visitId }
                if (rule?.personal == true) {
                    // A hotel can be reached without becoming an anime visit or a photo record.
                    if (day != null && stop?.status == StopStatus.PLANNED) next = next.editDay(day.id) { old ->
                        old.copy(stops = old.stops.map { if (it.id == stop.id) it.copy(status = StopStatus.REACHED) else it })
                    }
                    continue
                }
                val occurrence = stop?.id ?: routeStopId(plan.id, id)
                val point = plan.selectedPoints.firstOrNull { it.id == id } ?: continue
                val site = stop?.scene ?: next.favorites.find { it.scene.id == id }?.scene ?: sceneOf(point, plan.anime)
                val arrival = Visit(site, Shooting.VISITED, zone = day?.zone ?: ZoneId.systemDefault().id,
                    dayId = day?.id, stopId = occurrence)
                if (next.latestAtStop(site, occurrence, arrival.date) == null) next = next.record(arrival)
            }
            next
        }
    }
}
