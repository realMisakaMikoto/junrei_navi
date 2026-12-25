package cn.anitabi.navigator.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.anitabi.navigator.ui.discovery.PanelDetent
import cn.anitabi.navigator.ui.effectsTest
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenForTypingTest {
    private var isTyping by mutableStateOf(false)
    private var detent by mutableStateOf(PanelDetent.COLLAPSED)

    @Test
    fun theCardOpensFullyEachTimeTheKeyboardComesUp() = test { frame ->
        assertEquals("Nobody types yet", PanelDetent.COLLAPSED, detent)
        isTyping = true
        frame()
        assertEquals(PanelDetent.EXPANDED, detent)

        isTyping = false
        detent = PanelDetent.HALF
        frame()
        assertEquals("The keyboard has gone and the card stays where it was put", PanelDetent.HALF, detent)
        isTyping = true
        frame()
        assertEquals(PanelDetent.EXPANDED, detent)
    }

    @Test
    fun aFingerThatTakesTheCardDownWhileTheKeyboardIsStillLeavingKeepsIt() = test { frame ->
        isTyping = true
        frame()
        detent = PanelDetent.HALF
        frame()
        assertEquals(PanelDetent.HALF, detent)
    }

    @Test
    fun aCardThatMeetsAnOpenKeyboardOpensFullyAsWell() {
        // The phone was turned upright while somebody typed: until then the card had no stages.
        isTyping = true
        detent = PanelDetent.HALF
        test { assertEquals(PanelDetent.EXPANDED, detent) }
    }

    private fun test(body: (frame: () -> Unit) -> Unit) =
        effectsTest({ OpenForTyping(isTyping) { detent = it } }) { frame -> body(frame) }
}
