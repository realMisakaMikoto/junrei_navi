package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.isWalkedTransit
import cn.anitabi.navigator.core.model.routeProvider
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.Shapes
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.settings.tryOpen

private const val TRANSITOUS_SOURCES_URL = "https://transitous.org/sources/"
private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
private val LINK_ICON = 16.dp

/** One of the services a route comes from, and the page with its terms where its licence asks for the link. */
internal data class RouteCredit(val text: String, val url: String? = null)

/**
 * Everybody the route shown comes from, each named once, the trip's own provider first. Transitous
 * plans rides in Japan from open timetables and OpenStreetMap; Google may have planned some of them,
 * all of them, or only the walks that join them.
 */
internal fun routeCredits(plan: TourPlan): List<RouteCredit> {
    plan.externalMap?.let { return listOf(RouteCredit(ExternalMapCopy.plannedBy(it))) }
    if (plan.isWalkedTransit) return creditsOf(plan.routeProvider)
    val planners = plan.legs.filter { it.from != it.to }.mapTo(mutableSetOf()) { it.provider }
    if (planners.isEmpty()) return creditsOf(plan.mapProvider)
    return planners.sortedByDescending { it == plan.mapProvider }.flatMap(::creditsOf)
}

private fun creditsOf(provider: MapProvider): List<RouteCredit> = when (provider) {
    MapProvider.GOOGLE -> listOf(RouteCredit(NavigationCopy.SOURCE_GOOGLE))
    MapProvider.AMAP -> listOf(RouteCredit(NavigationCopy.SOURCE_AMAP))
    MapProvider.BAIDU -> listOf(RouteCredit(NavigationCopy.SOURCE_BAIDU))
    MapProvider.TRANSITOUS -> listOf(
        RouteCredit(NavigationCopy.SOURCE_TRANSITOUS, TRANSITOUS_SOURCES_URL),
        RouteCredit(SettingsCopy.SOURCE_OSM, OSM_COPYRIGHT_URL),
    )
}

/** The credits of the route a card shows; one with terms to read opens their page. */
@Composable
internal fun RouteCredits(plan: TourPlan, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        routeCredits(plan).forEach { credit ->
            if (credit.url != null) CreditLink(credit.text, credit.url) else CreditLine(credit.text)
        }
    }
}

/**
 * Google allows its name neither to be cut nor to be broken in two. It fits even in the largest
 * text; on a card narrower than any phone's it reaches into the margin instead.
 */
@Composable
private fun CreditLine(text: String) {
    Text(
        text,
        color = LocalAppColors.current.inkMuted,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Visible,
    )
}

@Composable
private fun CreditLink(text: String, url: String) {
    val c = LocalAppColors.current
    val uriHandler = LocalUriHandler.current
    var isStuck by rememberSaveable(url) { mutableStateOf(false) }
    Row(
        Modifier
            .heightIn(min = Size.touch)
            .clip(Shapes.badge)
            .clickable(role = Role.Button) { isStuck = !uriHandler.tryOpen(url) }
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f, fill = false)) {
            Text(text, color = c.inkMuted, style = MaterialTheme.typography.bodySmall)
            // A phone without a browser has nowhere to show the page, and says so where it was tapped.
            if (isStuck) Text(SettingsCopy.NO_WEB_APP, color = c.inkMuted, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(Space.xs))
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = c.inkFaint, modifier = Modifier.size(LINK_ICON))
    }
}
