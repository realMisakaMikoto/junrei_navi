package cn.anitabi.navigator.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ApiKeyFormatTest {
    private val text = "test-only-key-000000"

    @Test
    fun `spaces around a pasted key are dropped`() {
        assertEquals(PastedKey.Usable(ApiKey(text)), parsePastedKey(KeyService.GOOGLE, "  $text\n"))
        assertEquals(PastedKey.Usable(ApiKey("pk.$text")), parsePastedKey(KeyService.MAPBOX, "pk.$text"))
    }

    @Test
    fun `text that is no key is refused`() {
        val wrongs = listOf(
            "", "   ", "short", "two words here please", "https://example.org/?key=1", "不是密钥".repeat(5), "a".repeat(513),
        )
        for (wrong in wrongs) {
            assertEquals(wrong, PastedKey.Refused(KeyFormatProblem.NOT_A_KEY), parsePastedKey(KeyService.AMAP, wrong))
        }
    }

    @Test
    fun `a secret Mapbox token is refused, for it must not sit in an app`() {
        assertEquals(PastedKey.Refused(KeyFormatProblem.SECRET_MAPBOX_TOKEN), parsePastedKey(KeyService.MAPBOX, "sk.$text"))
        assertEquals(PastedKey.Refused(KeyFormatProblem.NOT_A_MAPBOX_TOKEN), parsePastedKey(KeyService.MAPBOX, text))
    }

    @Test
    fun `the key of one service is not stored, and so not sent, as another's`() {
        val keys = mapOf(
            KeyService.MAPBOX to listOf("pk.$text", "sk.$text", "tk.$text"),
            KeyService.GOOGLE to listOf("AIza$text"),
            KeyService.AMAP to listOf("0123456789abcdef0123456789abcdef"),
        )
        for (service in listOf(KeyService.GOOGLE, KeyService.AMAP)) for ((owner, samples) in keys) for (key in samples) {
            val expected = if (owner == service) PastedKey.Usable(ApiKey(key)) else PastedKey.Refused(KeyFormatProblem.OTHER_SERVICE)
            assertEquals("$owner as $service", expected, parsePastedKey(service, key))
        }
    }

    @Test
    fun `a key printed by accident shows nothing of itself`() {
        val key = ApiKey(text)
        assertFalse("$key ${mapOf(KeyService.AMAP to key)} ${PastedKey.Usable(key)}".contains(text.takeLast(4)))
        assertEquals("0000", key.tail)
    }
}
