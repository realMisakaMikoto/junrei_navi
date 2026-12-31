package cn.anitabi.navigator.ui.basemap

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.room.Room
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.data.local.AnitabiDatabase
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.routeMapContent
import cn.anitabi.navigator.ui.navigation.GuidanceSettings
import cn.anitabi.navigator.ui.navigation.NavigationActions
import cn.anitabi.navigator.ui.navigation.NavigationBackground
import cn.anitabi.navigator.ui.navigation.NavigationScreen
import cn.anitabi.navigator.ui.planner.PlannerActions
import cn.anitabi.navigator.ui.planner.PlannerScreen
import cn.anitabi.navigator.ui.planner.PlannerUiState
import cn.anitabi.navigator.ui.trips.SavedTripActions
import cn.anitabi.navigator.ui.trips.SavedTripRoute
import kotlinx.serialization.json.Json

@Composable
internal fun StudyPlanner(plan: TourPlan, onExit: () -> Unit, follow: () -> Unit) {
    val ui = remember(plan) {
        PlannerUiState(anime = plan.anime, selectedPoints = plan.selectedPoints, draftOrder = plan.orderedPoints,
            startPointId = plan.orderedPoints.first().id, plan = plan, mode = plan.mode)
    }
    val content = remember(plan) { routeMapContent(plan) }
    PlannerScreen(ui, PlannerActions(onBack = onExit, onCloseRoute = onExit, onStartNavigation = follow)) {
        RouteMap(content, Modifier.fillMaxSize(), it)
    }
}

/** Exercise the saved-trip reader without writing the sample into a persistent Room database. */
@Composable
internal fun StudySavedTrip(plan: TourPlan, onExit: () -> Unit, follow: () -> Unit) {
    val context = LocalContext.current
    val db = remember(context) { Room.inMemoryDatabaseBuilder(context, AnitabiDatabase::class.java).build() }
    DisposableEffect(db) { onDispose { db.close() } }
    val repository = remember(db) { TourRepository(db.tourPlanDao(), Json { ignoreUnknownKeys = true }) }
    var loaded by remember(repository, plan) { mutableStateOf(false) }
    LaunchedEffect(repository, plan) {
        repository.save(plan)
        loaded = true
    }
    if (loaded) SavedTripRoute(repository, plan.id,
        SavedTripActions(onBack = onExit, onResume = { follow() }, onReplan = { follow() }, onAgain = { follow() }))
    else Text("正在准备自建行程")
}

@Composable
internal fun StudyGuidance(plan: TourPlan, step: Int, headingUp: Boolean, turn: (Boolean) -> Unit, exit: () -> Unit) {
    val progress = remember(plan, step) { StudyData.guidance(plan, step) }
    val settings = GuidanceSettings(isVoiceOn = false, isHeadingUp = headingUp, onHeadingUpChange = turn)
    NavigationScreen(plan, progress, NavigationActions(onBack = exit, onStop = exit), settings = settings) { kind, padding, map ->
        NavigationBackground(plan, progress, kind, padding, map, settings.isHeadingUp)
    }
}
