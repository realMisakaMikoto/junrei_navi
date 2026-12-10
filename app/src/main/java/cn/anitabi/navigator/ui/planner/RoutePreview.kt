package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.navigation.GoogleMapsTransitLauncher
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TransitExecutionStrategy
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.core.routing.isAmapExternalFallback
import cn.anitabi.navigator.ui.theme.MapSurfaceTheme

@Composable
internal fun RoutePreviewScreen(
    state: PlannerUiState,
    plan: TourPlan,
    onBack: () -> Unit,
    onMove: (Int, Int) -> Unit,
    onApplyOrder: () -> Unit,
    onUseAmapExternalFallback: () -> Unit,
    onStartNavigation: () -> Unit,
) {
    val transitSections = remember(plan.legs) { groupTransitJourneySections(plan.legs) }
    MapSurfaceTheme {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            PlannerTopBar(title = "路线预览", onBack = onBack)
            BoxWithConstraints(modifier = Modifier.weight(1f)) {
                val widthClass = plannerWidthClass(maxWidth)
                val useTwoPane = widthClass != PlannerWidthClass.Compact || maxWidth > maxHeight
                val availableHeight = maxHeight
                if (useTwoPane) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        RoutePreviewMap(
                            plan = plan,
                            modifier = Modifier
                                .weight(if (widthClass == PlannerWidthClass.Expanded) 1.35f else 1f)
                                .fillMaxHeight(),
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .background(MaterialTheme.colorScheme.outlineVariant),
                        )
                        RoutePreviewDetails(
                            state = state,
                            plan = plan,
                            transitSections = transitSections,
                            onMove = onMove,
                            onApplyOrder = onApplyOrder,
                            onUseAmapExternalFallback = onUseAmapExternalFallback,
                            onStartNavigation = onStartNavigation,
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 520.dp)
                                .fillMaxHeight(),
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        RoutePreviewMap(
                            plan = plan,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height((availableHeight * 0.42f).coerceIn(120.dp, 300.dp)),
                        )
                        RoutePreviewDetails(
                            state = state,
                            plan = plan,
                            transitSections = transitSections,
                            onMove = onMove,
                            onApplyOrder = onApplyOrder,
                            onUseAmapExternalFallback = onUseAmapExternalFallback,
                            onStartNavigation = onStartNavigation,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
internal fun RoutePreviewDetails(
    state: PlannerUiState,
    plan: TourPlan,
    transitSections: List<TransitJourneySection>,
    onMove: (Int, Int) -> Unit,
    onApplyOrder: () -> Unit,
    onStartNavigation: () -> Unit,
    modifier: Modifier = Modifier,
    onUseAmapExternalFallback: () -> Unit = {},
    onOpenGoogleMaps: ((UnavailableRouteSegment) -> Boolean)? = null,
) {
    val context = LocalContext.current
    val amapExternalFallback = plan.isAmapExternalFallback()
    val transitPresentation = plannerTransitPresentation(
        mode = plan.mode,
        executionStrategy = plan.executionStrategy,
    )
    val googleMapsLauncher = remember(context) { GoogleMapsTransitLauncher(context) }
    var googleMapsLaunchFailed by remember(state.unavailableRouteSegment) { mutableStateOf(false) }
    val openGoogleMaps = onOpenGoogleMaps ?: { segment: UnavailableRouteSegment ->
        googleMapsLauncher.launch(segment.origin.coordinate, segment.destination.coordinate)
    }
    var showUnavailableRouteDetails by remember(state.unavailableRouteSegment) { mutableStateOf(false) }
    val startLocked = state.draftOrder.firstOrNull()?.id == state.startPointId
    val endLocked = state.endPolicy == EndPolicy.FIXED
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .testTag("route-preview-details"),
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                if (amapExternalFallback) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("planner-amap-fallback-notice"),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                "高德地图 · 仅按当前顺序分段",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "此方案不含路线详情、距离或预计时间，也不会调用 Google 或路线后端；" +
                                    "开始后将按当前顺序逐段打开设备上的高德地图。",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                } else if (transitPresentation.showExternalProviderMessage) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                "日本公交 · 外部 Google 地图",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "$EXTERNAL_JAPAN_TRANSIT_PROVIDER_MESSAGE。此处只显示巡礼点访问顺序。",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                } else if (transitPresentation.showRouteEstimateSummary) {
                    if (plan.mode == TravelMode.TRANSIT) {
                        TransitJourneySummaryCard(plan)
                    } else {
                        RouteSummary(plan)
                    }
                }
            }
            state.errorMessage?.let { message ->
                item {
                    PlannerErrorCard(
                        message = message,
                        unavailableRouteSegment = state.unavailableRouteSegment,
                        onShowDetails = { showUnavailableRouteDetails = true },
                        showAmapExternalFallback = state.amapExternalFallbackAvailable,
                        onUseAmapExternalFallback = onUseAmapExternalFallback,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                }
            }
            googleRouteBetaNotice(plan.mode).takeIf { plan.mapProvider == MapProvider.GOOGLE }?.let { notice ->
                item {
                    Text(
                        notice,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (transitPresentation.showTransitJourneyDetails && !amapExternalFallback) {
                item {
                    Column {
                        Text(
                            "公交行程",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "按顺序查看步行、乘车与到站信息",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
                        )
                        TransitJourneyTimeline(
                            sections = transitSections,
                            plan = plan,
                        )
                    }
                }
            }
            item {
                Column(modifier = Modifier.padding(top = 8.dp)) {
                    Text(
                        "巡礼点顺序",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "长按拖动；读屏用户可使用上移、下移动作",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            itemsIndexed(state.draftOrder, key = { _, point -> point.id }) { index, point ->
                val locked = (startLocked && index == 0) ||
                    (endLocked && index == state.draftOrder.lastIndex)
                val canMoveUp = !locked && index > 0 && !(startLocked && index == 1)
                val canMoveDown = !locked && index < state.draftOrder.lastIndex &&
                    !(endLocked && index == state.draftOrder.lastIndex - 1)
                ReorderPointCard(
                    point = point,
                    index = index,
                    locked = locked,
                    canMoveUp = canMoveUp,
                    canMoveDown = canMoveDown,
                    onMove = onMove,
                )
            }
            item {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(
                        if (plan.mapProvider == MapProvider.AMAP) "高德地图" else "Google Maps",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    plan.attribution.forEach { attribution ->
                        Text(
                            attribution,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
        PlannerBottomAction(
            onClick = if (state.orderChanged) onApplyOrder else onStartNavigation,
            enabled = !state.isLoading && state.restoredNavigationState !in setOf(
                cn.anitabi.navigator.core.model.NavigationState.COMPLETED,
                cn.anitabi.navigator.core.model.NavigationState.ENDED,
            ),
            label = when {
                state.restoredNavigationState == cn.anitabi.navigator.core.model.NavigationState.COMPLETED -> "这次巡礼已完成"
                state.restoredNavigationState == cn.anitabi.navigator.core.model.NavigationState.ENDED -> "这次巡礼已结束"
                state.isLoading && amapExternalFallback -> "正在更新分段顺序"
                state.isLoading -> "正在重新生成路线"
                state.orderChanged && amapExternalFallback -> "按此顺序更新分段"
                state.orderChanged -> "按此顺序重新生成"
                amapExternalFallback -> "开始高德分段导航"
                plan.executionStrategy == TransitExecutionStrategy.EXTERNAL_GOOGLE_MAPS_JAPAN ->
                    "开始日本公交行程"
                plan.mode == TravelMode.TRANSIT -> "开始公交行程"
                else -> "开始连续导航"
            },
            isLoading = state.isLoading,
            icon = if (state.orderChanged) Icons.Rounded.Route else null,
        )
    }

    if (showUnavailableRouteDetails) {
        state.unavailableRouteSegment?.let { segment ->
            UnavailableRouteDetailsSheet(
                segment = segment,
                onDismiss = { showUnavailableRouteDetails = false },
                googleMapsLaunchFailed = googleMapsLaunchFailed,
                onOpenGoogleMaps = {
                    googleMapsLaunchFailed = !openGoogleMaps(segment)
                },
            )
        }
    }
}
