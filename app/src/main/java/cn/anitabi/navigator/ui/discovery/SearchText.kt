package cn.anitabi.navigator.ui.discovery

import java.text.Normalizer

/** How well a name answers what was typed, the best answer first. */
internal enum class SearchMatch { EXACT, START, WORD, INSIDE }

/** A folded name, or several with a line break between them, and where the words in it begin. */
internal class SearchText(val text: String, private val wordStarts: Long) {
    /** How [query], folded and not empty, is best found in one of the names; null when none holds it. */
    fun match(query: String): SearchMatch? {
        var best: SearchMatch? = null
        var at = text.indexOf(query)
        while (at >= 0 && best != SearchMatch.EXACT) {
            val end = at + query.length
            val found = when {
                at > 0 && text[at - 1] != NAME_BREAK -> if (startsWordAt(at)) SearchMatch.WORD else SearchMatch.INSIDE
                end == text.length || text[end] == NAME_BREAK -> SearchMatch.EXACT
                else -> SearchMatch.START
            }
            if (best == null || found < best) best = found
            at = text.indexOf(query, at + 1)
        }
        return best
    }

    /** Past the first 64 characters a match just counts as one inside a word. */
    private fun startsWordAt(index: Int): Boolean = index < Long.SIZE_BITS && (wordStarts ushr index) and 1L == 1L

    fun followedBy(other: SearchText): SearchText {
        val offset = text.length + 1
        val behind = if (offset < Long.SIZE_BITS) other.wordStarts shl offset else 0L
        return SearchText(text + NAME_BREAK + other.text, wordStarts or behind)
    }
}

/** All the ways one work, place or city is called, ready to be searched. */
internal fun searchNames(vararg names: String?): SearchText = names.filterNotNull()
    // The sign in "A×B" is typed as the letter x, or left out.
    .flatMap { if (CROSS in it) listOf(it, it.replace(CROSS, 'x')) else listOf(it) }
    .map(::foldSearchText)
    .filter { it.text.isNotEmpty() }
    .distinctBy { it.text }
    .reduceOrNull(SearchText::followedBy) ?: NAMELESS

/**
 * Brings [raw] to the one form in which names and queries are compared: small letters of normal
 * width, hiragana for katakana, one form for a character that is written differently in China,
 * Taiwan and Japan, and no spaces or marks.
 *
 * A kana that links two characters is left out: the same place is written with ノ, の, ヶ, が, 之 or
 * nothing. It is left out at either end of a text as well. What is typed of a name then folds to a
 * piece of the folded name, and a result does not vanish while its name is still being typed.
 */
internal fun foldSearchText(raw: String): SearchText {
    val text = if (raw.all(::isPlain)) raw else raw.normalized()
    val folder = SearchFolder(text.length)
    var index = 0
    while (index < text.length) {
        val code = text.codePointAt(index)
        folder.add(code)
        index += Character.charCount(code)
    }
    return folder.finish()
}

/** Takes the characters of one text one after the other. */
private class SearchFolder(capacity: Int) {
    private val out = StringBuilder(capacity)
    private var wordStarts = 0L
    private var wordBegins = true

    /** A linking kana after a character or at the start; the character after it decides whether it stays. */
    private var link = NOTHING
    private var linkBeginsWord = false

    fun add(code: Int) {
        val linking = linkForm(code)
        when {
            linking != NOTHING -> addLink(linking)
            code == REPEAT_MARK -> repeatLast()
            else -> addFolded(foldedForm(code))
        }
    }

    fun finish(): SearchText {
        if (out.isEmpty()) keepLink()
        return SearchText(out.toString(), wordStarts)
    }

    private fun addFolded(code: Int) {
        when {
            code == NOTHING -> wordBegins = true
            isHan(code) -> { dropLink(); append(code) }
            else -> { keepLink(); append(code) }
        }
    }

    private fun addLink(code: Int) {
        keepLink()
        if (out.isNotEmpty() && !isHan(last())) return append(code)
        link = code
        linkBeginsWord = wordBegins
        wordBegins = false
    }

    /** 々 stands for the character before it. */
    private fun repeatLast() {
        keepLink()
        if (out.isNotEmpty() && isHan(last())) append(last())
    }

    private fun keepLink() {
        if (link == NOTHING) return
        val kept = link
        val nextBeginsWord = wordBegins
        link = NOTHING
        wordBegins = linkBeginsWord
        append(kept)
        wordBegins = nextBeginsWord
    }

    private fun dropLink() {
        if (link == NOTHING) return
        link = NOTHING
        wordBegins = wordBegins || linkBeginsWord
    }

    private fun append(code: Int) {
        val at = out.length
        val begins = wordBegins || at > 0 && isAscii(last()) != isAscii(code)
        if (begins && at < Long.SIZE_BITS) wordStarts = wordStarts or (1L shl at)
        wordBegins = false
        out.appendCodePoint(code)
    }

    private fun last(): Int = out.codePointBefore(out.length)
}

private const val NAME_BREAK = '\n'
private const val CROSS = '×'
private val NAMELESS = SearchText("", 0L)

/** No character: what a space or a mark folds to. */
private const val NOTHING = -1
private const val REPEAT_MARK = '々'.code

private const val LINKS = "のノ之がガケヶヵつツっッ"
private const val LINK_FORMS = "のののががけけかつつつつ"

private const val FULL_WIDTH_STEP = 0xFEE0
private const val KATAKANA_STEP = 0x60
private val LATIN_MARKS = Regex("[\\u0300-\\u036F]+")

private fun linkForm(code: Int): Int {
    if (code !in 'ぁ'.code..'ヶ'.code && code != '之'.code) return NOTHING
    val index = LINKS.indexOf(code.toChar())
    return if (index < 0) NOTHING else LINK_FORMS[index].code
}

private fun foldedForm(code: Int): Int = when (code) {
    in '一'.code..'\u9FFF'.code -> sharedForm(code.toChar()).code
    in 'a'.code..'z'.code, in '0'.code..'9'.code -> code
    in 'A'.code..'Z'.code -> code + ('a' - 'A')
    in 'ァ'.code..'ヶ'.code -> code - KATAKANA_STEP
    in 0xFF01..0xFF5E -> foldedForm(code - FULL_WIDTH_STEP)
    else -> if (Character.isLetterOrDigit(code) || Character.getType(code) == Character.LETTER_NUMBER.toInt()) {
        Character.toLowerCase(code)
    } else {
        NOTHING
    }
}

private fun isAscii(code: Int): Boolean = code < 0x80

private fun isHan(code: Int): Boolean =
    code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF || code in 0xF900..0xFAFF || code >= 0x20000

/** Whether [c] needs no [normalized] first; nearly every name is made of these alone. */
private fun isPlain(c: Char): Boolean = when (c) {
    in '\u0000'..'\u007F', in '一'..'\u9FFF', in 'ぁ'..'ゖ', in 'ァ'..'ヶ', in '\uFF01'..'\uFF5E',
    '・', 'ー', '々', '〇', '·', in '\u3000'..'\u3003', in '\u3008'..'\u301C', in '\u2010'..'\u2025' -> true
    else -> false
}

/** Takes combined, narrow and round forms apart and leaves out the accents of Latin letters. */
private fun String.normalized(): String =
    Normalizer.normalize(LATIN_MARKS.replace(Normalizer.normalize(this, Normalizer.Form.NFKD), ""), Normalizer.Form.NFKC)
        // Unicode counts this one as a character of its own.
        .replace('﨑', '崎')
