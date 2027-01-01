package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.ui.discovery.map.ScreenRect
import cn.anitabi.navigator.ui.map.creditLift
import org.junit.Assert.assertEquals
import org.junit.Test

class MapCreditLayoutTest {
    @Test fun movingAwayFromTheUserLiftsTheApprovalNumberAboveTheRecenterPill() {
        val pill = ScreenRect(66f, 785.5f, 304f, 869f)
        val tools = ScreenRect(470f, 646f, 571f, 870f)
        val bottom = 889
        val lift = creditLift(0, bottom, 320, 62, listOf(tools, pill))
        assertEquals(104, lift)
        assertEquals(0, creditLift(0, bottom, 320, 62, listOf(tools)))
    }

    @Test fun globalAndBaiduCreditsClearMeasuredTripAndScopeButtonsRegardlessOfOrder() {
        val trip = ScreenRect(60f, 1390f, 324f, 1510f)
        val scope = ScreenRect(60f, 1265.5f, 384f, 1389f)
        val zoom = ScreenRect(810f, 1050f, 936f, 1550f)
        for (width in listOf(524, 755)) {
            assertEquals(0, creditLift(15, 1510, width, 80, listOf(zoom)))
            assertEquals(120, creditLift(15, 1510, width, 80, listOf(zoom, trip)))
            assertEquals(245, creditLift(15, 1510, width, 80, listOf(scope, trip, zoom)))
            assertEquals(245, creditLift(15, 1510, width, 80, listOf(trip, zoom, scope)))
            assertEquals(0, creditLift(15, 1200, width, 80, listOf(trip, zoom, scope)))
        }
    }
}
