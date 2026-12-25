package cn.anitabi.navigator.core.region

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import java.time.ZoneId

/** The clock that timetables in this region go by, or null where a region spans several. */
fun TerritoryRegion.localZone(): ZoneId? = when (this) {
    TerritoryRegion.JAPAN -> ZoneId.of("Asia/Tokyo")
    TerritoryRegion.MAINLAND_CHINA, TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY -> ZoneId.of("Asia/Shanghai")
    TerritoryRegion.HONG_KONG_SAR -> ZoneId.of("Asia/Hong_Kong")
    TerritoryRegion.MACAO_SAR -> ZoneId.of("Asia/Macau")
    TerritoryRegion.CHINA_TAIWAN -> ZoneId.of("Asia/Taipei")
    TerritoryRegion.OTHER -> null
}

/**
 * The one zone all of [points] keep, so that nine o'clock means nine o'clock there and not at
 * home; null when they keep different ones or a region is not known.
 */
fun localZoneOf(points: Collection<GeoPoint>, classify: (GeoPoint) -> TerritoryRegion?): ZoneId? =
    points.mapTo(mutableSetOf()) { classify(it)?.localZone() }.singleOrNull()
