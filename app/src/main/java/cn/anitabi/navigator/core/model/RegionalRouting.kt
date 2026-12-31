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
 * Who planned a route, or whose rules a trip follows. Rendering rights are checked per leg.
 */
@Serializable
enum class MapProvider {
    GOOGLE,
    /** Read-only compatibility with saved tours planned before the SDK migration. */
    AMAP,

    /** Baidu road and transit legs, including ones saved before direct queries were introduced. */
    BAIDU,

    /** Japanese public transport. Transitous plans it, or Google where the official server asks it. */
    TRANSITOUS,
}

/** Every provider adapter supplies WGS-84. */
@Serializable
enum class CoordinateSystem {
    WGS84,
}

val TerritoryRegion.mapProvider: MapProvider
    get() = when (this) {
        TerritoryRegion.MAINLAND_CHINA,
        TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY -> MapProvider.BAIDU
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
 * Old AMap tours may also contain Baidu legs. New Baidu plans accept only Baidu legs.
 */
internal fun MapProvider.acceptsLegProvider(provider: MapProvider, mode: TravelMode): Boolean =
    provider == this ||
        (this == MapProvider.AMAP && provider == MapProvider.BAIDU) ||
        (this == MapProvider.TRANSITOUS && provider == MapProvider.GOOGLE && mode in PUBLIC_TRANSPORT_MODES)

private val PUBLIC_TRANSPORT_MODES = setOf(TravelMode.TRANSIT, TravelMode.WALK)

/** AMAP is only valid in stored plans, never as a new route destination. */
internal val MapProvider.isDomestic: Boolean get() = this == MapProvider.BAIDU || this == MapProvider.AMAP

/** A saved trip may have legs from different providers. Historical imports sometimes carry
 * the source label but omit the provider (which deserializes as GOOGLE). Never infer rights
 * to draw a line from its CRS, the trip header, or the country visible on the screen. */
internal val TourLeg.requiresBaiduTiles: Boolean
    get() = provider == MapProvider.BAIDU || source.contains("Baidu", ignoreCase = true) || "百度" in source

internal val MapProvider.currentProvider: MapProvider get() = if (this == MapProvider.AMAP) MapProvider.BAIDU else this
