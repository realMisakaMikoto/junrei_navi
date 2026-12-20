package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.acceptsLegProvider

/**
 * Why a plan can not be drawn on the WGS-84 map, or null when it can. The routes API returns every
 * shape in WGS-84 and routes are never saved, so only a leg from another provider is refused.
 */
internal fun routeGeometryMismatch(plan: TourPlan): String? =
    if (plan.legs.all(plan::acceptsLegProvider)) null else "Route leg provider does not match the trip"
