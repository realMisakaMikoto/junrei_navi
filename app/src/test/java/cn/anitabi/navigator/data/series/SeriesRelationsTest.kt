package cn.anitabi.navigator.data.series

import cn.anitabi.navigator.data.series.SeriesRelation.ADAPTATION
import cn.anitabi.navigator.data.series.SeriesRelation.DOWN
import cn.anitabi.navigator.data.series.SeriesRelation.IGNORED
import cn.anitabi.navigator.data.series.SeriesRelation.LEVEL
import cn.anitabi.navigator.data.series.SeriesRelation.NEXT
import cn.anitabi.navigator.data.series.SeriesRelation.RELATED
import cn.anitabi.navigator.data.series.SeriesRelation.UP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesRelationsTest {
    private val book = 1
    private val anime = 2
    private val music = 3
    private val game = 4
    private val real = 6

    @Test fun storyWordsCountInsideOneMedium() {
        val expected = mapOf(
            "前传" to NEXT, "续集" to NEXT, "主线故事" to UP, "全集" to UP, "不同演绎" to LEVEL, "不同版本" to LEVEL,
            "番外篇" to DOWN, "总集篇" to DOWN, "外传" to DOWN, "单行本" to DOWN,
        )
        expected.forEach { (label, relation) -> assertEquals(label, relation, classifyRelation(anime, anime, label)) }
    }

    @Test fun aSeriesIsAWholeOnlyForBooks() {
        assertEquals(UP, classifyRelation(book, book, "系列"))
        assertEquals(IGNORED, classifyRelation(anime, anime, "系列"))
        assertEquals(IGNORED, classifyRelation(anime, book, "系列"))
    }

    @Test fun plainAdaptationsCrossTheMedium() {
        assertEquals(ADAPTATION, classifyRelation(anime, book, "书籍"))
        assertEquals(ADAPTATION, classifyRelation(book, anime, "动画"))
        assertEquals(ADAPTATION, classifyRelation(anime, game, "游戏"))
        assertEquals(ADAPTATION, classifyRelation(anime, real, "三次元"))
        assertEquals(ADAPTATION, classifyRelation(book, real, "不同演绎"))
    }

    @Test fun storyWordsAcrossMediaAreNotFollowed() {
        for (label in listOf("单行本", "续集", "番外篇", "画集", "角色出演", "联动", "其他")) {
            assertEquals(label, IGNORED, classifyRelation(anime, book, label))
        }
    }

    @Test fun sharedWorldsAreOnlyRelatedInAnyMedium() {
        for (label in listOf("衍生", "相同世界观", "不同世界观")) {
            assertEquals(RELATED, classifyRelation(anime, anime, label))
            assertEquals(RELATED, classifyRelation(anime, game, label))
        }
    }

    @Test fun musicAndUnknownWordsAreIgnored() {
        assertEquals(IGNORED, classifyRelation(anime, music, "续集"))
        assertEquals(IGNORED, classifyRelation(music, anime, "衍生"))
        assertEquals(IGNORED, classifyRelation(anime, anime, "以后才有的关系"))
    }

    @Test fun titlesAreComparedWithoutFormOrSigns() {
        assertEquals("ゆるキャンs2", normalizedTitle("ゆるキャン△ Ｓ２"))
        assertEquals("", normalizedTitle("△ ☆"))
        assertTrue(titlesMatch(listOf("ゆるキャン△"), listOf("ゆるキャン△ SEASON２")))
        assertTrue(titlesMatch(listOf("第二季 海边的故事"), listOf("海边的故事")))
        assertFalse(titlesMatch(listOf("海边的故事"), listOf("山里的故事")))
    }

    @Test fun aTitleOfOneLetterOrNoneMatchesNothing() {
        assertFalse(titlesMatch(listOf("K"), listOf("K ON")))
        assertFalse(titlesMatch(listOf("△"), listOf("△")))
        assertFalse(titlesMatch(emptyList(), listOf("海边的故事")))
    }
}
