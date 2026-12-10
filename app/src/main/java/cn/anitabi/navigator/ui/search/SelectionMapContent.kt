package cn.anitabi.navigator.ui.search

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import cn.anitabi.navigator.core.model.mapProvider

/**
 * Which map a set of selected spots can use. Spots are grouped by region; a set that
 * spans both maps, or holds a spot no region claims, never defaults to either map.
 */
internal fun resolveSearchMapProvider(
    points: List<PilgrimagePoint>,
    classifyTerritory: (GeoPoint) -> TerritoryRegion?,
): MapProvider? = resolveSearchMapContent(points, classifyTerritory, null).provider

internal data class SearchMapContent(
    val provider: MapProvider?,
    val points: List<PilgrimagePoint>,
    val providerChoices: Set<MapProvider>,
)

internal fun resolveSearchMapContent(
    points: List<PilgrimagePoint>,
    classifyTerritory: (GeoPoint) -> TerritoryRegion?,
    selectedProvider: MapProvider?,
): SearchMapContent {
    val groups = points.groupBy { classifyTerritory(it.coordinate)?.mapProvider }
    val providers = groups.keys.filterNotNull().toSet()
    val provider = selectedProvider?.takeIf { it in providers }
        ?: providers.singleOrNull()?.takeIf { null !in groups }
    return SearchMapContent(
        provider = provider,
        points = if (provider == null) emptyList() else groups[provider].orEmpty(),
        providerChoices = if (groups.size > 1) providers else emptySet(),
    )
}

/** AMap is only usable once its region data is loaded and the user agreed to its privacy policy. */
internal fun availableSearchMapProvider(
    provider: MapProvider?,
    amapRegionDataReady: Boolean,
    amapPrivacyAndKeyReady: Boolean,
): MapProvider? = when (provider) {
    MapProvider.AMAP -> provider.takeIf { amapRegionDataReady && amapPrivacyAndKeyReady }
    MapProvider.GOOGLE -> provider
    null -> null
}

internal fun MapProvider.searchMapLabel(): String = when (this) {
    MapProvider.GOOGLE -> "Google 地图"
    MapProvider.AMAP -> "高德地图"
}
