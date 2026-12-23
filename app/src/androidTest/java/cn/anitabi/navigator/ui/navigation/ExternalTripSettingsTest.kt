package cn.anitabi.navigator.ui.navigation

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.navigation.NavigationControlAvailability
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.Assume.assumeFalse
import org.junit.Rule
import org.junit.Test

class ExternalTripSettingsTest {
    @get:Rule val composeRule = createComposeRule()

    @Test
    fun aSystemPageThatThePhoneDoesNotHaveIsToldWhereItWasAskedFor() {
        val phone = WithoutSystemPages(InstrumentationRegistry.getInstrumentation().targetContext)
        assumeFalse("This device lets the app show windows already", NavigationControlAvailability.canShowOverlay(phone))
        composeRule.setContent {
            CompositionLocalProvider(LocalContext provides phone) { AnitabiTheme { Column { ExternalTripSettings() } } }
        }
        composeRule.onNodeWithText(SettingsCopy.OPEN_FAILED).assertDoesNotExist()

        composeRule.onNodeWithText(ExternalMapCopy.OVERLAY_SETTINGS).performClick()
        composeRule.onNodeWithText(SettingsCopy.OPEN_FAILED).assertIsDisplayed()
    }

    private class WithoutSystemPages(base: Context) : ContextWrapper(base) {
        override fun startActivity(intent: Intent) = throw ActivityNotFoundException("Nothing opens $intent")
    }
}
