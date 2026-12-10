package cn.anitabi.navigator.ui.trips

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.components.JournalTopBar
import kotlinx.coroutines.CancellationException

@Composable
fun SavedTourRoute(
    repository: TourRepository, tourId: String,
    runningTourId: String? = null,
    onBack: () -> Unit, onResume: (SavedTour) -> Unit, onReplan: (SavedTour) -> Unit,
) {
    var saved by remember(tourId) { mutableStateOf<SavedTour?>(null) }
    var loaded by remember(tourId) { mutableStateOf(false) }
    var failed by remember(tourId) { mutableStateOf(false) }
    LaunchedEffect(tourId) {
        try { saved = repository.get(tourId) }
        catch (exception: CancellationException) { throw exception }
        catch (_: Exception) { failed = true }
        finally { loaded = true }
    }
    BackHandler(onBack = onBack)
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column {
            JournalTopBar("行程记录", onBack)
            val tour = saved
            if (tour == null) {
                Text(if (!loaded) "正在读取行程" else if (failed) "行程恢复失败，请返回后重试" else "这份行程已不可用", Modifier.padding(20.dp))
            } else LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(20.dp)) {
                item {
                    Text(tour.storedTour.displayAnime.nameCn ?: tour.storedTour.displayAnime.name, style = MaterialTheme.typography.headlineSmall)
                    Text("${tour.storedTour.completedPointIds.size} / ${tour.storedTour.selectedPoints.size} 个地点已完成", Modifier.padding(vertical = 12.dp))
                    if (tour.routeNeedsRefresh) Text("地点和顺序已恢复；时间、距离与路线需要联网刷新。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val inProgress = tour.storedTour.navigationState !in setOf(NavigationState.PLANNED, NavigationState.COMPLETED, NavigationState.ENDED)
                    val anotherRunning = runningTourId != null && runningTourId != tour.plan.id
                    if (anotherRunning) Text("另一份行程正在导航，请先返回并结束它。", Modifier.padding(vertical = 12.dp))
                    if (inProgress) {
                        Button(onClick = { onResume(tour) }, enabled = !anotherRunning && tour.routingError == null,
                            modifier = Modifier.padding(vertical = 12.dp)) { Text("继续行程") }
                    } else {
                        Button(onClick = { onReplan(tour) }, enabled = runningTourId == null && tour.plan.selectedPoints.size >= 2 && tour.routingError == null,
                            modifier = Modifier.padding(vertical = 12.dp)) { Text("按原顺序刷新路线") }
                    }
                    tour.routingError?.let { Text("当前地区资料无法安全恢复这份行程，请更新应用后重试。", color = MaterialTheme.colorScheme.error) }
                    HorizontalDivider()
                }
                itemsIndexed(tour.plan.orderedPoints, key = { _, point -> point.id }) { index, point ->
                    ListItem(headlineContent = { Text(point.name) }, supportingContent = {
                        Text(if (point.id in tour.storedTour.completedPointIds) "已完成" else "待前往")
                    }, leadingContent = { Text((index + 1).toString()) })
                }
            }
        }
    }
}
