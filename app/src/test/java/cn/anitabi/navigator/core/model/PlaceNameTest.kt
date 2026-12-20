package cn.anitabi.navigator.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceNameTest {
    @Test
    fun `a joined name is taken apart into the place and its work`() {
        assertEquals(PlaceName("海港站", "作品"), placeNameOf("《作品》· 海港站"))
        assertEquals("the first end counts", PlaceName("看板》· 前", "作品"), placeNameOf("《作品》· 看板》· 前"))
    }

    @Test
    fun `any other name belongs to the place`() {
        assertEquals(PlaceName("海港站", null), placeNameOf("海港站"))
        assertEquals(PlaceName("《看板》前", null), placeNameOf("《看板》前"))
        assertEquals(PlaceName("路口《作品》· 前", null), placeNameOf("路口《作品》· 前"))
        assertEquals(PlaceName("", null), placeNameOf(""))
    }
}
