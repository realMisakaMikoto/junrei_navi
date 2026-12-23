package cn.anitabi.navigator.ui.discovery

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every name here is invented. */
class SearchTextTest {
    @Test
    fun simplifiedTraditionalAndJapaneseFormsOfACharacterAreOne() {
        listOf(
            listOf("静冈", "靜岡", "静岡"), listOf("青泽", "青澤", "青沢"), listOf("山县", "山縣", "山県"),
            listOf("北驿", "北驛", "北駅"), listOf("石桥", "石橋"), listOf("广场", "廣場", "広場"),
            listOf("国边", "國邊", "国辺"), listOf("龙滝", "龍瀧", "竜泷"),
            listOf("青兔岛", "青兔島", "青兎島"), listOf("北窗", "北窓"), listOf("港俱乐部", "港俱樂部", "港倶楽部"),
            listOf("真青桥", "眞青橋"), listOf("青渊", "青淵", "青渕"), listOf("港老铺", "港老鋪", "港老舖", "港老舗"),
            listOf("北辆", "北輛", "北輌"), listOf("青睿山", "青叡山"), listOf("青台风", "青颱風", "青台風"), listOf("港团子", "港糰子", "港団子"),
        ).forEach { names -> assertEquals("$names", 1, names.map(::fold).distinct().size) }
        assertNotEquals(fold("青森"), fold("青林"))
    }

    @Test
    fun widthCaseSpacesAndMarksDoNotCount() {
        assertEquals("abcdef12", fold("ＡＢＣ　Def-１２"))
        assertEquals("abcdef12", fold(" a.b/c (d) E_f 1:2! "))
        assertEquals(fold("みなとカフェ"), fold("ミナト・カフェ"))
        assertEquals(fold("みなとガイド"), fold("ﾐﾅﾄ ｶﾞｲﾄﾞ"))
        assertEquals("cafeii1", fold("Café Ⅱ①"))
        assertEquals("北港", fold("北\u200B港"))
        assertEquals(fold("青崎灯台"), fold("青﨑灯台"))
    }

    @Test
    fun aCharacterOutsideTheBasicPlaneIsKeptWhole() {
        assertEquals("\uD842\uDFB7田", fold("\uD842\uDFB7・田"))
    }

    @Test
    fun theKanaBetweenTwoCharactersMayBeWrittenInAnyWay() {
        val hill = fold("青丘")
        listOf("青ヶ丘", "青ケ丘", "青が丘", "青ガ丘", "青之丘", "青の丘", "青ノ丘", "青 の 丘").forEach { assertEquals(it, hill, fold(it)) }
        assertEquals(fold("三谷"), fold("三ツ谷"))
        // In a word of kana it is no link.
        assertEquals("あのね", fold("アノネ"))
        assertEquals("青のり", fold("青のり"))
        assertEquals("の", fold("の"))
    }

    @Test
    fun theRepeatMarkStandsForTheCharacterBeforeIt() {
        assertEquals(fold("奈奈港"), fold("奈々港"))
        assertEquals("", fold("々"))
    }

    @Test
    fun aTextOfMarksFoldsToNothing() {
        listOf("", "  ", "!?", "・・・", "——", "（）", "★☆", "\uD83D\uDE00").forEach { assertEquals(it, "", fold(it)) }
    }

    @Test
    fun aPieceOfANameFoldsToAPieceOfTheFoldedName() {
        val random = Random(20)
        val characters = "青沢沢県港々のノ之がヶつあンーabC1 ・-é"
        repeat(3_000) {
            val name = buildString { repeat(1 + random.nextInt(9)) { append(characters[random.nextInt(characters.length)]) } }
            val start = random.nextInt(name.length)
            val piece = name.substring(start, start + 1 + random.nextInt(name.length - start))
            // A linking kana alone is all there is to look for, so it stays.
            if (fold(piece) !in setOf("の", "が", "け", "つ")) assertTrue("$piece in $name", fold(piece) in fold(name))
        }
    }

    @Test
    fun aMatchSaysWhereInTheNamesItStands() {
        val names = searchNames("Harbor Light Twilight", "港の灯台", null)

        assertEquals(SearchMatch.EXACT, names.match(fold("港灯台")))
        assertEquals(SearchMatch.START, names.match(fold("harbor li")))
        assertEquals(SearchMatch.WORD, names.match(fold("LIGHT")))
        assertEquals(SearchMatch.INSIDE, names.match(fold("wili")))
        assertNull(names.match(fold("light 港")))
        assertNull(searchNames(null, "★").match("a"))
        assertEquals("in the second name", SearchMatch.WORD, searchNames("青沢", "Old Light").match("light"))
    }

    @Test
    fun aWordBeginsWhereTheAlphabetChanges() {
        assertEquals(SearchMatch.WORD, searchNames("JR港駅").match(fold("港")))
        assertEquals(SearchMatch.INSIDE, searchNames("北港駅").match(fold("港")))
        assertEquals("the word begins after its linking kana", SearchMatch.WORD, searchNames("青沢 の灯台").match(fold("灯台")))
    }

    @Test
    fun theCrossBetweenTwoWordsIsALetterOrNothing() {
        val names = searchNames("RED×BLUE")

        listOf("red×blue", "redxblue", "red blue").forEach { assertEquals(it, SearchMatch.EXACT, names.match(fold(it))) }
    }

    @Test
    fun noCharacterStandsInTwoGroups() {
        val groups = CHARACTER_FORMS.trim().split(Regex("\\s+"))
        val characters = groups.flatMap { it.toList() }

        assertTrue(groups.all { it.length > 1 })
        assertTrue(characters.all { it in '\u4E00'..'\u9FFF' })
        assertEquals(emptySet<Char>(), characters.groupingBy { it }.eachCount().filterValues { it > 1 }.keys)
        groups.forEach { group -> assertTrue(group, group.all { sharedForm(it) == group.first() }) }
    }

    private fun fold(text: String): String = foldSearchText(text).text
}
