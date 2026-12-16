package cn.anitabi.navigator.ui.planner

import cn.anitabi.navigator.core.model.TravelMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerTransitPresentationTest {
    @Test
    fun `transit keeps schedule filters estimates and route details`() {
        val presentation = plannerTransitPresentation(TravelMode.TRANSIT)

        assertTrue(presentation.showTransitSchedule)
        assertTrue(presentation.showTransitFilters)
        assertTrue(presentation.showRouteEstimateSummary)
        assertTrue(presentation.showTransitJourneyDetails)
    }

    @Test
    fun `road modes keep their route estimate summary without transit controls`() {
        TravelMode.entries.filterNot { it == TravelMode.TRANSIT }.forEach { mode ->
            val presentation = plannerTransitPresentation(mode)

            assertFalse(presentation.showTransitSchedule)
            assertFalse(presentation.showTransitFilters)
            assertTrue(presentation.showRouteEstimateSummary)
            assertFalse(presentation.showTransitJourneyDetails)
        }
    }
}
