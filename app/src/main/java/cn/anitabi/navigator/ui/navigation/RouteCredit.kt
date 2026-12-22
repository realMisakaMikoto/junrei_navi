package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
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

private const val TRANSITOUS_SOURCES_URL = "https://transitous.org/sources/"
private const val OSM_COPYRIGHT_URL = "https://www.openstreetmap.org/copyright"
private val LINK_ICON = 16.dp

/** One of the services a route comes from, and the page with its terms where its licence asks for the link. */
internal data class RouteCredit(val text: String, val url: String? = null)

/**
 * Everybody the route shown comes from, each named once. Transitous plans the rides from open
 * timetables and OpenStreetMap; Google may have planned the walks that join them.
 */
internal fun routeCredits(plan: TourPlan): List<RouteCredit> {
    plan.externalMap?.let { return listOf(RouteCredit(ExternalMapCopy.plannedBy(it))) }
    if (plan.isWalkedTransit) return creditsOf(plan.routeProvider)
    val joinsWalks = plan.legs.any { it.provider == MapProvider.GOOGLE && it.from != it.to }
    return (creditsOf(plan.mapProvider) + if (joinsWalks) creditsOf(MapProvider.GOOGLE) else emptyList()).distinct()
}

private fun creditsOf(provider: MapProvider): List<RouteCredit> = when (provider) {
    MapProvider.GOOGLE -> listOf(RouteCredit(NavigationCopy.SOURCE_GOOGLE))
    MapProvider.AMAP -> listOf(RouteCredit(NavigationCopy.SOURCE_AMAP))
    MapProvider.TRANSITOUS -> listOf(
        RouteCredit(NavigationCopy.SOURCE_TRANSITOUS, TRANSITOUS_SOURCES_URL),
        RouteCredit(SettingsCopy.SOURCE_OSM, OSM_COPYRIGHT_URL),
    )
}

/** The credits at the end of a card with a route in it; one with terms to read opens their page. */
@Composable
internal fun RouteCredits(plan: TourPlan, modifier: Modifier = Modifier) {
    val c = LocalAppColors.current
    Column(modifier.fillMaxWidth()) {
        routeCredits(plan).forEach { credit ->
            if (credit.url != null) {
                CreditLink(credit.text, credit.url)
            } else {
                Text(
                    credit.text,
                    color = c.inkMuted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = Space.xs),
                )
            }
        }
    }
}

@Composable
private fun CreditLink(text: String, url: String) {
    val c = LocalAppColors.current
    val uriHandler = LocalUriHandler.current
    Row(
        Modifier
            .heightIn(min = Size.touch)
            .clip(Shapes.badge)
            // A phone without a browser has nowhere to show the page; the credit itself is still read here.
            .clickable(role = Role.Button) { runCatching { uriHandler.openUri(url) } },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = c.inkMuted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(Space.xs))
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = c.inkFaint, modifier = Modifier.size(LINK_ICON))
    }
}
