package cn.anitabi.navigator.ui.theme

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

/** Same scrims androidx.activity uses by default; only the light or dark choice changes. */
private val LIGHT_BAR_SCRIM = Color.argb(0xe6, 0xff, 0xff, 0xff)
private val DARK_BAR_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)

/**
 * The bars follow the app's own light or dark choice, which can differ from the phone's. On
 * Android 8 and 9 this also picks the navigation bar scrim.
 */
@Composable
internal fun ComponentActivity.SystemBars(isDark: Boolean) = LaunchedEffect(isDark) {
    enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { isDark },
        navigationBarStyle = SystemBarStyle.auto(LIGHT_BAR_SCRIM, DARK_BAR_SCRIM) { isDark },
    )
}
