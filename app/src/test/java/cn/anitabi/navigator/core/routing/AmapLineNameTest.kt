package cn.anitabi.navigator.core.routing

import org.junit.Assert.assertEquals
import org.junit.Test

class AmapLineNameTest {
    @Test
    fun BaiduLineNamesUseTheSharedMainlandParser() {
        assertEquals(LineName("地铁1号线", "莘庄"), chineseLineName("地铁1号线(富锦路-莘庄)"))
        assertEquals(LineName("71路", "外滩"), chineseLineName("71路（人民广场--外滩）"))
    }

    @Test
    fun theEndsOfTheLineAreNoPartOfItsName() {
        assertEquals(LineName("地铁2号线", "西站"), amapLineName("地铁2号线(东站--西站)"))
        assertEquals(LineName("71路", "滨海路 外滩"), amapLineName(" 71路（东枢纽站--滨海路 外滩） "))
    }

    @Test
    fun bracketsInsideTheNameOfAStopStayWithTheStop() {
        assertEquals(LineName("12路", "南门(地铁站)"), amapLineName("12路(北门(东侧)--南门(地铁站))"))
        assertEquals(LineName("快线(大站车)", "机场"), amapLineName("快线(大站车)(市中心--机场)"))
    }

    @Test
    fun aCircularLineHasNoDirection() {
        assertEquals(LineName("环线", null), amapLineName("环线(东站--东站)"))
    }

    @Test
    fun everythingElseIsLeftAsItIs() {
        listOf("G1234", "4号线(内圈)", "3路(东站)", "(东站--西站)", "3路)", "3路(东站--", "3路(东站--西站)区间", "").forEach { name ->
            assertEquals(LineName(name, null), amapLineName(name))
        }
        assertEquals(LineName("3路", null), amapLineName("3路(东站--)"))
    }
}
