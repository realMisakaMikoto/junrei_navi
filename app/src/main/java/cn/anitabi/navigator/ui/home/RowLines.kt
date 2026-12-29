package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.ui.copy.CommonCopy

/** This count belongs to the work. Its filing city is not the location of every frame. */
internal fun workLine(subject: DiscoverySubject, verified: Boolean = true): String =
    if (verified) "${subject.pointIds.size} 个镜头" else "索引暂计 ${subject.pointIds.size} 个镜头"

/**
 * The work a place belongs to. What tells the place from another one of that work with the same
 * name, one of the [namesakes], comes before it, because the end of a long line is cut.
 */
internal fun placeLine(point: DiscoveryPoint, namesakes: Set<String>, subjects: Map<Long, DiscoverySubject>): String? {
    val shot = if (point.id in namesakes) shotLine(point, namesakes) else null
    return listOfNotNull(shot, subjects[point.subjectId]?.name).joinToString(" · ").ifEmpty { null }
}

/**
 * Which shot a place is, for a list that has its work as a heading. Where the episode is not known,
 * the part of the work tells the place from its [namesakes].
 */
internal fun shotLine(point: DiscoveryPoint, namesakes: Set<String>): String? =
    spotTiming(point) ?: point.groupName?.takeIf { it.isNotBlank() && point.id in namesakes }

/** "第 3 话 · 08:12" as far as the data has it. */
internal fun spotTiming(point: DiscoveryPoint): String? {
    val written = point.episode?.trim()?.takeIf(String::isNotEmpty)
    // A recap may be number 9.5, and an opening or a film has only a name.
    val episode = (episodeNumber(written) ?: written?.toDoubleOrNull()?.takeIf { it > 0 })?.let(CommonCopy::episode) ?: written
    return listOfNotNull(episode, point.timecodeSeconds?.let { CommonCopy.timecode(it.toInt()) }).joinToString(" · ").ifEmpty { null }
}

/** "EP03 08:12" on the card of a place. An episode without a plain number is called as in the lists. */
internal fun sceneBadge(point: DiscoveryPoint): String? {
    val number = episodeNumber(point.episode)
    return if (number == null && !point.episode.isNullOrBlank()) spotTiming(point)
    else CommonCopy.episodeBadge(number, point.timecodeSeconds?.toInt())
}
