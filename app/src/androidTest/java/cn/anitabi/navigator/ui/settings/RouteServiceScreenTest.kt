package cn.anitabi.navigator.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.KeyProblem
import cn.anitabi.navigator.data.network.direct.UsageCounter
import cn.anitabi.navigator.security.ApiKey
import cn.anitabi.navigator.security.ApiKeys
import cn.anitabi.navigator.security.KeyService
import cn.anitabi.navigator.ui.NoWebApp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.assertIsWhole
import cn.anitabi.navigator.ui.copy.KeyCopy
import cn.anitabi.navigator.ui.copy.SettingsCopy
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.setContentIn
import cn.anitabi.navigator.ui.textLayout
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The page for the route service, with a desk that keeps everything in memory and asks nobody. */
class RouteServiceScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val desk = MemoryKeyDesk()
    private val clipboard = FakeClipboard()

    private fun show() {
        composeRule.setContent {
            AnitabiTheme {
                CompositionLocalProvider(LocalClipboard provides clipboard, LocalUriHandler provides NoWebApp) {
                    RouteServiceScreen(desk, onBack = {})
                }
            }
        }
        awaitKeys()
        composeRule.letButtonsSettle()
    }

    /** They are read on another thread, which no test waits for by itself. */
    private fun awaitKeys() = composeRule.waitUntil(KEYS_READ_WITHIN_MILLIS) {
        composeRule.onAllNodesWithText(KeyCopy.READING).fetchSemanticsNodes().isEmpty()
    }

    private fun tap(tag: String) = composeRule.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun eachChoiceShowsOnlyWhatItNeeds() {
        desk.choose(RouteSource.OFFICIAL)
        show()
        composeRule.onNodeWithTag(TestTags.routeSource("OFFICIAL")).assertIsSelected()
        composeRule.onNodeWithTag(TestTags.keyPaste(MAPBOX)).assertExists()
        listOf(AMAP, GOOGLE, SERVER).forEach { composeRule.onNodeWithTag(TestTags.keyPaste(it)).assertDoesNotExist() }

        tap(TestTags.routeSource("OWN_KEYS"))
        assertEquals(RouteSource.OWN_KEYS, desk.source())
        listOf(GOOGLE, MAPBOX).forEach { composeRule.onNodeWithTag(TestTags.keyPaste(it)).assertExists() }
        composeRule.onNodeWithTag(TestTags.keyPaste(SERVER)).assertDoesNotExist()

        tap(TestTags.routeSource("OWN_SERVER"))
        assertEquals(RouteSource.OWN_SERVER, desk.source())
        listOf(SERVER, MAPBOX).forEach { composeRule.onNodeWithTag(TestTags.keyPaste(it)).assertExists() }
        listOf(AMAP, GOOGLE).forEach { composeRule.onNodeWithTag(TestTags.keyPaste(it)).assertDoesNotExist() }
    }

    @Test
    fun aChoiceThePhoneCouldNotKeepLeavesTheOldOne() {
        desk.hasRoom = false
        show()
        tap(TestTags.routeSource("OWN_SERVER"))
        composeRule.onNodeWithText(SettingsCopy.NOT_KEPT).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.routeSource("OWN_KEYS")).assertIsSelected()
        composeRule.onNodeWithTag(TestTags.keyPaste(AMAP)).assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.keyPaste(GOOGLE)).assertExists()

        desk.hasRoom = true
        tap(TestTags.routeSource("OWN_SERVER"))
        composeRule.onNodeWithTag(TestTags.routeSource("OWN_SERVER")).assertIsSelected()
        composeRule.onNodeWithText(SettingsCopy.NOT_KEPT).assertDoesNotExist()
    }

    @Test
    fun theChoiceStandsUnderItsOwnLabelAsEveryGroupOfSettingsDoes() {
        show()
        val title = composeRule.onNodeWithText(KeyCopy.TITLE).fetchSemanticsNode().boundsInRoot
        val label = composeRule.onNodeWithText(KeyCopy.CHOICE).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val first = composeRule.onNodeWithTag(TestTags.routeSource("OFFICIAL")).fetchSemanticsNode().boundsInRoot
        assertTrue(title.bottom < label.top)
        assertTrue(label.bottom < first.top)
    }

    @Test
    fun theHelpPageSaysOnTheSpotWhenNoAppCanShowIt() {
        desk.choose(RouteSource.OWN_SERVER)
        show()
        composeRule.onNodeWithText(KeyCopy.HOW_TO_SERVER).performScrollTo().performClick()
        composeRule.onNode(hasText(KeyCopy.HOW_TO_SERVER) and hasText(SettingsCopy.NO_WEB_APP)).assertIsDisplayed()
    }

    @Test
    fun aLongServerNameWrapsAndLeavesItsLabelOnOneLine() {
        val host = "routes-for-the-whole-pilgrimage-club.example.org"
        desk.choose(RouteSource.OWN_SERVER)
        desk.state.value = mapOf(KeyService.OWN_SERVER to ApiKey("https://$host#${"TEST_ONLY_".repeat(4)}"))
        composeRule.setContentIn(360.dp, 720.dp) { RouteServiceScreen(desk, onBack = {}) }
        awaitKeys()

        composeRule.onNodeWithText(host).performScrollTo().assertIsWhole()
        assertEquals(1, composeRule.onNodeWithText(KeyCopy.SERVER).textLayout().lineCount)
    }

    @Test
    fun aServerShowsItsNameButNeverItsCodeAndSaysWhatItCanDo() {
        desk.choose(RouteSource.OWN_SERVER)
        clipboard.copied = "https://routes.example.org"
        show()
        tap(TestTags.keyPaste(SERVER))
        composeRule.onNodeWithText(KeyCopy.NOT_A_CODE).performScrollTo().assertIsDisplayed()

        val accessCode = "TEST_ONLY_".repeat(4)
        clipboard.copied = "https://routes.example.org/#$accessCode"
        tap(TestTags.keyPaste(SERVER))
        composeRule.onNodeWithText("routes.example.org").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("TEST_ONLY_", substring = true).fetchSemanticsNodes().size)
        assertEquals(ApiKey("https://routes.example.org#$accessCode"), desk.keys.key(KeyService.OWN_SERVER))

        desk.offers = setOf(MapProvider.TRANSITOUS)
        tap(TestTags.keyTest(SERVER))
        composeRule.onNodeWithText(KeyCopy.serverWorks(desk.offers)).performScrollTo().assertIsDisplayed()
        desk.failure = ApiException.KeyRejected(KeyService.OWN_SERVER, KeyProblem.INVALID)
        tap(TestTags.keyTest(SERVER))
        composeRule.onNodeWithText(KeyCopy.CODE_REFUSED).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun aPastedKeyIsSavedAndOnlyItsEndIsShown() {
        clipboard.copied = " $KEY\n"
        show()
        composeRule.onNodeWithTag(TestTags.keyTest(GOOGLE)).assertDoesNotExist()
        tap(TestTags.keyPaste(GOOGLE))

        composeRule.onNodeWithText(KeyCopy.SAVED).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(KeyCopy.filled("0001")).performScrollTo().assertIsDisplayed()
        composeRule.onAllNodesWithText(KEY, substring = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        assertEquals(mapOf(KeyService.GOOGLE to ApiKey(KEY)), desk.keys.keys.value)
    }

    @Test
    fun whatIsNoKeyIsRefusedAndTheOldKeyStays() {
        desk.state.value = mapOf(KeyService.MAPBOX to ApiKey("pk.$KEY"))
        clipboard.copied = "sk.$KEY"
        show()
        tap(TestTags.keyPaste(MAPBOX))
        composeRule.onNodeWithText(KeyCopy.SECRET_TOKEN).performScrollTo().assertIsDisplayed()

        clipboard.copied = null
        tap(TestTags.keyPaste(MAPBOX))
        composeRule.onNodeWithText(KeyCopy.NOTHING_COPIED).performScrollTo().assertIsDisplayed()
        assertEquals(ApiKey("pk.$KEY"), desk.keys.key(KeyService.MAPBOX))
    }

    @Test
    fun theTestSaysWhatIsWrongAndShowsWhatItUsed() {
        desk.state.value = mapOf(KeyService.GOOGLE to ApiKey(KEY))
        desk.failure = ApiException.KeyRejected(KeyService.GOOGLE, KeyProblem.BILLING)
        show()
        // Routes and travel times both start at nothing.
        assertEquals(2, composeRule.onAllNodesWithText(KeyCopy.used(0, 9_000)).fetchSemanticsNodes().size)
        tap(TestTags.keyTest(GOOGLE))
        composeRule.onNodeWithText(KeyCopy.rejected(KeyService.GOOGLE, KeyProblem.BILLING)).performScrollTo().assertIsDisplayed()

        desk.failure = null
        tap(TestTags.keyTest(GOOGLE))
        composeRule.onNodeWithText(KeyCopy.WORKS).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(KeyCopy.used(2, 9_000)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun deletingAsksFirst() {
        desk.state.value = mapOf(KeyService.GOOGLE to ApiKey(KEY))
        show()
        tap(TestTags.keyDelete(GOOGLE))
        composeRule.onNodeWithText(KeyCopy.deleteTitle(KeyService.GOOGLE)).assertIsDisplayed()
        composeRule.letButtonsSettle()
        composeRule.onNodeWithText(KeyCopy.KEEP).performClick()
        assertEquals(1, desk.keys.keys.value.size)

        tap(TestTags.keyDelete(GOOGLE))
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.KEY_DELETE_CONFIRM).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyMap<KeyService, ApiKey>(), desk.keys.keys.value)
    }

    @Test
    fun aKeyThePhoneCouldNotDeleteIsStillShown() {
        desk.state.value = mapOf(KeyService.GOOGLE to ApiKey(KEY))
        desk.hasRoom = false
        show()
        tap(TestTags.keyDelete(GOOGLE))
        composeRule.letButtonsSettle()
        composeRule.onNodeWithTag(TestTags.KEY_DELETE_CONFIRM).performClick()
        composeRule.onNodeWithText(SettingsCopy.NOT_KEPT).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(KeyCopy.filled("0001")).performScrollTo().assertIsDisplayed()
    }

    private class MemoryKeyDesk : KeyDesk {
        val state = MutableStateFlow<Map<KeyService, ApiKey>>(emptyMap())
        var hasRoom = true
        var offers = emptySet<MapProvider>()
        private var source = RouteSource.OWN_KEYS
        var failure: ApiException? = null
        private var checks = 0

        override val keys = object : ApiKeys {
            override val keys get() = state
        }

        override fun source(): RouteSource = source

        override fun choose(source: RouteSource): Boolean {
            if (hasRoom) this.source = source
            return hasRoom
        }

        override suspend fun checkServer(): Set<MapProvider> {
            failure?.let { throw it }
            return offers
        }

        override suspend fun save(service: KeyService, key: ApiKey): Boolean {
            state.update { it + (service to key) }
            return true
        }

        override suspend fun remove(service: KeyService): Boolean {
            if (hasRoom) state.update { it - service }
            return hasRoom
        }

        override suspend fun check(service: KeyService) {
            checks++
            failure?.let { throw it }
        }

        override suspend fun used(counter: UsageCounter): Int = if (counter == UsageCounter.GOOGLE_ROUTES) checks else 0
    }

    private class FakeClipboard : Clipboard {
        var copied: String? = null

        override suspend fun getClipEntry(): ClipEntry? = copied?.let { ClipEntry(ClipData.newPlainText("TEST_ONLY", it)) }
        override suspend fun setClipEntry(clipEntry: ClipEntry?) = error("The page never writes to the clipboard")
        override val nativeClipboard: ClipboardManager
            get() = error("The page only reads through getClipEntry")
    }

    private companion object {
        const val KEYS_READ_WITHIN_MILLIS = 5_000L
        const val KEY = "TEST_ONLY_KEY_0001"
        const val AMAP = "AMAP"
        val GOOGLE = KeyService.GOOGLE.name
        val MAPBOX = KeyService.MAPBOX.name
        val SERVER = KeyService.OWN_SERVER.name
    }
}
