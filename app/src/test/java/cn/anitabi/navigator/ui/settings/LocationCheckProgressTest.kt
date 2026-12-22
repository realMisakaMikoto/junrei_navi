package cn.anitabi.navigator.ui.settings

import androidx.compose.runtime.saveable.SaverScope
import cn.anitabi.navigator.navigation.LocationCheckAnswer
import cn.anitabi.navigator.navigation.LocationCheckConclusion
import cn.anitabi.navigator.navigation.LocationCheckDevice
import cn.anitabi.navigator.navigation.LocationCheckReport
import cn.anitabi.navigator.navigation.LocationPermissionState
import cn.anitabi.navigator.navigation.LocationSourceCheck
import cn.anitabi.navigator.navigation.LocationSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationCheckProgressTest {
    private val nothing = LocationAccess(isAllowed = false, isPrecise = false, isSwitchedOn = false)
    private val everything = LocationAccess(isAllowed = true, isPrecise = true, isSwitchedOn = true)

    @Test
    fun thePageStartsWithACheckAndShowsWhatItFound() {
        val opened = LocationCheckProgress()
        val done = opened.finish(report())

        assertTrue(opened.isRunning)
        assertFalse(done.isRunning)
        assertEquals(LocationCheckConclusion.NOTHING, done.conclusion)
        assertTrue(done.details.isNotEmpty())
    }

    @Test
    fun aCheckThatBrokeOffLeavesNothingBehindAndCanBeRunAgain() {
        val broken = LocationCheckProgress().finish(report()).again().finish(null)

        assertNull(broken.conclusion)
        assertNull(broken.help)
        assertEquals("", broken.details)
        assertTrue(broken.again().isRunning)
    }

    @Test
    fun withoutThePermissionAndroidIsAskedUntilItAsksNoMore() {
        val found = LocationCheckProgress().finish(report(isAllowed = false))

        assertEquals(LocationCheckHelp.ASK, found.help)
        assertEquals(LocationCheckHelp.ASK, found.refuse(asksAgain = true).help)
        assertEquals(LocationCheckHelp.APP_SETTINGS, found.refuse(asksAgain = false).help)
    }

    @Test
    fun whatWasMissingStartsTheCheckOnceItIsThere() {
        val withoutPermission = LocationCheckProgress().finish(report(isAllowed = false))
        val switchedOff = LocationCheckProgress().finish(report(isSwitchedOn = false))
        val approximate = LocationCheckProgress().finish(report(isPrecise = false))

        assertEquals(LocationCheckHelp.LOCATION_SETTINGS, switchedOff.help)
        assertEquals(LocationCheckHelp.APP_SETTINGS, approximate.help)
        assertTrue(withoutPermission.comeBack(nothing.copy(isAllowed = true)).isRunning)
        assertTrue(switchedOff.comeBack(nothing.copy(isSwitchedOn = true)).isRunning)
        assertTrue(approximate.comeBack(nothing.copy(isPrecise = true)).isRunning)
        listOf(withoutPermission, switchedOff, approximate).forEach { assertEquals(it, it.comeBack(nothing)) }
    }

    @Test
    fun aLookElsewhereDoesNotRepeatACheckThatNamedNothingToChange() {
        val works = LocationCheckProgress().finish(report(networkAnswers = true))
        val found = LocationCheckProgress().finish(report())

        assertNull(works.help)
        assertEquals(works, works.comeBack(everything))
        assertEquals(found, found.comeBack(everything))
    }

    @Test
    fun theCheckRunsAgainAfterTheSettingsItSentTheUserTo() {
        val sent = LocationCheckProgress().finish(report()).goToSettings(opened = true)

        val back = sent.comeBack(everything)

        assertEquals(LocationCheckHelp.LOCATION_SETTINGS, sent.help)
        assertTrue(back.isRunning)
        assertFalse(back.isInSettings)
    }

    @Test
    fun aPermissionTheSettingsLeaveToAQuestionIsAskedForAgain() {
        val refused = LocationCheckProgress().finish(report(isAllowed = false)).refuse(asksAgain = false)

        val back = refused.goToSettings(opened = true).comeBack(nothing).finish(report(isAllowed = false))

        assertEquals(LocationCheckHelp.ASK, back.help)
        assertEquals(LocationCheckHelp.APP_SETTINGS, refused.again().finish(report(isAllowed = false)).help)
    }

    @Test
    fun settingsThatDoNotOpenAreSaidSo() {
        val failed = LocationCheckProgress().finish(report(isSwitchedOn = false)).goToSettings(opened = false)

        assertTrue(failed.settingsFailed)
        assertEquals(failed, failed.comeBack(nothing))
        assertFalse(failed.again().settingsFailed)
    }

    @Test
    fun aRunningCheckIsNotStartedOver() {
        val running = LocationCheckProgress().finish(report(isAllowed = false)).again()

        assertEquals(running, running.comeBack(everything))
    }

    @Test
    fun everythingSurvivesARotation() {
        val scope = SaverScope { true }
        val states = listOf(
            LocationCheckProgress(),
            LocationCheckProgress().finish(report(isAllowed = false)).refuse(asksAgain = false).goToSettings(opened = true),
            LocationCheckProgress().finish(report()).again().finish(null).goToSettings(opened = false),
        )

        states.forEach { state ->
            val saved = with(LocationCheckProgress.Saver) { scope.save(state) }
            assertEquals(state, LocationCheckProgress.Saver.restore(requireNotNull(saved)))
        }
    }

    private fun report(
        isAllowed: Boolean = true,
        isPrecise: Boolean = isAllowed,
        isSwitchedOn: Boolean = true,
        networkAnswers: Boolean = false,
    ) = LocationCheckReport(
        device = LocationCheckDevice(apiLevel = 34, manufacturer = "Acme", model = "Test Phone"),
        locationEnabled = isSwitchedOn,
        permission = LocationPermissionState(approximate = isAllowed, precise = isPrecise),
        sources = listOf(
            LocationSourceCheck(
                LocationSourceKind.NETWORK,
                exists = true,
                enabled = true,
                cache = null,
                answer = if (networkAnswers) {
                    LocationCheckAnswer.Fix(accuracyMeters = 25.0, ageMillis = 0, tookMillis = 800)
                } else {
                    LocationCheckAnswer.TimedOut(waitedMillis = 20_000)
                },
            ),
        ),
    )
}
