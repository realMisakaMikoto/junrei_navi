package cn.anitabi.navigator.ui.design

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToastTimeTest {
    @Test
    fun `a longer message stays longer within limits`() {
        assertEquals(2_500L, toastMillis("已复制"))
        assertEquals(6_000L, toastMillis("字".repeat(200)))
        val sentence = toastMillis("暂时拿不到位置，地下和室内可以在系统设置里打开网络定位")
        assertTrue(sentence in 2_501L..5_999L)
    }
}
