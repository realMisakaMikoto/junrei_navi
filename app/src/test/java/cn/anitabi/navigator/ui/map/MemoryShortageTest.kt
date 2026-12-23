package cn.anitabi.navigator.ui.map

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryShortageTest {
    private var releases = 0
    private val shortage = MemoryShortage { releases++ }

    @Test
    fun `leaving the screen costs the map nothing`() {
        shortage.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertEquals(0, releases)
    }

    @Test
    fun `a system short of memory gets some back, whichever way it asks`() {
        shortage.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)
        assertEquals(1, releases)
        @Suppress("DEPRECATION")
        shortage.onLowMemory()
        assertEquals(2, releases)
    }
}
