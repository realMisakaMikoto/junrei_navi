package cn.anitabi.navigator.core.routing

/** The colours on the signs of a line, as `#rrggbb`: what they are painted in and what is written on that. */
internal data class LineColors(val ground: String, val words: String? = null)

private val HEX_COLOR = Regex("#?([0-9a-fA-F]{6})")

/** Null where a source gives no colour, or something that is none. Words without a ground of their own are left out. */
internal fun lineColorsOf(ground: String?, words: String?): LineColors? =
    hexColorOrNull(ground)?.let { LineColors(it, hexColorOrNull(words)) }

private fun hexColorOrNull(value: String?): String? =
    value?.trim()?.let(HEX_COLOR::matchEntire)?.let { "#${it.groupValues[1].lowercase()}" }
