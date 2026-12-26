package cn.anitabi.navigator.core.model

import java.util.Locale

/** What runs from station to station, under the names of all route services. A tram stops in the street, as a bus does. */
private val STATION_VEHICLES = setOf(
    "SUBWAY", "METRO", "METRO_RAIL", "LIGHT_RAIL", "MONORAIL",
    "RAIL", "TRAIN", "HEAVY_RAIL", "COMMUTER_TRAIN", "HIGH_SPEED_TRAIN", "LONG_DISTANCE_TRAIN",
)

/** Whether this ride begins and ends in a station, which is large, and not at a stop in the street. */
internal val TransitLegDetails.isBetweenStations: Boolean get() = vehicleMode.uppercase(Locale.ROOT) in STATION_VEHICLES

private val REMARK_AT_THE_END = Regex("""\s*[（(][^（）()]*[）)]\s*$""")
private val STATION_AT_THE_END = Regex("""(?:站|駅|驛|\bstation)$""", RegexOption.IGNORE_CASE)

/** What ends in the same word and is a house, a stop in the street or a place to rest at a road. */
private val OTHER_STATIONS = Regex(
    """(?:加油|加气|充电|换电|服务|公交|公交车|公車|巴士|网|工作|消防|警察|派出|变电|发电|水电|核电|电|泵|水|气象|观测|监测|空间|宇宙|补给|休息|の)[站駅驛]$""" +
        """|驿站$|\b(?:gas|petrol|filling|service|bus|police|fire|power|space|weather)\s+station$""",
    RegexOption.IGNORE_CASE,
)

/** Whether a place called [name] is a railway station itself: "京都站", but neither "京都站前" nor a "加油站". */
internal fun isStationName(name: String): Boolean {
    val own = name.replace(REMARK_AT_THE_END, "").trim()
    return STATION_AT_THE_END.containsMatchIn(own) && !OTHER_STATIONS.containsMatchIn(own)
}
