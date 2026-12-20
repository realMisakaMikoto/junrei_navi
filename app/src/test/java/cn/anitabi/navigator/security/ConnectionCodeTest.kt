package cn.anitabi.navigator.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionCodeTest {
    private val accessCode = "TEST_ONLY-".repeat(4)

    @Test
    fun `the line a setup prints gives the address and the access code`() {
        val code = requireNotNull(ConnectionCode.parse("  https://Routes.Example.org#$accessCode\n"))
        assertEquals("https://routes.example.org", code.address)
        assertEquals("routes.example.org", code.host)
        assertEquals(accessCode, code.accessCode)
        assertEquals("https://routes.example.org#$accessCode", code.text)
    }

    @Test
    fun `a port and a path are kept`() {
        assertEquals("https://example.org:8443/anitabi", ConnectionCode.parse("https://example.org:8443/anitabi/#$accessCode")?.address)
    }

    @Test
    fun `whatever could send the code astray or is not complete is refused`() {
        val wrongs = listOf(
            "http://example.org#$accessCode",
            "https://example.org",
            "https://example.org#",
            "https://example.org#short",
            "https://example.org#$accessCode extra",
            "https://example.org#${"a".repeat(129)}",
            "https://user@example.org#$accessCode",
            "https://user:pass@example.org#$accessCode",
            "https://example.org?x=1#$accessCode",
            "example.org#$accessCode",
            "https://#$accessCode",
            accessCode,
            "",
            "https://example.org/${"a".repeat(600)}#$accessCode",
        )
        for (wrong in wrongs) {
            assertNull(wrong, ConnectionCode.parse(wrong))
            assertEquals(wrong, PastedKey.Refused(KeyFormatProblem.NOT_A_CONNECTION_CODE), parsePastedKey(KeyService.OWN_SERVER, wrong))
        }
    }

    @Test
    fun `it is stored in one form and not printed by accident`() {
        val code = requireNotNull(ConnectionCode.parse("https://example.org/#$accessCode"))
        assertEquals(PastedKey.Usable(ApiKey(code.text)), parsePastedKey(KeyService.OWN_SERVER, "https://example.org/#$accessCode"))
        assertFalse("$code".contains("TEST_ONLY") || "$code".contains("example"))
    }

    @Test
    fun `a connection code is no key of another service`() {
        for (service in KeyService.entries - KeyService.OWN_SERVER) {
            assertFalse(parsePastedKey(service, "https://example.org#$accessCode") is PastedKey.Usable)
        }
    }
}
