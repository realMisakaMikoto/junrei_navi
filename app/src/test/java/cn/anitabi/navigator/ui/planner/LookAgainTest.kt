package cn.anitabi.navigator.ui.planner

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.anitabi.navigator.ui.effectsTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The user is told that something is missing, and switches it on over the page or on another one. */
class LookAgainTest {
    private val window = Window()
    private val page = Page()
    private var isSwitchedOn = false
    private var message by mutableStateOf<String?>("missing")

    private val content: @Composable () -> Unit = {
        CompositionLocalProvider(LocalWindowInfo provides window, LocalLifecycleOwner provides page) {
            LookAgain(message) { if (isSwitchedOn) message = null }
        }
    }

    @Test
    fun `it is seen when the quick settings are closed, which resumes no page`() = effectsTest(content) { frame ->
        window.isWindowFocused = false
        frame()
        assertEquals("missing", message)

        isSwitchedOn = true
        window.isWindowFocused = true
        frame()
        assertEquals(null, message)
    }

    @Test
    fun `it is seen on the way back from the settings`() = effectsTest(content) { frame ->
        page.registry.currentState = Lifecycle.State.STARTED
        isSwitchedOn = true
        frame()
        assertEquals("Not looked at while another page is in front", "missing", message)

        page.registry.currentState = Lifecycle.State.RESUMED
        assertEquals(null, message)
    }

    private class Window : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
    }

    private class Page : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val lifecycle: Lifecycle get() = registry
    }
}
