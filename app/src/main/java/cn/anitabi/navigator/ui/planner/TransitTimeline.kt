package cn.anitabi.navigator.ui.planner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.DirectionsBus
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.EndPolicy
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.model.TravelMode

@Composable
internal fun TransitJourneySummaryCard(plan: TourPlan) {
    val transitLegs = plan.legs.mapNotNull(TourLeg::transit)
    val firstTransit = transitLegs.firstOrNull()
    val lastTransit = transitLegs.lastOrNull()
    val departure = plan.departureTime ?: firstTransit?.departureTime
    val arrival = plan.arrivalTime ?: lastTransit?.arrivalTime
    val walkingDistance = plan.legs.filter { it.mode == TravelMode.WALK }.sumOf(TourLeg::distanceMeters)
    val lineLabels = transitLegs.mapNotNull { transit ->
        transit.line?.takeIf(String::isNotBlank) ?: transitVehicleLabel(transit.vehicleMode)
    }.distinct()
    val largeText = LocalDensity.current.fontScale >= 1.5f
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Rounded.DirectionsBus,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 12.dp),
                ) {
                    Text(
                        "公交路线",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        if (departure != null || arrival != null) {
                            "${formatTransitTime(departure, firstTransit?.departureTimeZone)} → " +
                                formatTransitTime(arrival, lastTransit?.arrivalTimeZone)
                        } else {
                            "完整步行与换乘行程"
                        },
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 14.dp),
            )
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    maxItemsInEachRow = if (maxWidth < 440.dp || largeText) 2 else 4,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LightSummaryValue(
                        formatDuration(plan.estimatedDurationSeconds),
                        "总用时",
                        Modifier.weight(1f),
                    )
                    LightSummaryValue("${plan.orderedPoints.size} 站", "巡礼点", Modifier.weight(1f))
                    LightSummaryValue("${transitLegs.size} 段", "乘车", Modifier.weight(1f))
                    LightSummaryValue(formatDistance(walkingDistance), "步行", Modifier.weight(1f))
                }
            }
            Text(
                "${transitPreferenceLabel(plan.transitRoutingPreference)} · " +
                    transitTravelModesLabel(plan.transitTravelModes),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
            if (lineLabels.isNotEmpty()) {
                Text(
                    "途经 ${lineLabels.take(5).joinToString(" · ")}" +
                        if (lineLabels.size > 5) " 等 ${lineLabels.size} 条线路" else "",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal data class TransitJourneySection(
    val legs: List<TourLeg>,
    val destinationPointId: String?,
)

internal fun groupTransitJourneySections(legs: List<TourLeg>): List<TransitJourneySection> {
    val result = mutableListOf<TransitJourneySection>()
    val pending = mutableListOf<TourLeg>()
    legs.forEach { leg ->
        pending += leg
        if (leg.destinationPointId != null) {
            result += TransitJourneySection(pending.toList(), leg.destinationPointId)
            pending.clear()
        }
    }
    if (pending.isNotEmpty()) result += TransitJourneySection(pending.toList(), null)
    return result
}

@Composable
internal fun TransitJourneyTimeline(
    sections: List<TransitJourneySection>,
    plan: TourPlan,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(vertical = 6.dp)) {
            sections.forEachIndexed { index, section ->
                val destination = section.destinationPointId?.let { pointId ->
                    plan.selectedPoints.firstOrNull { it.id == pointId }?.name
                } ?: if (index == sections.lastIndex && plan.endPolicy == EndPolicy.RETURN_TO_START) {
                    "返回起点"
                } else {
                    "下一巡礼点"
                }
                if (index > 0) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(start = 60.dp),
                    )
                }
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.size(32.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                "${index + 1}",
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                    ) {
                        Text(
                            "前往 $destination",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "${formatDuration(section.legs.sumOf(TourLeg::durationSeconds))} · " +
                                formatDistance(section.legs.sumOf(TourLeg::distanceMeters)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                section.legs.forEachIndexed { legIndex, leg ->
                    TransitTimelineLegRow(
                        leg = leg,
                        showConnector = !(index == sections.lastIndex && legIndex == section.legs.lastIndex),
                    )
                }
            }
        }
    }
}

@Composable
internal fun TransitTimelineLegRow(
    leg: TourLeg,
    showConnector: Boolean,
) {
    val transit = leg.transit
    val walking = leg.mode == TravelMode.WALK
    val walkingInstruction = leg.steps.firstOrNull()?.instruction?.takeIf(String::isNotBlank)
    val stopLabel = transit?.let {
        listOfNotNull(it.departureStop, it.arrivalStop).joinToString(" → ").takeIf(String::isNotBlank)
    }
    val hasExtraDetails = if (walking) {
        walkingInstruction.orEmpty().length > 64
    } else {
        transit != null && (
            transit.departurePlatform != null ||
                transit.arrivalPlatform != null ||
                transit.intermediateStops.isNotEmpty() ||
                stopLabel.orEmpty().length > 64
            )
    }
    var expanded by remember(leg) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.TopCenter,
        ) {
            if (showConnector) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(50),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (walking) Icons.AutoMirrored.Rounded.DirectionsWalk else Icons.Rounded.DirectionsBus,
                        contentDescription = null,
                        tint = if (walking) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp, bottom = 16.dp),
        ) {
            Text(
                if (walking) "步行接驳" else transit?.let { it.line ?: transitVehicleLabel(it.vehicleMode) }
                    ?: "公共交通",
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            if (walking) {
                Text(
                    "约 ${formatDuration(leg.durationSeconds)} · ${formatDistance(leg.distanceMeters)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                walkingInstruction?.let { instruction ->
                    Text(
                        instruction,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (transit != null) {
                val departure = formatTransitTime(transit.departureTime, transit.departureTimeZone)
                val arrival = formatTransitTime(transit.arrivalTime, transit.arrivalTimeZone)
                Text(
                    "$departure → $arrival · ${formatDuration(leg.durationSeconds)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                transit.direction?.takeIf(String::isNotBlank)?.let {
                    Text("开往 $it", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                stopLabel?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                transit.stopCount?.let {
                    Text("途经 $it 站", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (expanded) {
                    transit.departurePlatform?.let {
                        Text("上车站台：$it", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    transit.arrivalPlatform?.let {
                        Text("下车站台：$it", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    transit.intermediateStops.takeIf { it.isNotEmpty() }?.let { stops ->
                        Text(
                            "中途站：${stops.joinToString(" → ")}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (transit.cancelled) {
                    Text(
                        "该班次已取消，需要重新查询",
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                } else if (transit.realtime) {
                    Text(
                        "含实时信息",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            } else {
                Text(
                    "约 ${formatDuration(leg.durationSeconds)} · ${formatDistance(leg.distanceMeters)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (hasExtraDetails) {
                TextButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 6.dp),
                ) {
                    Text(if (expanded) "收起详情" else "查看详情")
                    Icon(
                        if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .size(18.dp),
                    )
                }
            }
        }
    }
}

internal fun transitVehicleLabel(vehicleMode: String): String {
    val normalized = vehicleMode.uppercase()
    return when {
        "SUBWAY" in normalized || "METRO" in normalized -> "地铁"
        "TRAM" in normalized || "LIGHT_RAIL" in normalized -> "有轨电车"
        "RAIL" in normalized || "TRAIN" in normalized -> "铁路"
        "BUS" in normalized -> "公交"
        "FERRY" in normalized -> "轮渡"
        else -> "公共交通"
    }
}

internal fun googleRouteBetaNotice(mode: TravelMode): String? = when (mode) {
    TravelMode.WALK, TravelMode.BIKE ->
        "Google 地图的步行和骑行路线仍为测试版，请以现场道路和交通规则为准。"
    TravelMode.DRIVE, TravelMode.TRANSIT -> null
}
