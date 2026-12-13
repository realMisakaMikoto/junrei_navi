package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.CoordinateSystem
import cn.anitabi.navigator.core.model.TourPlan

/**
 * Why a plan can not be drawn on the WGS-84 map, or null when it can. Plans saved before
 * v0.4 may still hold AMap geometry in GCJ-02; drawing it would put the route hundreds of
 * metres off the base map, so such a plan is refused until it is routed again.
 */
internal fun routeGeometryMismatch(plan: TourPlan): String? {
    if (plan.legs.any { it.provider != plan.mapProvider }) return "Route leg provider does not match the trip"
    val geometryLegs = plan.legs.filter { it.geometry.isNotEmpty() }
    return when {
        geometryLegs.any { it.coordinateSystem != CoordinateSystem.WGS84 } -> "Route geometry must be WGS84"
        geometryLegs.isNotEmpty() && plan.coordinateSystem != CoordinateSystem.WGS84 ->
            "Plan geometry CRS does not match its route legs"
        else -> null
    }
}
