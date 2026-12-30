package cn.anitabi.navigator.update

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdaterTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = TestScope(StandardTestDispatcher())
    private var now = 1_000_000L
    private val current = AppVersion(0, 4, 2)
    private val installed = ApkIdentity("cn.anitabi.navigator", 17, setOf("key"), setOf("key"))
    private fun release(version: AppVersion = AppVersion(0, 4, 3), sha256: String = "b".repeat(64)) =
        AppRelease(version, ReleaseRules.apkUrl(version), 50L shl 20, sha256)

    private inner class FakeSource : ReleaseSource {
        var answer: () -> ReleaseCheck = { ReleaseCheck.Latest(null, null) }
        val etags = mutableListOf<String?>()
        override suspend fun latest(etag: String?): ReleaseCheck {
            etags += etag
            return answer()
        }
    }

    private inner class FakeDownloader : ApkDownloader {
        val files = mutableMapOf<String, File>()
        var failure: UpdateFailure? = null
        var fetches = 0
        var clears = 0
        override suspend fun fetch(release: AppRelease, onProgress: DownloadProgress): File {
            fetches++
            failure?.let { throw UpdateException(it, "test") }
            onProgress(release.sizeBytes / 2)
            onProgress(release.sizeBytes)
            return folder.newFile().also { files[release.sha256] = it }
        }
        override suspend fun complete(release: AppRelease): File? = files[release.sha256]?.takeIf { it.isFile }
        override suspend fun clear() {
            clears++
            files.values.forEach { it.delete() }
            files.clear()
        }
    }

    private inner class FakeInspector : ApkInspector {
        var candidate: ApkIdentity? = installed.copy(versionCode = 18)
        override fun installed() = installed
        override fun inspect(apk: File) = candidate
    }

    private class MemoryStore : UpdateStore {
        var saved: Pair<AppRelease, String?>? = null
        var rejection: Rejection? = null
        var prompt: InstallPrompt? = null
        override fun latest() = saved
        override fun saveLatest(release: AppRelease?, etag: String?) {
            saved = release?.let { it to etag }
        }
        override fun rejected() = rejection
        override fun reject(rejection: Rejection) {
            this.rejection = rejection
        }
        override fun clearRejection() {
            rejection = null
        }
        override fun lastPrompt() = prompt
        override fun savePrompt(prompt: InstallPrompt) {
            this.prompt = prompt
        }
    }

    private val source = FakeSource()
    private val downloader = FakeDownloader()
    private val inspector = FakeInspector()
    private val store = MemoryStore()
    private var downloadsAllowed = true

    private fun updater(automatic: Boolean = true, version: AppVersion? = current) = AppUpdater(
        source, downloader, inspector, store, version, automatic, { downloadsAllowed }, scope, clock = { now },
    )

    private fun AppUpdater.foreground() {
        onForeground()
        scope.advanceUntilIdle()
    }

    @Test
    fun aNewerReleaseIsDownloadedCheckedAndReady() {
        source.answer = { ReleaseCheck.Latest(release(), "W/\"1\"") }
        val updater = updater()
        updater.foreground()
        val ready = updater.state.value as UpdateState.Ready
        assertEquals(AppVersion(0, 4, 3), ready.version)
        assertEquals(1, downloader.fetches)
        assertEquals(release() to "W/\"1\"", store.saved)
    }

    @Test
    fun theSameOrAnOlderReleaseIsUpToDateAndLeavesNoFiles() {
        for (version in listOf(current, AppVersion(0, 4, 1))) {
            source.answer = { ReleaseCheck.Latest(release(version), null) }
            val updater = updater()
            updater.foreground()
            assertEquals(UpdateState.UpToDate, updater.state.value)
        }
        source.answer = { ReleaseCheck.Latest(null, null) }
        updater().foreground()
        assertEquals(0, downloader.fetches)
        assertEquals(3, downloader.clears)
    }

    @Test
    fun debugBuildsAndOddVersionsDoNotCheckByThemselves() {
        updater(automatic = false).foreground()
        updater(version = null).foreground()
        assertTrue(source.etags.isEmpty())
        val manual = updater(automatic = false)
        source.answer = { ReleaseCheck.Latest(release(), null) }
        assertNull(manual.onUserRequest())
        scope.advanceUntilIdle()
        assertTrue(manual.state.value is UpdateState.Ready)
    }

    @Test
    fun comingBackChecksAgainOnlyAfterTheInterval() {
        val updater = updater()
        updater.foreground()
        now += AppUpdater.CHECK_INTERVAL_MS - 1
        updater.foreground()
        assertEquals(1, source.etags.size)
        now += 1
        updater.foreground()
        assertEquals(2, source.etags.size)
    }

    @Test
    fun anUnchangedReleaseIsTakenFromWhatWasSaved() {
        source.answer = { ReleaseCheck.Latest(release(), "W/\"1\"") }
        updater().foreground()
        source.answer = { ReleaseCheck.Unchanged }
        val second = updater()
        second.foreground()
        assertEquals(listOf(null, "W/\"1\""), source.etags)
        assertTrue(second.state.value is UpdateState.Ready)
    }

    @Test
    fun withGitHubOutOfReachAFinishedDownloadIsStillOffered() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        updater().foreground()
        source.answer = { throw IOException("offline") }
        val offline = updater()
        offline.foreground()
        assertTrue(offline.state.value is UpdateState.Ready)
        downloader.files.clear()
        val nothing = updater()
        nothing.foreground()
        assertEquals(UpdateState.Failed(UpdateFailure.CHECK_FAILED), nothing.state.value)
    }

    @Test
    fun dataSaverLeavesTheDownloadToTheUser() {
        downloadsAllowed = false
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        assertEquals(UpdateState.Available(AppVersion(0, 4, 3), 50L shl 20), updater.state.value)
        assertEquals(0, downloader.fetches)
        assertNull(updater.onUserRequest())
        scope.advanceUntilIdle()
        assertTrue(updater.state.value is UpdateState.Ready)
    }

    @Test
    fun anApkThatCannotReplaceTheAppIsDeletedAndNotFetchedAgainByItself() {
        inspector.candidate = installed.copy(versionCode = 18, signers = setOf("debug"), lineage = setOf("debug"))
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        assertEquals(UpdateState.Failed(UpdateFailure.NOT_INSTALLABLE, AppVersion(0, 4, 3)), updater.state.value)
        assertEquals(Rejection("b".repeat(64), UpdateFailure.NOT_INSTALLABLE), store.rejection)
        assertTrue(downloader.files.isEmpty())
        now += AppUpdater.CHECK_INTERVAL_MS
        updater.foreground()
        assertEquals(1, downloader.fetches)
        updater.onUserRequest()
        scope.advanceUntilIdle()
        assertEquals(2, downloader.fetches)
        // A new release is a new chance.
        inspector.candidate = installed.copy(versionCode = 19)
        source.answer = { ReleaseCheck.Latest(release(AppVersion(0, 4, 4), "c".repeat(64)), null) }
        now += AppUpdater.CHECK_INTERVAL_MS
        updater.foreground()
        assertTrue(updater.state.value is UpdateState.Ready)
    }

    @Test
    fun aBrokenDownloadIsNotFetchedAgainButAnInterruptedOneIs() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        downloader.failure = UpdateFailure.DOWNLOAD_FAILED
        val updater = updater()
        updater.foreground()
        assertEquals(UpdateState.Failed(UpdateFailure.DOWNLOAD_FAILED, AppVersion(0, 4, 3)), updater.state.value)
        now += AppUpdater.CHECK_INTERVAL_MS
        downloader.failure = UpdateFailure.BROKEN_DOWNLOAD
        updater.foreground()
        assertEquals(2, downloader.fetches)
        now += AppUpdater.CHECK_INTERVAL_MS
        updater.foreground()
        assertEquals(2, downloader.fetches)
        assertEquals(UpdateState.Failed(UpdateFailure.BROKEN_DOWNLOAD, AppVersion(0, 4, 3)), updater.state.value)
    }

    @Test
    fun aGoodDownloadAfterABrokenOneStaysReady() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        downloader.failure = UpdateFailure.BROKEN_DOWNLOAD
        val updater = updater()
        updater.foreground()
        assertEquals(UpdateState.Failed(UpdateFailure.BROKEN_DOWNLOAD, AppVersion(0, 4, 3)), updater.state.value)

        downloader.failure = null
        updater.onUserRequest()
        scope.advanceUntilIdle()
        assertTrue(updater.state.value is UpdateState.Ready)

        now += AppUpdater.CHECK_INTERVAL_MS
        updater.foreground()
        assertTrue("the next look at GitHub: ${updater.state.value}", updater.state.value is UpdateState.Ready)

        // The next start of the app, with GitHub out of reach.
        source.answer = { throw IOException("Synthetic network failure") }
        val restarted = updater()
        restarted.foreground()
        assertTrue("without GitHub: ${restarted.state.value}", restarted.state.value is UpdateState.Ready)
    }

    @Test
    fun progressIsReportedInWholePercents() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        lateinit var updater: AppUpdater
        val seen = mutableListOf<UpdateState>()
        val stepping = object : ApkDownloader by downloader {
            override suspend fun fetch(release: AppRelease, onProgress: DownloadProgress): File {
                for (downloaded in listOf(release.sizeBytes / 3, release.sizeBytes / 3 + 1, release.sizeBytes)) {
                    onProgress(downloaded)
                    seen += updater.state.value
                }
                return folder.newFile()
            }
        }
        updater = AppUpdater(source, stepping, inspector, store, current, true, { true }, scope, clock = { now })
        updater.foreground()
        assertEquals(listOf(33, 33, 100), seen.map { (it as UpdateState.Downloading).percent })
        assertTrue(updater.state.value is UpdateState.Ready)
    }

    @Test
    fun theInstallerIsOfferedOutsideTripsAndNotOverAndOverAgain() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        assertNull(updater.apkToPrompt(navigating = true))
        val apk = updater.apkToPrompt(navigating = false)
        assertTrue(apk!!.isFile)
        now += AppUpdater.PROMPT_INTERVAL_MS - 1
        assertNull(updater.apkToPrompt(navigating = false))
        // The settings row installs whenever it is tapped.
        assertEquals(apk, updater.onUserRequest())
        now += AppUpdater.PROMPT_INTERVAL_MS
        assertEquals(apk, updater.apkToPrompt(navigating = false))
    }

    @Test
    fun aRestartDoesNotBringTheInstallerUpAgainTooSoon() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val first = updater()
        first.foreground()
        assertTrue(first.apkToPrompt(navigating = false)!!.isFile)
        // The user says no and opens the app again: the APK is still there and nothing asks.
        now += AppUpdater.PROMPT_INTERVAL_MS - 1
        val second = updater()
        second.foreground()
        assertTrue(second.state.value is UpdateState.Ready)
        assertNull(second.apkToPrompt(navigating = false))
        // The settings row installs whenever it is tapped.
        assertTrue(second.onUserRequest()!!.isFile)
        now += AppUpdater.PROMPT_INTERVAL_MS
        val third = updater()
        third.foreground()
        assertTrue(third.apkToPrompt(navigating = false)!!.isFile)
    }

    @Test
    fun aNewerReleaseMayAskAtOnce() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        updater.apkToPrompt(navigating = false)
        source.answer = { ReleaseCheck.Latest(release(AppVersion(0, 4, 4), "c".repeat(64)), null) }
        now += AppUpdater.CHECK_INTERVAL_MS
        updater.foreground()
        assertTrue(updater.apkToPrompt(navigating = false)!!.isFile)
        assertNull(updater.apkToPrompt(navigating = false))
    }

    @Test
    fun aClockSetBackHoldsUpNeitherTheCheckNorTheInstaller() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        updater.apkToPrompt(navigating = false)
        now -= 24 * 60 * 60 * 1000L
        updater.foreground()
        assertEquals(2, source.etags.size)
        assertTrue(updater.apkToPrompt(navigating = false)!!.isFile)
    }

    @Test
    fun anUpdateTheUserAskedForOpensAsSoonAsItIsThere() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        updater.apkToPrompt(navigating = false)
        // The installer did not open. Tapping the row looks for the APK again, and then it is tried again.
        updater.onInstallerUnavailable()
        assertNull(updater.onUserRequest())
        scope.advanceUntilIdle()
        assertTrue(updater.apkToPrompt(navigating = false)!!.isFile)
        assertNull(updater.apkToPrompt(navigating = false))
    }

    @Test
    fun aTapDuringTheAutomaticDownloadCountsAsAsking() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val earlier = updater()
        earlier.foreground()
        earlier.apkToPrompt(navigating = false)
        val updater = updater()
        updater.onForeground()
        assertNull(updater.onUserRequest())
        scope.advanceUntilIdle()
        assertTrue(updater.apkToPrompt(navigating = false)!!.isFile)
    }

    @Test
    fun aClearedCacheMeansCheckingAgain() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        downloader.files.values.forEach { it.delete() }
        assertNull(updater.apkToPrompt(navigating = false))
        assertEquals(UpdateState.Idle, updater.state.value)
        updater.foreground()
        assertEquals(2, source.etags.size)
        assertTrue(updater.state.value is UpdateState.Ready)
    }

    @Test
    fun anUnexpectedErrorShowsAsAFailureInsteadOfEndingTheApp() {
        downloadsAllowed = false
        source.answer = { ReleaseCheck.Latest(release(), null) }
        // The system clears the cache while the saved APK is being hashed.
        val clearedMidCheck = object : ApkDownloader by downloader {
            override suspend fun complete(release: AppRelease): File? = throw FileNotFoundException("cleared")
        }
        val updater = AppUpdater(source, clearedMidCheck, inspector, store, current, true, { downloadsAllowed }, scope, clock = { now })
        updater.foreground()
        assertEquals(UpdateState.Failed(UpdateFailure.CHECK_FAILED), updater.state.value)
        assertNull(updater.onUserRequest())
        scope.advanceUntilIdle()
        assertTrue(updater.state.value is UpdateState.Ready)
    }

    @Test
    fun anUnexpectedErrorWhileDownloadingCanBeContinued() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val failing = object : ApkDownloader by downloader {
            override suspend fun fetch(release: AppRelease, onProgress: DownloadProgress): File {
                onProgress(release.sizeBytes / 2)
                throw IllegalStateException("closed")
            }
        }
        val updater = AppUpdater(source, failing, inspector, store, current, true, { true }, scope, clock = { now })
        updater.foreground()
        assertEquals(UpdateState.Failed(UpdateFailure.DOWNLOAD_FAILED, AppVersion(0, 4, 3)), updater.state.value)
    }

    @Test
    fun anInstallerThatWillNotOpenIsReported() {
        source.answer = { ReleaseCheck.Latest(release(), null) }
        val updater = updater()
        updater.foreground()
        updater.onInstallerUnavailable()
        assertEquals(UpdateState.Failed(UpdateFailure.INSTALLER_UNAVAILABLE, AppVersion(0, 4, 3)), updater.state.value)
    }

    @Test
    fun mirrorWorksAloneAndConflictingDigestsFailClosed() = kotlinx.coroutines.test.runTest {
        val github = FakeSource()
        val site = FakeSource()
        val both = DualSource(CachedSource(github, MemoryStore()), CachedSource(site, MemoryStore()))
        github.answer = { throw IOException() }
        site.answer = { ReleaseCheck.Latest(release(), "site") }
        assertEquals(release(), (both.latest(null) as ReleaseCheck.Latest).release)
        site.answer = { ReleaseCheck.Unchanged }
        github.answer = { ReleaseCheck.Latest(release(sha256 = "c".repeat(64)), "github") }
        assertTrue(runCatching { both.latest(null) }.exceptionOrNull() is ReleaseConflict)
        assertEquals("site", site.etags.last())
        assertNull(github.etags.last())
        github.answer = { ReleaseCheck.Latest(release(AppVersion(1, 0, 0)), "new") }
        assertEquals(AppVersion(1, 0, 0), (both.latest(null) as ReleaseCheck.Latest).release?.version)
    }
}
