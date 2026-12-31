package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.acceptsLegProvider

/**
 * Structural check only. A consistent trip may still have legs that require Baidu tiles.
 */
internal fun routeGeometryMismatch(plan: TourPlan): String? =
    if (plan.legs.all(plan::acceptsLegProvider)) null else "Route leg provider does not match the trip"
