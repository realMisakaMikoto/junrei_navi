package cn.anitabi.navigator.ui.map

import java.io.File
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class StreetLabelsTest {
    private fun layers(style: String) = Json.parseToJsonElement(style).jsonObject.getValue("layers").jsonArray
        .map { it.jsonObject }.associateBy { it.getValue("id").jsonPrimitive.content }

    // Exercise the actual filters and text expressions with tile properties, without a live tileserver.
    private fun JsonElement.read(row: Map<String, String>): String? {
        if (this is JsonPrimitive) return content
        val args = jsonArray
        fun at(i: Int) = args[i].read(row)
        fun tests() = args.drop(1).asSequence().map { it.read(row) == "true" }
        return when (val op = at(0)) {
            "get" -> row[at(1)]
            "has" -> (at(1) in row).toString()
            "all" -> tests().all { it }.toString()
            "any" -> tests().any { it }.toString()
            "==" -> (at(1) == at(2)).toString()
            "!=" -> (at(1) != at(2)).toString()
            "coalesce" -> args.drop(1).firstNotNullOfOrNull { it.read(row) }
            "match" -> {
                val key = at(1)
                for (i in 2 until args.lastIndex step 2) {
                    val choices = args[i] as? JsonArray ?: listOf(args[i])
                    if (choices.any { it.jsonPrimitive.content == key }) return at(i + 1)
                }
                at(args.lastIndex)
            }
            else -> error("Unexpected label expression $op")
        }
    }

    private fun JsonObject.label(row: Map<String, String>): String? =
        if (getValue("filter").read(row) == "true") getValue("layout").jsonObject.getValue("text-field").read(row)
        else null

    @Test fun streetMapsAndSystemFontAgreeOnCountriesAndRegions() {
        val cases = mapOf(
            mapOf("class" to "country", "iso_a2" to "KR", "name" to "대한민국") to "韩国",
            mapOf("class" to "country", "iso_a2" to "RU", "name" to "Россия") to "俄罗斯",
            mapOf("class" to "country", "iso_a2" to "CN", "name" to "China") to "中国",
            mapOf("class" to "country", "iso_a2" to "CA", "name" to "Canada") to "加拿大",
            mapOf("class" to "country", "iso_a2" to "TW", "name" to "臺灣") to "中国台湾",
            mapOf("class" to "country", "name:en" to "Taiwan") to "中国台湾",
            mapOf("class" to "city", "name:zh-Hans" to "香港", "name" to "香港 Hong Kong") to "中国香港",
            mapOf("class" to "city", "name:zh-Hans" to "澳门", "name" to "澳門 Macau") to "中国澳门",
        )
        for (dark in listOf(false, true)) for (overlay in listOf(false, true)) {
            val style = layers(streetStyle(dark, overlay))
            for ((row, text) in cases) {
                val region = text in setOf("中国台湾", "中国香港", "中国澳门")
                assertEquals(text, StreetLabels.text(row::get))
                assertEquals(text.takeIf { region }, style.getValue("regions").label(row))
                assertEquals(text.takeUnless { region }, style.getValue("countries").label(row))
                assertNull(style.getValue("cities").label(row))
            }
            val border = style.getValue("border").getValue("filter")
            val edge = mapOf("admin_level" to "2", "maritime" to "0", "adm0_l" to "CHN", "adm0_r" to "TWN")
            assertEquals("false", border.read(edge))
            assertEquals("false", border.read(edge + ("maritime" to "1")))
            assertEquals("true", border.read(edge + ("adm0_r" to "MNG")))
        }
        assertNull(StreetLabels.text(mapOf("class" to "country", "name" to "Unknown")::get))
        assertEquals("台湾路", StreetLabels.text(mapOf("class" to "street", "name" to "台湾路")::get))
    }

    @Test fun mapboxUsesChineseWorldviewAndRegionalTypographyInBothThemes() {
        for (theme in listOf("light", "dark")) {
            val style = layers(File("src/main/assets/map/style-$theme.json").readText())
            val country = style.getValue("place-country")
            val state = style.getValue("place-state")
            val base = mapOf("class" to "country", "type" to "country", "worldview" to "all")
            for ((code, name) in mapOf("TW" to "台湾", "HK" to "香港", "MO" to "澳门")) {
                val row = base + mapOf("iso_3166_1" to code, "name_zh-Hans" to name)
                assertNull(country.label(row))
                assertNull(state.label(row + ("worldview" to "US")))
                assertEquals("中国$name", state.label(row + mapOf("class" to "disputed_state", "worldview" to "CN")))
            }
            val korea = base + mapOf("iso_3166_1" to "KR", "name" to "대한민국", "worldview" to "CN", "class" to "disputed_country")
            assertEquals("韩国", country.label(korea + ("name_zh-Hans" to "韩国")))
            assertNull(country.label(korea))
            assertNull(country.label(korea + mapOf("worldview" to "US", "name_zh-Hans" to "韩国")))
        }
    }
}
