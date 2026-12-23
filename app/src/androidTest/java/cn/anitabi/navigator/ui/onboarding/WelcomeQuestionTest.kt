package cn.anitabi.navigator.ui.onboarding

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.security.AppSettingsStore
import cn.anitabi.navigator.ui.Allowing
import cn.anitabi.navigator.ui.LOCATION
import cn.anitabi.navigator.ui.Questions
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.permissionAnswer
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** When the first page gives way to the app. Nothing here is asked of the device, and its own first run is left alone. */
class WelcomeQuestionTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val appContext: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val settings = AppSettingsStore(OwnFiles(appContext))
    private var timesOpened = 0

    @After
    fun forget() {
        listOf(AppSettingsStore.PREFERENCES_NAME, AppSettingsStore.LEGACY_PREFERENCES_NAME)
            .forEach { appContext.deleteSharedPreferences(OwnFiles.nameOf(it)) }
    }

    @Test
    fun aSecondTapDoesNotOpenTheAppUnderTheOpenQuestion() {
        val android = Questions()
        show(android)

        repeat(2) { composeRule.onNodeWithTag(TestTags.ONBOARDING_START).performClick() }
        assertOpened(times = 0)

        composeRule.runOnIdle { android.answer(permissionAnswer(LOCATION.associateWith { false })) }
        assertOpened(times = 1)
    }

    @Test
    fun aPhoneThatCannotAskOpensTheAppAtOnce() {
        show(Questions(canAsk = false))
        composeRule.onNodeWithTag(TestTags.ONBOARDING_START).performClick()
        assertOpened(times = 1)
    }

    private fun show(android: Questions) = composeRule.setContent {
        AnitabiTheme {
            CompositionLocalProvider(
                LocalActivityResultRegistryOwner provides android,
                LocalContext provides Allowing(LocalContext.current) { false },
            ) { OnboardingRoute(settings, onComplete = { timesOpened++ }) }
        }
    }

    private fun assertOpened(times: Int) = composeRule.runOnIdle {
        assertEquals(times, timesOpened)
        assertEquals(times > 0, settings.hasCompletedOnboarding())
    }

    /** The settings of this test, apart from those of the app on this device. */
    private class OwnFiles(base: Context) : ContextWrapper(base) {
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences(nameOf(name), mode)

        companion object {
            fun nameOf(name: String) = "welcome_question_test_$name"
        }
    }
}
