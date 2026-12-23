package cn.anitabi.navigator.core.model

import cn.anitabi.navigator.ui.copy.CommonCopy

/** A place's own name, and the work it belongs to where a trip goes through several. */
internal data class PlaceName(val name: String, val work: String?)

private const val WORK_END = "》· "

private val STAND_INS = setOf(CommonCopy.NAMELESS_PLACE, CommonCopy.NAME_NOT_LOADED)

/** The name of a place in a trip of several works, which says the work too. */
internal fun joinedPlaceName(work: Anime, place: String): String = "《${work.nameCn ?: work.name}$WORK_END$place"

/** Takes apart what the planner joins as "《work》· place"; any other name is the place's own. */
internal fun placeNameOf(text: String): PlaceName {
    val end = text.indexOf(WORK_END)
    if (!text.startsWith('《') || end < 0) return PlaceName(text, null)
    return PlaceName(name = text.substring(end + WORK_END.length), work = text.substring(1, end))
}

/** True while other words stand in for the name of a place. */
internal fun isNameMissing(text: String): Boolean = placeNameOf(text).name in STAND_INS

/** [text] with [name] where other words stood in for it. The work in front of it stays. */
internal fun withName(text: String, name: String): String =
    if (isNameMissing(text)) text.removeSuffix(placeNameOf(text).name) + name else text
