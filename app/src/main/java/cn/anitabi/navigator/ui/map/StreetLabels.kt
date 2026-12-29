package cn.anitabi.navigator.ui.map

import java.util.Locale
import kotlinx.serialization.json.Json

/** The same labels drive MapLibre placement, snapshots and the Android system-font overlay. */
internal object StreetLabels {
    // OpenMapTiles can label a region as a country or a city. Only match whole place names.
    private val regions = mapOf(
        "中国台湾" to listOf("TW", "台湾", "台灣", "臺灣", "台湾省", "臺灣省", "中国台湾", "Taiwan"),
        "中国香港" to listOf("HK", "香港", "中国香港", "香港特别行政区", "Hong Kong", "香港 Hong Kong"),
        "中国澳门" to listOf("MO", "澳门", "澳門", "中国澳门", "澳门特别行政区", "Macau", "Macao", "澳門 Macau"),
    )
    private val regionNames = regions.flatMap { (label, keys) -> keys.map { it to label } }.toMap()
    private val placeFields = listOf("name:zh-Hans", "name:zh", "name:en", "name")

    // Some tiles have only an endonym or multiple names separated by slashes in name:zh.
    // Use the device's Simplified Chinese locale data, independent of the device language.
    private val countries = Locale.getISOCountries().filterNot(regionNames::containsKey).associateWith { code ->
        Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.SIMPLIFIED_CHINESE)
    }.filterValues { name -> name.any { it in '一'..'鿿' } }

    private val placeKey = buildString {
        append("""["coalesce",["get","iso_a2"]""")
        for (field in placeFields) append(""",["get","$field"]""")
        append(""",""]""")
    }
    val regionText = regions.entries.joinToString(",", """["match",$placeKey,""", """,""]""") { (label, keys) ->
        """${Json.encodeToString(keys)},"$label""""
    }
    val countryText = countries.entries.joinToString(",", """["match",["get","iso_a2"],""", """,""]""") { (code, name) ->
        """"$code",${Json.encodeToString(name)}"""
    }
    const val cityText = """["coalesce",["get","name:zh-Hans"],["get","name"],["get","name:zh"],["get","name:en"],""]"""
    val regionFilter = """["all",["match",["get","class"],["country","state","province","city"],true,false],["!=",$regionText,""]]"""
    val countryFilter = """["all",["==",["get","class"],"country"],["match",["get","iso_a2"],${Json.encodeToString(countries.keys.toList())},true,false]]"""
    val cityFilter = """["all",["==",["get","class"],"city"],["==",$regionText,""]]"""

    fun text(get: (String) -> String?): String? {
        val kind = get("class")
        if (kind == "country" || kind == "state" || kind == "province" || kind == "city") {
            val code = get("iso_a2")
            val key = code ?: placeFields.firstNotNullOfOrNull(get)
            regionNames[key]?.let { return it }
            if (kind == "country") return countries[code]
            if (kind == "city") get("name:zh-Hans")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return sequenceOf("name", "name:zh", "name:en").firstNotNullOfOrNull { get(it)?.takeIf(String::isNotBlank) }
    }
}
