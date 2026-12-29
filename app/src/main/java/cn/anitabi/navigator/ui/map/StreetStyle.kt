package cn.anitabi.navigator.ui.map

import cn.anitabi.navigator.data.offline.ATLAS_HOST

/** One small, self-contained style. All layer names refer to the OpenMapTiles schema, in WGS-84. */
internal fun streetStyle(dark: Boolean, systemText: Boolean = false): String {
    fun c(day: String, night: String) = if (dark) "#$night" else "#$day"
    val land = c("F2EFE9", "20242A")
    val water = c("B9D9EA", "173549")
    val park = c("D6E7CF", "243C34")
    val road = c("FFFFFF", "485059")
    val ink = c("414A51", "E0E4E5")
    val muted = c("667078", "C1C9CE")
    val rail = c("ABA7A6", "797E88")
    val layers = mutableListOf<String>()
    fun layer(id: String, type: String, source: String, min: Int, paint: String, filter: String = "", layout: String = "") {
        val data = if (source.isEmpty()) "" else ""","source":"streets","source-layer":"$source""""
        val keep = if (filter.isEmpty()) "" else ""","filter":$filter"""
        val arrange = if (layout.isEmpty()) "" else ""","layout":{$layout}"""
        layers += """{"id":"$id","type":"$type","minzoom":$min$data$keep$arrange,"paint":{$paint}}"""
    }
    fun fill(source: String, min: Int, color: String, filter: String = "") =
        layer(source, "fill", source, min, """"fill-color":"$color"""", filter)
    fun road(id: String, color: String, stops: String, filter: String, min: Int = 5) =
        layer(id, "line", "transportation", min,
            """"line-color":"$color","line-width":{"base":1.45,"stops":[$stops]}""", filter,
            """"line-join":"round","line-cap":"round"""")
    fun names(id: String, source: String, min: Int, color: String, size: Int, filter: String = "", along: Boolean = false,
        text: String = """"{name}"""") {
        val placement = if (along) ""","symbol-placement":"line","symbol-spacing":260""" else ""
        layer(id, "symbol", source, min,
            """"text-opacity":${if (systemText) 0.01 else 1.0},"text-color":"$color","text-halo-color":"$land","text-halo-width":1.3""", filter,
            """"text-font":["Noto Sans Regular"],"text-size":$size,"text-padding":4,"text-field":$text$placement""")
    }
    layer("paper", "background", "", 0, """"background-color":"$land"""")
    fill("landcover", 5, park, """["in","class","wood","grass","farmland","scrub"]""")
    fill("landuse", 9, park, """["in","class","park","cemetery","grass","recreation_ground","village_green"]""")
    fill("park", 6, park)
    fill("water", 0, water)
    layer("river", "line", "waterway", 8, """"line-color":"$water","line-width":{"stops":[[9,0.6],[17,6]]}""")
    layer("border", "line", "boundary", 1, """"line-color":"$rail","line-width":0.6,"line-dasharray":[3,3]""",
        """["all",["==",["get","maritime"],0],["any",["==",["get","admin_level"],4],
            ["all",["==",["get","admin_level"],2],["has","adm0_l"],["has","adm0_r"],
            ["match",["get","adm0_l"],["TWN","HKG","MAC"],false,true],
            ["match",["get","adm0_r"],["TWN","HKG","MAC"],false,true]]]]""")
    fill("building", 14, c("E4E1DC", "30363E"))
    val major = """["in","class","motorway","trunk","primary","secondary","tertiary"]"""
    val minor = """["in","class","minor","service","residential","unclassified","living_street","track"]"""
    road("lanes", road, "[11,0.65],[14,3],[17,10],[20,34]", minor, 11)
    road("major-edge", c("E2D4BF", "61594C"), "[5,0.5],[12,3.5],[14,7],[18,28]", major)
    road("major", c("FFF8E4", "655F57"), "[5,0.2],[12,2.5],[14,5],[18,26]", major)
    road("foot", road, "[13,1],[17,3.5],[20,12]", """["in","class","path","pedestrian","steps","footway"]""", 13)
    road("rail", rail, "[8,0.5],[15,2.5],[19,6]", """["in","class","rail","transit"]""", 8)
    layer("sleepers", "line", "transportation", 12, """"line-color":"$land","line-width":1.1,"line-dasharray":[5,4]""",
        """["in","class","rail","transit"]""")
    names("road-names", "transportation_name", 12, muted, 12, along = true)
    names("landmarks", "poi", 14, muted, 12, """["has","name"]""")
    names("districts", "place", 13, ink, 14, """["in","class","suburb","neighbourhood","quarter","hamlet"]""")
    names("stations", "poi", 12, c("26507F", "AFCFF7"), 14, """["in","class","railway","bus","bus_station","ferry_terminal"]""")
    names("towns", "place", 9, ink, 15, """["in","class","town","village","borough"]""")
    names("cities", "place", 4, ink, 16, StreetLabels.cityFilter, text = StreetLabels.cityText)
    names("regions", "place", 3, muted, 12, StreetLabels.regionFilter, text = StreetLabels.regionText)
    names("countries", "place", 1, ink, 15, StreetLabels.countryFilter, text = StreetLabels.countryText)
    return """{"version":8,"name":"巡礼手帳 · 街道",
        "glyphs":"https://$ATLAS_HOST/fonts/{fontstack}/{range}.pbf",
        "sources":{"streets":{"type":"vector","tiles":["https://$ATLAS_HOST/{z}/{x}/{y}.pbf"],"minzoom":0,"maxzoom":14,
        "attribution":"<a href='https://openfreemap.org'>OpenFreeMap</a> © <a href='https://openmaptiles.org/'>OpenMapTiles</a> © <a href='https://www.openstreetmap.org/copyright'>OpenStreetMap</a>"}},
        "layers":[${layers.joinToString(",")}]}"""
}
