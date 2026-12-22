package cn.anitabi.navigator.ui.settings

import cn.anitabi.navigator.ui.copy.UpdateCopy
import cn.anitabi.navigator.update.AppVersion
import cn.anitabi.navigator.update.UpdateFailure
import cn.anitabi.navigator.update.UpdateState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateValueTest {
    private val next = AppVersion(0, 4, 3)

    @Test
    fun eachStateSaysWhatIsHappening() {
        assertNull(updateValue(UpdateState.Idle))
        assertEquals("正在检查", updateValue(UpdateState.Checking))
        assertEquals("已是最新", updateValue(UpdateState.UpToDate))
        assertEquals("正在下载 42%", updateValue(UpdateState.Downloading(next, 42)))
        assertEquals("0.4.3 可以安装", updateValue(UpdateState.Ready(next, File("anitabi-v0.4.3.apk"))))
    }

    @Test
    fun aTapAsksAgainUnlessSomethingIsUnderWayOrReady() {
        val asks = listOf(
            UpdateState.Idle, UpdateState.UpToDate, UpdateState.Available(next, 1), UpdateState.Failed(UpdateFailure.CHECK_FAILED),
        )
        val waits = listOf(UpdateState.Checking, UpdateState.Downloading(next, 42), UpdateState.Ready(next, File("anitabi-v0.4.3.apk")))
        asks.forEach { assertTrue("$it", startsCheck(it)) }
        waits.forEach { assertFalse("$it", startsCheck(it)) }
    }

    @Test
    fun theSizeIsInWholeMegabytesRoundedToTheNearest() {
        // The size of the v0.4.1 APK.
        assertEquals("0.4.3 可下载 · 53 MB", updateValue(UpdateState.Available(next, 55_747_628)))
        assertEquals("0.4.3 可下载 · 2 MB", updateValue(UpdateState.Available(next, 3L shl 19)))
        assertEquals("0.4.3 可下载 · 1 MB", updateValue(UpdateState.Available(next, (3L shl 19) - 1)))
    }

    @Test
    fun everyFailureHasItsOwnWords() {
        val words = UpdateFailure.entries.associateWith { updateValue(UpdateState.Failed(it, next)) }
        assertEquals(UpdateFailure.entries.size, words.values.toSet().size)
        assertEquals(UpdateCopy.CHECK_FAILED, words[UpdateFailure.CHECK_FAILED])
        assertEquals(UpdateCopy.NOT_INSTALLABLE, words[UpdateFailure.NOT_INSTALLABLE])
    }
}
