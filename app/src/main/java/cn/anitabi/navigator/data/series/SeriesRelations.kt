package cn.anitabi.navigator.data.series

/** What a Bangumi relation means for putting a series together. */
internal enum class SeriesRelation {
    /** The next or previous part of the same story. */
    NEXT,

    /** The main story or the whole this one is a part of; a spin-off claims one too, so it is checked. */
    UP,

    /** The same story told again in the same medium. */
    LEVEL,

    /** A side story, recap or single volume of it. */
    DOWN,

    /** The same work in another medium. */
    ADAPTATION,

    /** Shares the world or the characters, not the story. */
    RELATED,

    IGNORED,
}

private const val TYPE_BOOK = 1
private const val TYPE_MUSIC = 3

private val SAME_MEDIUM = mapOf(
    "前传" to SeriesRelation.NEXT,
    "续集" to SeriesRelation.NEXT,
    "主线故事" to SeriesRelation.UP,
    "全集" to SeriesRelation.UP,
    "不同演绎" to SeriesRelation.LEVEL,
    "不同版本" to SeriesRelation.LEVEL,
    "番外篇" to SeriesRelation.DOWN,
    "总集篇" to SeriesRelation.DOWN,
    "外传" to SeriesRelation.DOWN,
    "单行本" to SeriesRelation.DOWN,
)

/** Bangumi names a plain adaptation after the medium it leads to. */
private val OTHER_MEDIUM = setOf("书籍", "动画", "游戏", "三次元", "不同演绎").associateWith { SeriesRelation.ADAPTATION }

private val ANY_MEDIUM = setOf("衍生", "相同世界观", "不同世界观").associateWith { SeriesRelation.RELATED }

/**
 * Reads the [label] under which an entry of [fromType] lists one of [toType]. Across media only
 * plain adaptations count: an anthology or a crossover game is listed with story words such as
 * "单行本", and following those joined works that have nothing to do with each other.
 */
internal fun classifyRelation(fromType: Int, toType: Int, label: String): SeriesRelation {
    if (fromType == TYPE_MUSIC || toType == TYPE_MUSIC) return SeriesRelation.IGNORED
    ANY_MEDIUM[label]?.let { return it }
    if (fromType != toType) return OTHER_MEDIUM[label] ?: SeriesRelation.IGNORED
    if (label == "系列" && fromType == TYPE_BOOK) return SeriesRelation.UP
    return SAME_MEDIUM[label] ?: SeriesRelation.IGNORED
}
