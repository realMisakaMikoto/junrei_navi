package cn.anitabi.navigator.ui.theme

import android.app.UiModeManager
import cn.anitabi.navigator.security.AppAppearance
import org.junit.Assert.assertEquals
import org.junit.Test

class NightModeTest {
    @Test
    fun `the system hears of the choice made in the app`() {
        assertEquals(UiModeManager.MODE_NIGHT_NO, nightModeOf(AppAppearance.LIGHT))
        assertEquals(UiModeManager.MODE_NIGHT_YES, nightModeOf(AppAppearance.DARK))
        assertEquals("as the phone", UiModeManager.MODE_NIGHT_AUTO, nightModeOf(AppAppearance.SYSTEM))
    }
}
