package cn.anitabi.navigator.core.region

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LocalZoneTest {
    private val north = GeoPoint(1.0, 1.0)
    private val south = GeoPoint(2.0, 2.0)

    @Test
    fun `each region that keeps one clock has a zone the phone knows`() {
        for (region in TerritoryRegion.entries - TerritoryRegion.OTHER) {
            assertNotNull(region.name, region.localZone())
        }
        assertEquals(ZoneId.of("Asia/Tokyo"), TerritoryRegion.JAPAN.localZone())
        assertNull(TerritoryRegion.OTHER.localZone())
    }

    @Test
    fun `places in one zone share it even across regions`() {
        assertEquals(ZoneId.of("Asia/Tokyo"), localZoneOf(listOf(north, south)) { TerritoryRegion.JAPAN })
        val mainland = localZoneOf(listOf(north, south)) {
            if (it == north) TerritoryRegion.MAINLAND_CHINA else TerritoryRegion.CHINA_OFFICIAL_MAP_ONLY
        }
        assertEquals(ZoneId.of("Asia/Shanghai"), mainland)
    }

    @Test
    fun `places in different or unknown zones share none`() {
        assertNull(localZoneOf(listOf(north, south)) { if (it == north) TerritoryRegion.JAPAN else TerritoryRegion.CHINA_TAIWAN })
        assertNull(localZoneOf(listOf(north, south)) { if (it == north) TerritoryRegion.JAPAN else null })
        assertNull(localZoneOf(listOf(north)) { TerritoryRegion.OTHER })
        assertNull(localZoneOf(emptyList()) { TerritoryRegion.JAPAN })
    }
}
