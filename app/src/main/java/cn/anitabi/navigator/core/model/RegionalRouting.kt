package cn.anitabi.navigator.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class TerritoryRegion {
    MAINLAND_CHINA,
    CHINA_OFFICIAL_MAP_ONLY,
    HONG_KONG_SAR,
    MACAO_SAR,
    CHINA_TAIWAN,
    JAPAN,
    OTHER,
}

/**
 * Who planned a route, or whose rules a trip follows. The app draws every route on its one WGS-84 map.
 */
@Serializable
enum class MapProvider {
    GOOGLE,
    AMAP,

    /** Baidu road and transit legs, including ones saved before direct queries were introduced. */
    BAIDU,

    /** Japanese public transport. Transitous plans it, or Google where the official server asks it. */
    TRANSITOUS,
}

/** AMap's GCJ-02 shapes are converted as they arrive, so the rest of the app only ever sees WGS-84. */
@Serializable
enum class CoordinateSystem {
    WGS84,
}

val TerritoryRegion.mapProvider: MapProvider
    get() = when (this) {
        TerritoryRegion.MAINLAND_CHINA,
        TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY -> MapProvider.AMAP
        TerritoryRegion.HONG_KONG_SAR,
        TerritoryRegion.MACAO_SAR,
        TerritoryRegion.CHINA_TAIWAN,
        TerritoryRegion.JAPAN,
        TerritoryRegion.OTHER -> MapProvider.GOOGLE
    }


/**
 * Every leg of a trip comes from the trip's provider, except that Baidu may have planned any leg
 * where AMap is expected, and Google may have planned a ride or walk of Japanese public transport.
 */
fun TourPlan.acceptsLegProvider(leg: TourLeg): Boolean = mapProvider.acceptsLegProvider(leg.provider, leg.mode)

/**
 * Whether a leg planned by [provider] in [mode] may belong to a trip expected from this provider.
 * Baidu is only ever a leg source for a mainland trip whose provider remains AMap.
 */
internal fun MapProvider.acceptsLegProvider(provider: MapProvider, mode: TravelMode): Boolean =
    provider == this ||
        (this == MapProvider.AMAP && provider == MapProvider.BAIDU) ||
        (this == MapProvider.TRANSITOUS && provider == MapProvider.GOOGLE && mode in PUBLIC_TRANSPORT_MODES)

private val PUBLIC_TRANSPORT_MODES = setOf(TravelMode.TRANSIT, TravelMode.WALK)
