package cn.anitabi.navigator.core.model

import cn.anitabi.navigator.ui.copy.CommonCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceNameTest {
    @Test
    fun `a joined name is taken apart into the place and its work`() {
        assertEquals(PlaceName("海港站", "作品"), placeNameOf("《作品》· 海港站"))
        assertEquals("the first end counts", PlaceName("看板》· 前", "作品"), placeNameOf("《作品》· 看板》· 前"))
    }

    @Test
    fun `a name that was still to come takes the place of the words that stood in for it`() {
        assertEquals("海港站", withName(CommonCopy.NAME_NOT_LOADED, "海港站"))
        assertEquals("the work stays", "《作品》· 海港站", withName("《作品》· ${CommonCopy.NAME_NOT_LOADED}", "海港站"))
        assertEquals("as an older version stored it", "海港站", withName(CommonCopy.NAMELESS_PLACE, "海港站"))
        assertEquals("a name the place has is kept", "《作品》· 灯塔", withName("《作品》· 灯塔", "海港站"))
        assertTrue(isNameMissing("《作品》· ${CommonCopy.NAMELESS_PLACE}"))
        assertFalse(isNameMissing("《${CommonCopy.NAMELESS_PLACE}》· 灯塔"))
    }

    @Test
    fun `any other name belongs to the place`() {
        assertEquals(PlaceName("海港站", null), placeNameOf("海港站"))
        assertEquals(PlaceName("《看板》前", null), placeNameOf("《看板》前"))
        assertEquals(PlaceName("路口《作品》· 前", null), placeNameOf("路口《作品》· 前"))
        assertEquals(PlaceName("", null), placeNameOf(""))
    }
}
