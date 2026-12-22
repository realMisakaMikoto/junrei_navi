package cn.anitabi.navigator.ui.settings

import androidx.compose.ui.platform.UriHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebLinksTest {
    private fun phone(open: (String) -> Unit) = object : UriHandler {
        override fun openUri(uri: String) = open(uri)
    }

    @Test
    fun aPageTheBrowserTakesIsOpenedOnce() {
        val opened = mutableListOf<String>()
        assertTrue(phone { opened += it }.tryOpen(URL))
        assertEquals(listOf(URL), opened)
    }

    /** What Compose throws when no app shows web pages, and what Android does when the one that would is locked. */
    @Test
    fun aPageThatNothingTakesIsReportedAndDoesNotCrashTheApp() {
        assertFalse(phone { throw IllegalArgumentException("Can't open $it.") }.tryOpen(URL))
        assertFalse(phone { throw SecurityException("Permission Denial") }.tryOpen(URL))
    }

    private companion object {
        const val URL = "https://example.org/licence"
    }
}
