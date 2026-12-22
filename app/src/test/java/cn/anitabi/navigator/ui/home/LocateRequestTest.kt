package cn.anitabi.navigator.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocateRequestTest {
    private val ready = LocateAccess(isAllowed = true, isSwitchedOn = true)
    private val refused = ready.copy(isAllowed = false)
    private val switchedOff = ready.copy(isSwitchedOn = false)
    private val toAppSettings = LocateStep.Help(LocateHelp.PERMISSION)
    private val toLocationSettings = LocateStep.Help(LocateHelp.SWITCH)

    @Test fun aTapLocatesAsksOrLeadsToTheSwitch() {
        assertEquals(LocateStep.Locate, ready.next())
        assertEquals(LocateStep.Ask, refused.next())
        assertEquals(toLocationSettings, switchedOff.next())
        // The permission comes first: without it the switch is of no use to the app.
        assertEquals(LocateStep.Ask, LocateAccess(isAllowed = false, isSwitchedOn = false).next())
    }

    @Test fun onlyARefusalNobodySawLeadsToTheSettings() {
        // The first refusal, then the second one: the user has just said no, and a message says what is missing.
        assertEquals(LocateStep.Locate, refused.afterAnswer(wasReasonDue = false, isReasonDue = true))
        assertEquals(LocateStep.Locate, refused.afterAnswer(wasReasonDue = true, isReasonDue = false))
        // From the third tap on Android refuses without showing anything.
        assertEquals(toAppSettings, refused.afterAnswer(wasReasonDue = false, isReasonDue = false))
    }

    @Test fun anAllowedAppStillNeedsTheSwitch() {
        assertEquals(LocateStep.Locate, ready.afterAnswer(wasReasonDue = false, isReasonDue = false))
        assertEquals(toLocationSettings, switchedOff.afterAnswer(wasReasonDue = true, isReasonDue = false))
    }

    @Test fun comingBackIsJudgedByWhatWasMissing() {
        assertFalse(refused.solves(LocateHelp.PERMISSION))
        assertTrue(ready.solves(LocateHelp.PERMISSION))
        assertFalse(switchedOff.solves(LocateHelp.SWITCH))
        assertTrue(ready.solves(LocateHelp.SWITCH))
        // Allowed at last, with the location still switched off: the next tap leads on to the switch.
        assertTrue(switchedOff.solves(LocateHelp.PERMISSION))
        assertEquals(toLocationSettings, switchedOff.next())
    }
}
