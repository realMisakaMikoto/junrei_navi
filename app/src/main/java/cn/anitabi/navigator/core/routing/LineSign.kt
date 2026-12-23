package cn.anitabi.navigator.core.routing

/** The letters a railway gives a line, as "JY" or "M". */
private val LINE_LETTERS = Regex("[A-Z]{1,3}")

/**
 * What a line is called on its signs. Its short name is what the user looks for, the number of a
 * bus above all. Letters alone say nothing to someone who does not know them, so the name of the
 * line stands beside them, as it does in the stations.
 */
internal fun lineOnSigns(shortName: String?, longName: String?): String? {
    val short = shortName?.takeIf(String::isNotBlank) ?: return longName?.takeIf(String::isNotBlank)
    val long = longName?.takeIf(String::isNotBlank) ?: return short
    return when {
        !LINE_LETTERS.matches(short) -> short
        short in long -> long
        else -> "$short $long"
    }
}
