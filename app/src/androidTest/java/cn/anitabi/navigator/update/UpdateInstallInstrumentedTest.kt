package cn.anitabi.navigator.update

import android.content.Intent
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The parts of an update only a device can check, using this app's own APK as the "download":
 * reading package, build number and signing certificates from an APK file, the file provider, and
 * the intent the system installer receives. Run with `-e anitabiInstallHandoff true` to also open
 * the installer for that APK and confirm by hand that the system takes it. Confirming replaces the
 * app, so `am instrument` then reports "Process crashed."; the evidence is a new `lastUpdateTime`
 * in `dumpsys package`.
 */
@RunWith(AndroidJUnit4::class)
class UpdateInstallInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val updates = File(context.cacheDir, "updates")
    private lateinit var apk: File

    @Before
    fun copyOwnApk() {
        updates.mkdirs()
        apk = File(updates, "anitabi-v9.9.9.apk")
        File(context.applicationInfo.sourceDir).copyTo(apk, overwrite = true)
    }

    @After
    fun removeCopy() {
        if (InstrumentationRegistry.getArguments().getString(HANDOFF_ARGUMENT) != "true") updates.deleteRecursively()
    }

    @Test
    fun anApkFileReadsLikeTheInstalledApp() {
        val inspector = PackageManagerApkInspector(context)
        val installed = inspector.installed()
        val file = inspector.inspect(apk)
        assertEquals(installed, file)
        assertEquals(context.packageName, installed.packageName)
        assertTrue(installed.signers.isNotEmpty())
        assertTrue(installed.lineage.containsAll(installed.signers))
        // The same build may not replace itself; one build later it may.
        assertTrue(!canReplace(installed, file!!))
        assertTrue(canReplace(installed.copy(versionCode = installed.versionCode - 1), file))
    }

    @Test
    fun somethingThatIsNotAnApkHasNoIdentity() {
        val notApk = File(updates, "anitabi-v9.9.8.apk").apply { writeText("not an apk") }
        assertNull(PackageManagerApkInspector(context).inspect(notApk))
    }

    @Test
    fun theInstallerGetsAReadableContentUriForTheUpdateOnly() {
        val intent = installIntent(context, apk)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertEquals("content://${context.packageName}.updates/updates/anitabi-v9.9.9.apk", intent.data.toString())
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        val head = context.contentResolver.openInputStream(intent.data!!)!!.use { it.head() }
        assertArrayEquals(apk.inputStream().use { it.head() }, head)
        val outside = File(context.filesDir, "planner-draft")
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(context, "${context.packageName}.updates", outside)
        }
    }

    @Test
    fun theProviderIsNotOpenToOtherApps() {
        val provider = context.packageManager.resolveContentProvider("${context.packageName}.updates", 0)
        assertNotNull(provider)
        assertTrue(!provider!!.exported)
        assertTrue(provider.grantUriPermissions)
    }

    @Test
    fun handsTheApkToTheSystemInstaller() {
        assumeTrue(InstrumentationRegistry.getArguments().getString(HANDOFF_ARGUMENT) == "true")
        assertTrue(launchInstaller(context, apk))
        // Ending the test force-stops the app, which takes back the installer's read grant before it
        // has copied the APK. Stay alive while someone confirms; installing ends this process anyway.
        Thread.sleep(HANDOFF_WAIT_MS)
    }

    private fun InputStream.head(): ByteArray {
        val buffer = ByteArray(HEAD_BYTES)
        var filled = 0
        while (filled < buffer.size) {
            val read = read(buffer, filled, buffer.size - filled)
            if (read == -1) break
            filled += read
        }
        return buffer.copyOf(filled)
    }

    private companion object {
        const val HANDOFF_ARGUMENT = "anitabiInstallHandoff"
        const val HEAD_BYTES = 4096
        const val HANDOFF_WAIT_MS = 120_000L
    }
}
