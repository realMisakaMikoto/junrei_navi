package cn.anitabi.navigator.core.routing

/** What a line is called and where it goes. */
internal data class LineName(val line: String?, val direction: String?)

/**
 * AMap puts both ends of a line into its name, in the direction of the ride: "地铁2号线(东站--西站)".
 * The user looks for the line and for the end it runs to, so the two are told apart. Words in
 * brackets that are no pair of ends belong to the name.
 */
internal fun amapLineName(name: String): LineName {
    val text = name.trim()
    val opening = openingOfLastBrackets(text) ?: return LineName(text, null)
    val ends = text.substring(opening + 1, text.length - 1).split(LINE_ENDS_SEPARATOR).map(String::trim)
    val line = text.substring(0, opening).trim()
    if (ends.size < 2 || line.isEmpty()) return LineName(text, null)
    // A circular line ends where it begins: that tells nobody which way it goes.
    val direction = ends.last().takeIf { it.isNotEmpty() && it != ends.first() }
    return LineName(line, direction)
}

/** Where the brackets open that close the text. The name of a stop can have brackets of its own. */
private fun openingOfLastBrackets(text: String): Int? {
    if (text.lastOrNull() !in CLOSING_BRACKETS) return null
    var depth = 0
    for (index in text.indices.reversed()) {
        when (text[index]) {
            in CLOSING_BRACKETS -> depth++
            in OPENING_BRACKETS -> depth--
        }
        if (depth == 0) return index
    }
    return null
}

private const val LINE_ENDS_SEPARATOR = "--"
private val OPENING_BRACKETS = setOf('(', '（')
private val CLOSING_BRACKETS = setOf(')', '）')
