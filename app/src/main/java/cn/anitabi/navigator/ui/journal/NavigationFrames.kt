package cn.anitabi.navigator.ui.journal

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.placesInOrder
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.data.journal.routeStopId
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.SheetHeader
import cn.anitabi.navigator.ui.home.layers.LayerSlots
import cn.anitabi.navigator.ui.navigation.GuidanceMapState
import kotlinx.coroutines.delay

/** Capture the map's order, including already reached stops after a replan. Never number by thumbnail order. */
internal class NavigationFrames(val planId: String, val stops: List<Scene>) {
    private val numbers = stops.mapIndexed { index, scene -> scene.id to index + 1 }.toMap()
    fun number(scene: Scene) = numbers[scene.id]
    fun label(scene: Scene) = number(scene)?.let { "第 $it 站" } ?: "行程外"
    fun title(scene: Scene) = "${label(scene)} · ${scene.name}"
    fun fallbackStop(scene: Scene) = if (number(scene) == null) null else routeStopId(planId, scene.id)
}

internal fun Book.navigationFrames(plan: TourPlan, reached: Set<String>) =
    NavigationFrames(plan.id, resolve(plan, plan.placesInOrder(reached)))

@Composable
internal fun NavigationJournalFeedback(modifier: Modifier) {
    val book = LocalBook.current ?: return
    if (book.active != null) return
    val feedback = book.pages.feedback ?: return
    Surface(modifier, shape = Shapes.row, shadowElevation = 4.dp) { BookFeedbackRow(book) }
    LaunchedEffect(feedback) {
        delay(10_000)
        if (book.pages.feedback === feedback) book.pages.feedback = null
    }
}

/** Keep the map and guidance mounted. Only the contents of the normal draggable sheet change. */
@Composable
internal fun navigationPointSlots(plan: TourPlan, reached: Set<String>, map: GuidanceMapState): LayerSlots? {
    val book = LocalBook.current ?: return null
    val ids = map.selectedStops
    if (ids.isEmpty()) return null
    val route = remember(plan, reached, book) { book.navigationFrames(plan, reached) }
    val hits = remember(ids, route) {
        val stops = route.stops.associateBy { it.id }
        ids.mapNotNull(stops::get)
    }
    fun close() { map.selectedStops = emptyList() }
    if (hits.isEmpty()) {
        LaunchedEffect(ids) { close() }
        return null
    }
    val page = remember(ids, route) { Page.View(hits.first(), plan.schedule?.dayId, route) }
    BackHandler(book.active == null) { close() }
    return LayerSlots(
        header = {
            SheetHeader(route.title(sceneForRow(page.site)), closeLabel = "返回导航", onClose = { close() })
        },
        body = {
            val journal by book.store.state.collectAsStateWithLifecycle()
            ScenePage(book, journal, page, hits)
        },
    )
}
