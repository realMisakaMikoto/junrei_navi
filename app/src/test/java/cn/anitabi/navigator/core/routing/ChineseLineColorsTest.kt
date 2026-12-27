package cn.anitabi.navigator.core.routing

import cn.anitabi.navigator.core.model.GeoPoint
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The table is the one the app brings along; the names are what AMap called these rides on 2026-12-26. */
class ChineseLineColorsTest {
    private val table = ChineseLineColors.load { path -> File("src/main/assets/$path").inputStream() }

    @Test
    fun `a line is known by what AMap calls it`() {
        mapOf(
            "地铁2号线" to "2", "地铁1号线八通线" to "1", "地铁10号线内环" to "10", "地铁11号线(机场线)" to "11",
            "地铁昌平线" to "昌平", "首都机场线" to "首都机场", "广佛线" to "广佛", "东铁线" to "东铁", "轨道交通3号线" to "3",
            "市域铁路S3资阳线" to "S3", "广州地铁APM线" to "APM", "有轨电车1号线" to "电车1", "319路" to null, "" to null,
        ).forEach { (name, key) -> assertEquals(name, key, lineKey(name)) }
    }

    @Test
    fun `the same number has the colour of the city the ride is in`() {
        fun color(name: String, from: GeoPoint, to: GeoPoint) = table.colorOf(name, from, to)

        assertEquals("Beijing", "#00529b", color("地铁2号线", GeoPoint(39.94, 116.42), GeoPoint(39.90, 116.36)))
        assertEquals("Shanghai", "#97d700", color("地铁2号线", GeoPoint(31.194, 121.327), GeoPoint(31.232, 121.474)))
        assertEquals("Guangzhou", "#00629b", color("地铁2号线", GeoPoint(22.99, 113.27), GeoPoint(23.13, 113.26)))
        assertEquals("Foshan, beside it", "#c10230", color("地铁2号线", GeoPoint(22.99, 113.26), GeoPoint(22.99, 113.10)))
        assertEquals("the city in the name counts more", "#c10230", color("佛山地铁2号线", GeoPoint(22.99, 113.26), GeoPoint(22.995, 113.255)))
        assertEquals("Hong Kong, in simplified signs", "#53b7e8", color("东铁线", GeoPoint(22.38, 114.19), GeoPoint(22.28, 114.165)))
        assertEquals("the airport line", "#9b91b1", color("首都机场线", GeoPoint(40.05, 116.61), GeoPoint(39.94, 116.42)))
    }

    @Test
    fun `line 1 is red in Shanghai and blue in Nanjing on the same trip`() {
        fun color(name: String, from: GeoPoint, to: GeoPoint) = table.colorOf(name, from, to)

        assertEquals("#e4002b", color("地铁1号线", GeoPoint(31.233, 121.473), GeoPoint(31.249, 121.456)))
        assertEquals("#00a2df", color("地铁1号线", GeoPoint(32.087, 118.797), GeoPoint(32.061, 118.783)))
        assertEquals("#a513c0", color("地铁4号线", GeoPoint(32.061, 118.783), GeoPoint(32.060, 118.795)))
    }

    @Test
    fun `what the table does not know has no colour`() {
        val tokyo = GeoPoint(35.68, 139.77)
        assertNull(table.colorOf("地铁2号线", tokyo, tokyo))
        assertNull(table.colorOf("地铁99号线", GeoPoint(39.94, 116.42), GeoPoint(39.90, 116.36)))
        assertNull("half of the ride is elsewhere", table.colorOf("地铁2号线", GeoPoint(39.94, 116.42), tokyo))
        assertNull(ChineseLineColors.NONE.colorOf("地铁2号线", tokyo, tokyo))
    }

    @Test
    fun `a table that is damaged costs the colours and nothing else`() {
        val beijing = GeoPoint(39.94, 116.42)
        assertNull(ChineseLineColors.load { throw IOException("gone") }.colorOf("地铁2号线", beijing, beijing))
        val rows = "# note\n2\t北京\t#00529b\t39.8\t116.3\tx\t116.5\n2\t北京\tblue\t39.8\t116.3\t40.0\t116.5\n2\t北京\n1\t北京\t#A12830\t39.8\t116.3\t40.0\t116.5\n"
        val damaged = ChineseLineColors.load { rows.byteInputStream() }
        assertNull(damaged.colorOf("地铁2号线", beijing, beijing))
        assertEquals("#a12830", damaged.colorOf("地铁1号线", beijing, beijing))
    }

    @Test
    fun `every row of the table can be read`() {
        val rows = File("src/main/assets/${ChineseLineColors.ASSET_PATH}").readLines().filterNot { it.startsWith("#") }
        assertTrue(rows.size > 400)
        rows.forEach { row ->
            val (key, city, color) = row.split('\t')
            val (south, west, north, east) = row.split('\t').drop(3).map(String::toDouble)
            val middle = GeoPoint((south + north) / 2, (west + east) / 2)
            assertTrue(row, color.matches(Regex("#[0-9a-f]{6}")) && key.isNotBlank() && south <= north && west <= east)
            val name = if (key.startsWith("电车")) "${city}有轨电车${key.removePrefix("电车")}号线" else "${city}地铁${key}号线"
            if (key.last().isDigit()) assertTrue(row, table.colorOf(name, middle, middle) != null)
        }
    }
}
