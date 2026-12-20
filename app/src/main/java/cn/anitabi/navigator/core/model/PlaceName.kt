package cn.anitabi.navigator.core.model

/** A place's own name, and the work it belongs to where a trip goes through several. */
internal data class PlaceName(val name: String, val work: String?)

private const val WORK_END = "》· "

/** Takes apart what the planner joins as "《work》· place"; any other name is the place's own. */
internal fun placeNameOf(text: String): PlaceName {
    val end = text.indexOf(WORK_END)
    if (!text.startsWith('《') || end < 0) return PlaceName(text, null)
    return PlaceName(name = text.substring(end + WORK_END.length), work = text.substring(1, end))
}
