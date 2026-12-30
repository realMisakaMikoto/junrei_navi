package cn.anitabi.navigator.ui.journal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.data.repository.PlannerDraftState
import cn.anitabi.navigator.data.journal.DayStop
import cn.anitabi.navigator.data.journal.Journal
import cn.anitabi.navigator.data.journal.Scene
import java.time.Instant
import kotlinx.coroutines.launch

internal class BookFeedback(val message: String, val action: String, val dayId: String? = null, val run: Book.() -> Unit)

/** Only occurrences created in this transaction may be removed again. */
internal data class DayAddition(
    val dayId: String,
    val date: String,
    val added: List<DayStop>,
    val pendingBefore: List<Scene>,
    val pendingAfter: List<Scene>,
    val collected: List<Scene>,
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
        return current.save(restored).copy(collected = (current.collected + collected).distinctBy { it.id })
    }
}

internal fun Journal.assignScenes(
    dayId: String, scenes: List<Scene>, now: Instant, fromDraft: Boolean = false,
): Pair<Journal, DayAddition?> {
    val trip = journey(dayId) ?: return this to null
    val day = day(dayId) ?: return this to null
    if (day.isPast(now)) return this to null
    val fresh = day.unassigned(scenes)
    if (fresh.isEmpty()) return this to null
    val next = trip.assign(dayId, fresh)
    val added = next.days.first { it.id == dayId }.stops.drop(day.stops.size)
    val result = if (fromDraft) save(next).withoutCollected(fresh) else save(next)
    val removed = collected - result.collected.toSet()
    return result to DayAddition(dayId, day.date, added, trip.pending, next.pending, removed)
}

internal fun Book.requestAssignment(scene: Scene, dayId: String?) {
    if (dayId == null) {
        open(Page.Add(listOf(scene), offerDraft = scene.isScene))
        return
    }
    val day = store.state.value.day(dayId) ?: return
    if (day.isPast(Instant.now()) || dayIsGuided(dayId) || day.allSites.any { it.id == scene.id }) {
        val parent = pages.stack.filterIsInstance<Page.Day>().lastOrNull { it.id == dayId }
        if (parent == null) openDay(dayId) else while (active != null && active !== parent) back()
        return
    }
    addToDay(dayId, listOf(scene)) {}
}

/** The map and the journal show the same list. Never replace a linked route to store new picks. */
@Composable
internal fun Book.draftSites(journal: Journal): List<Scene> {
    val selection by search.state.collectAsStateWithLifecycle()
    val route by app.plannerDraftRepository.state.collectAsStateWithLifecycle()
    return remember(selection.selectedPointIds, selection.selectedAnimeData, journal.collected, route.protectedRoute) {
        collectedSites()
    }
}

internal fun Book.collectedSites(): List<Scene> {
    val map = if (app.plannerDraftRepository.state.value.protectedRoute) emptyList() else selected()
    return (map + store.state.value.collected).distinctBy { it.id }
}

internal val PlannerDraftState.protectedRoute: Boolean
    get() = draft?.let { it.schedule != null || it.sourceTourId != null || it.generatedTourId != null } == true

internal fun Book.collectSites(sites: List<Scene>, review: Boolean = true) {
    val previous = app.plannerDraftRepository.state.value
    if (!previous.initialized) {
        pages.message = "正在读取选点草稿，请稍后再试"
        return
    }
    val existing = collectedSites().mapTo(hashSetOf()) { it.id }
    val fresh = sites.filter { existing.add(it.id) }
    fun showDraft() {
        if (review) back()
        open(Page.Add(collectedSites(), fromDraft = true))
    }
    if (fresh.isEmpty()) {
        showDraft()
    } else if (previous.protectedRoute || fresh.any { !it.isScene }) {
        commit({ current -> current.copy(collected = (current.collected + fresh).distinctBy { it.id }) }) {
            if (review) showDraft() else {
                back()
                pages.feedback = BookFeedback("已放入选点草稿", "撤销") {
                    edit { it.withoutCollected(fresh) }
                }
            }
        }
    } else {
        search.addSelections(fresh.map { scene ->
            val work = requireNotNull(scene.work)
            work to scene.point.copy(id = scene.id.removePrefix("${work.subjectId}::"))
        })
        if (review) showDraft() else {
            back()
            pages.feedback = BookFeedback("已放入选点草稿", "撤销") {
                if (!app.plannerDraftRepository.undoSelection(previous)) pages.message = "选点草稿已变化，请查看行程"
            }
        }
    }
}

/** Only remove the confirmed picks. In particular, leave the rest available for another day. */
internal fun Book.consumeDraft(sites: List<Scene>): PlannerDraftState? {
    val repo = app.plannerDraftRepository
    val before = repo.state.value
    val draft = before.draft ?: return null
    if (!before.initialized || before.protectedRoute) return null
    val all = draft.selectedPoints.mapTo(hashSetOf()) { it.id }
    val used = sites.mapTo(hashSetOf()) { it.id }.intersect(all)
    if (used.isEmpty()) return null
    if (used == all) return before.takeIf { repo.consumeSelection(it) }
    if (search.state.value.selectedPointIds != all) return null
    search.removeSelections(used)
    return before
}

internal fun Book.offerUndo(change: DayAddition, draft: PlannerDraftState?) {
    pages.feedback = BookFeedback("已加入 ${change.date} · 新增 ${change.added.size} 个镜头", "撤销", change.dayId) {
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
