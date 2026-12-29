package cn.anitabi.navigator.ui.journal

import cn.anitabi.navigator.data.repository.PlannerDraftState
import cn.anitabi.navigator.data.journal.DayStop
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.Scene
import java.time.Instant
import kotlinx.coroutines.launch

internal class BookFeedback(val message: String, val action: String, val run: Book.() -> Unit)

/** Only occurrences created in this transaction may be removed again. */
internal data class DayAddition(
    val dayId: String,
    val date: String,
    val added: List<DayStop>,
    val pendingBefore: List<Scene>,
    val pendingAfter: List<Scene>,
) {
    fun undo(current: Journal, now: Instant): Journal? {
        val trip = current.journey(dayId) ?: return null
        val day = current.day(dayId) ?: return null
        if (day.date != date || day.isPast(now) || !day.stops.containsAll(added)) return null
        val ids = added.mapTo(hashSetOf()) { it.id }
        if (current.visits.any { it.stopId in ids }) return null
        val next = trip.edit(dayId) { it.copy(stops = it.stops.filterNot { stop -> stop.id in ids }) }
        val restored = if (pendingBefore == pendingAfter) next else {
            if (trip.pending != pendingAfter) return null
            next.copy(pending = pendingBefore)
        }
        return current.save(restored)
    }
}

internal fun Journal.assignScenes(dayId: String, scenes: List<Scene>, now: Instant): Pair<Journal, DayAddition?> {
    val trip = journey(dayId) ?: return this to null
    val day = day(dayId) ?: return this to null
    if (day.isPast(now)) return this to null
    val fresh = day.unassigned(scenes)
    if (fresh.isEmpty()) return this to null
    val next = trip.assign(dayId, fresh)
    val added = next.days.first { it.id == dayId }.stops.drop(day.stops.size)
    return save(next) to DayAddition(dayId, day.date, added, trip.pending, next.pending)
}

internal fun Book.requestAssignment(scene: Scene, dayId: String?) {
    if (dayId == null) {
        open(Page.Add(listOf(scene), offerDraft = scene.isScene))
        return
    }
    val day = store.state.value.day(dayId) ?: return
    if (day.isPast(Instant.now()) || dayIsGuided(dayId) || day.stops.any { it.scene.id == scene.id }) {
        val parent = pages.stack.filterIsInstance<Page.Day>().lastOrNull { it.id == dayId }
        if (parent == null) openDay(dayId) else while (active != null && active !== parent) back()
        return
    }
    addToDay(dayId, listOf(scene)) {}
}

/** SearchViewModel takes raw IDs, while stored scenes and day stops are scoped by work. */
internal fun Book.stash(scene: Scene) {
    val work = scene.work ?: return
    val id = scene.id.removePrefix("${work.subjectId}::")
    if (scene.id in search.state.value.selectedPointIds) {
        open(Page.Add(selected(), fromDraft = true))
        return
    }
    val previous = app.plannerDraftRepository.state.value
    if (!previous.initialized) {
        pages.message = "正在读取选点草稿，请稍后再试"
        return
    }
    search.addSelections(listOf(work to scene.point.copy(id = id)))
    back()
    pages.feedback = BookFeedback("已放入选点草稿", "撤销") {
        if (!app.plannerDraftRepository.undoSelection(previous)) pages.message = "选点草稿已变化，请查看行程"
    }
}

/** A route draft that has already been planned keeps its route and scheduling inputs. */
internal fun Book.consumeDraft(sites: List<Scene>): PlannerDraftState? {
    val repo = app.plannerDraftRepository
    val before = repo.state.value
    val draft = before.draft ?: return null
    val ids = sites.mapTo(hashSetOf()) { it.id }
    if (ids != draft.selectedPoints.mapTo(hashSetOf()) { it.id }) return null
    return before.takeIf { repo.consumeSelection(it) }
}

internal fun Book.offerUndo(change: DayAddition, draft: PlannerDraftState?) {
    pages.feedback = BookFeedback("已加入 ${change.date} · 新增 ${change.added.size} 个镜头", "撤销") {
        val origin = active
        pages.work.launch {
            // Restore the draft durably before removing its stops, even if the user leaves this tab.
            val repo = app.plannerDraftRepository
            if (draft != null && (!repo.undoSelection(draft) || !repo.flush(draft.draft?.draftId))) {
                if (active === origin) pages.message = "草稿未能恢复，已保留当天安排"
                return@launch
            }
            var restored = false
            val saved = store.update { current ->
                val result = if (dayIsGuided(change.dayId)) null else change.undo(current, Instant.now())
                restored = result != null
                result ?: current
            }
            if (saved && restored) refreshPending(change.dayId)
            else if (active === origin) pages.message = "当天安排已变化，请查看行程"
        }
    }
}

internal fun Book.refreshPending(dayId: String) {
    val trip = store.state.value.journey(dayId) ?: return
    pages.stack.filterIsInstance<Page.Day>().forEach { page ->
        if (trip.days.any { it.id == page.id }) page.remaining = trip.pending
    }
}
