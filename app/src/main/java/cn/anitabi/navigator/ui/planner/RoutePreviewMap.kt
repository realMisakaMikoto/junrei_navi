package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.ui.map.RouteMap
import cn.anitabi.navigator.ui.map.routeMapContent

/** Route map for a planned route; a route whose map and coordinates disagree is not drawn. */
@Composable
fun RoutePreviewMap(
    plan: TourPlan,
    modifier: Modifier = Modifier,
    currentLocation: GeoPoint? = null,
    followCurrentLocation: Boolean = false,
    padding: PaddingValues = PaddingValues(),
) {
    val content = remember(plan) { routeMapContent(plan) }
    RouteMap(content, modifier, padding, currentLocation, followCurrentLocation)
}
