package cn.anitabi.navigator.data.series

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** How many relation lists one walk may ask for, so a long franchise cannot turn into a crawl. */
internal data class SeriesLimits(val total: Int = 12, val ownStory: Int = 8, val otherMedium: Int = 3)

/**
 * Walks Bangumi's relations outward from one work. First its own story line in its own medium,
 * then the same work in other media, each taken only when its title matches. Works that merely
 * share a world end up in [SeriesGroup.related].
 *
 * One walk is used once. [group] holds what is known so far, also after the walk was cut short.
 */
internal class SeriesWalk(
    private val source: SeriesSource,
    private val catalogue: SeriesCatalogue,
    /** A group this phone already knows for a work, which saves asking about it again. */
    private val known: (Long) -> SeriesGroup? = { null },
    private val limits: SeriesLimits = SeriesLimits(),
) {
    /** One story line in one medium, as far as it has been followed. */
    private class StoryLine(start: SeriesEntry, val isOwn: Boolean) {
        val entries = linkedMapOf(start.id to start)
        val adaptations = linkedMapOf<Long, SeriesEntry>()
        val steps = ArrayDeque(listOf(Step(start, claimed = false)))
        val followed = hashSetOf<Long>()
    }

    /** [claimed] marks a main story this line only claims to belong to; its own list has the say. */
    private class Step(val entry: SeriesEntry, val claimed: Boolean)

    private val members = linkedSetOf<Long>()
    private val related = linkedSetOf<Long>()
    private val asked = hashMapOf<Long, List<SeriesLink>>()
    private val ownStory = linkedSetOf<Long>()
    private var oldestKnown = Long.MAX_VALUE

    /** What the walk has found so far; as old as the oldest group it took over. */
    fun group(nowMillis: Long): SeriesGroup = SeriesGroup(
        members = members.sorted(),
        related = (related - members).sorted(),
        checkedAtMillis = minOf(nowMillis, oldestKnown),
        story = ownStory.filter { it in members }.sorted(),
    )

    suspend fun run(startId: Long) {
        addMember(startId)
        ownStory += startId
        val start = begin(startId) ?: return
        val own = follow(start, limits.ownStory, isOwn = true)
        val titles = own.entries.values.flatMap(::titlesOf)
        val waiting = ArrayDeque(own.adaptations.values)
        val seen = hashSetOf<Long>()
        while (waiting.isNotEmpty()) {
            val candidate = waiting.removeFirst()
            if (!seen.add(candidate.id) || candidate.id in members) continue
            if (!titlesMatch(titlesOf(candidate), titles)) {
                addRelated(candidate.id)
                continue
            }
            follow(candidate, limits.otherMedium, isOwn = false).adaptations.values.forEach { next ->
                // Another anime reached only through a game says little about the anime we began with.
                if (next.type == start.type) addRelated(next.id) else waiting += next
            }
        }
    }

    /** The start's own medium and its links, asked for together; null when it has no public page. */
    private suspend fun begin(id: Long): SeriesEntry? = coroutineScope {
        val entry = async { source.entry(id) }
        val links = async { source.links(id) }
        asked[id] = links.await().orEmpty()
        entry.await()
    }

    private suspend fun follow(start: SeriesEntry, budget: Int, isOwn: Boolean): StoryLine {
        val line = StoryLine(start, isOwn)
        addMember(start.id)
        val last = asked.size + budget - if (start.id in asked) 1 else 0
        while (line.steps.isNotEmpty()) {
            val step = line.steps.removeFirst()
            if (step.claimed) checkClaim(line, step.entry, last) else advance(line, step.entry, last)
        }
        return line
    }

    /** Takes up everything [entry], a part of [line], leads to. */
    private suspend fun advance(line: StoryLine, entry: SeriesEntry, last: Int) {
        if (!line.followed.add(entry.id)) return
        // A group known for another medium was put together around that medium's titles.
        if (line.isOwn) known(entry.id)?.let { return takeOver(it) }
        linksOf(entry.id, last)?.forEach { (target, label) ->
            when (classifyRelation(entry.type, target.type, label)) {
                SeriesRelation.NEXT -> line.include(target, follow = true)
                SeriesRelation.LEVEL -> line.include(target, follow = target.id in catalogue)
                SeriesRelation.DOWN -> if (target.id in catalogue) line.include(target, follow = false)
                SeriesRelation.UP -> if (target.id !in line.entries) line.steps += Step(target, claimed = true)
                SeriesRelation.ADAPTATION -> if (target.id in catalogue) line.adaptations.putIfAbsent(target.id, target)
                SeriesRelation.RELATED -> addRelated(target.id)
                SeriesRelation.IGNORED -> Unit
            }
        }
    }

    private fun StoryLine.include(entry: SeriesEntry, follow: Boolean) {
        entries.putIfAbsent(entry.id, entry)
        addMember(entry.id)
        if (isOwn) ownStory += entry.id
        if (follow) steps += Step(entry, claimed = false)
    }

    /**
     * A spin-off calls the work it came from its "主线故事" too, and that work lists it as "衍生".
     * So [parent] only joins when its own list takes a part of [line] for its story.
     */
    private suspend fun checkClaim(line: StoryLine, parent: SeriesEntry, last: Int) {
        if (parent.id in line.entries) return
        val group = if (line.isOwn) known(parent.id) else null
        if (group != null && line.entries.keys.any { it in group.members }) return line.include(parent, follow = true)
        val links = linksOf(parent.id, last).orEmpty()
        val story = links.filter { classifyRelation(parent.type, it.entry.type, it.label) in STORY }
        if (story.any { it.entry.id in line.entries }) return line.include(parent, follow = true)
        addRelated(parent.id)
        story.forEach { addRelated(it.entry.id) }
    }

    /** The links of [id]; null once the walk has asked for as many lists as it may. */
    private suspend fun linksOf(id: Long, last: Int): List<SeriesLink>? {
        asked[id]?.let { return it }
        if (asked.size >= minOf(last, limits.total)) return null
        return source.links(id).orEmpty().also { asked[id] = it }
    }

    private fun takeOver(group: SeriesGroup) {
        group.members.forEach(::addMember)
        group.related.forEach(::addRelated)
        ownStory += group.story
        oldestKnown = minOf(oldestKnown, group.checkedAtMillis)
    }

    private fun addMember(id: Long) {
        if (id in catalogue) members += id
    }

    private fun addRelated(id: Long) {
        if (id in catalogue) related += id
    }

    private fun titlesOf(entry: SeriesEntry): List<String> = entry.names + catalogue.names(entry.id)

    private companion object {
        val STORY = setOf(SeriesRelation.NEXT, SeriesRelation.LEVEL, SeriesRelation.DOWN)
    }
}
