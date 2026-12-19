package cn.anitabi.navigator.data.series

import java.text.Normalizer

/** One letter says nothing about which work it is. */
private const val MIN_TITLE_LENGTH = 2

/** A title without spaces, signs, letter case or full-width forms, so "ゆるキャン△ Ｓ２" is "ゆるキャンs2". */
internal fun normalizedTitle(title: String): String =
    Normalizer.normalize(title, Normalizer.Form.NFKC).lowercase().filter(Char::isLetterOrDigit)

/**
 * Whether two works carry the same title, with room for "第二季" or "剧场版" around it. This is
 * what tells a game of the anime apart from a crossover game the anime merely appears in.
 */
internal fun titlesMatch(titles: Collection<String>, others: Collection<String>): Boolean {
    val right = others.usable()
    return titles.usable().any { a -> right.any { b -> a in b || b in a } }
}

private fun Collection<String>.usable(): List<String> =
    map(::normalizedTitle).filter { it.length >= MIN_TITLE_LENGTH }.distinct()
