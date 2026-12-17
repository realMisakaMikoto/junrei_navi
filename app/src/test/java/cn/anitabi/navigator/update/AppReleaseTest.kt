package cn.anitabi.navigator.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppReleaseTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val digest = "3493d5db826ea360a5bd55aecc021712aea1fa87e287003e0ffcf46e443842aa"

    private fun release(
        tag: String = "v0.4.2",
        name: String = "anitabi-v0.4.2.apk",
        url: String = "https://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.2/anitabi-v0.4.2.apk",
        size: Long = 55_747_628,
        state: String? = "uploaded",
        digest: String? = "sha256:${this.digest}",
        draft: Boolean = false,
        prerelease: Boolean = false,
        extraAssets: List<GitHubAsset> = emptyList(),
    ) = GitHubRelease(tag, draft, prerelease, listOf(GitHubAsset(name, size, state, digest, url)) + extraAssets)

    @Test
    fun versionsCompareByNumberNotText() {
        assertEquals(AppVersion(0, 4, 2), AppVersion.parse("0.4.2"))
        assertTrue(AppVersion.parse("0.10.0")!! > AppVersion.parse("0.9.9")!!)
        assertTrue(AppVersion.parse("1.0.0")!! > AppVersion.parse("0.99.99")!!)
        assertEquals("0.4.2", AppVersion(0, 4, 2).toString())
        for (odd in listOf("0.4", "0.4.2-rc1", "v0.4.2", "0.4.2.1", " 0.4.2", "a.b.c", "")) assertNull(odd, AppVersion.parse(odd))
    }

    @Test
    fun aPublishedReleaseGivesItsApk() {
        val parsed = release().toAppRelease()
        assertEquals(
            AppRelease(
                AppVersion(0, 4, 2),
                "https://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.2/anitabi-v0.4.2.apk",
                55_747_628,
                digest,
            ),
            parsed,
        )
    }

    @Test
    fun theRealApiAnswerParses() {
        // Shape of GitHub's answer for v0.4.1, cut down to the fields that matter plus one it ignores.
        val body = """
            {"tag_name":"v0.4.1","name":"v0.4.1","draft":false,"prerelease":false,"body":"notes",
             "assets":[
              {"name":"anitabi-v0.4.1.apk","size":55747628,"state":"uploaded","content_type":"application/vnd.android.package-archive",
               "digest":"sha256:$digest",
               "browser_download_url":"https://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.1/anitabi-v0.4.1.apk"},
              {"name":"anitabi-v0.4.1.apk.sha256","size":85,"state":"uploaded",
               "digest":"sha256:2b9ba2801fac13c5364e397953033ada56589fbacc754eb0ab4f76aa301ad795",
               "browser_download_url":"https://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.1/anitabi-v0.4.1.apk.sha256"}]}
        """.trimIndent()
        val parsed = json.decodeFromString(GitHubRelease.serializer(), body).toAppRelease()
        assertEquals(AppVersion(0, 4, 1), parsed?.version)
        assertEquals(55_747_628L, parsed?.sizeBytes)
        assertEquals(digest, parsed?.sha256)
    }

    @Test
    fun draftsPrereleasesAndOddTagsAreNotInstalled() {
        assertNull(release(draft = true).toAppRelease())
        assertNull(release(prerelease = true).toAppRelease())
        assertNull(release(tag = "0.4.2").toAppRelease())
        assertNull(release(tag = "v0.4.2-rc1").toAppRelease())
        assertNull(release(tag = "v0.04.2").toAppRelease())
    }

    @Test
    fun theApkMustBeNamedAfterTheTagUploadedAndPlausible() {
        assertNull(release(name = "anitabi-v0.4.1.apk").toAppRelease())
        assertNull(release(name = "app-release.apk").toAppRelease())
        assertNull(release(state = "open").toAppRelease())
        assertNull(release(state = null).toAppRelease())
        assertNull(release(size = 1_000).toAppRelease())
        assertNull(release(size = 500L shl 20).toAppRelease())
        val twin = GitHubAsset("anitabi-v0.4.2.apk", 55_747_628, "uploaded", "sha256:$digest", release().assets.single().downloadUrl)
        assertNull(release(extraAssets = listOf(twin)).toAppRelease())
    }

    @Test
    fun theDownloadMustBeThisRepositorysReleaseFile() {
        assertNull(release(url = "https://github.com/someone/else/releases/download/v0.4.2/anitabi-v0.4.2.apk").toAppRelease())
        assertNull(release(url = "https://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.1/anitabi-v0.4.2.apk").toAppRelease())
        assertNull(release(url = "http://github.com/realMisakaMikoto/junrei_navi/releases/download/v0.4.2/anitabi-v0.4.2.apk").toAppRelease())
        assertNull(release(url = "https://example.org/anitabi-v0.4.2.apk").toAppRelease())
    }

    @Test
    fun withoutGitHubsSha256ThereIsNothingToCheckAgainst() {
        assertNull(release(digest = null).toAppRelease())
        assertNull(release(digest = digest).toAppRelease())
        assertNull(release(digest = "sha512:$digest").toAppRelease())
        assertNull(release(digest = "sha256:${digest.drop(2)}").toAppRelease())
        assertEquals(digest, release(digest = "sha256:${digest.uppercase()}").toAppRelease()?.sha256)
    }

    @Test
    fun aNewerBuildSignedWithTheSameKeyMayReplaceTheApp() {
        val installed = ApkIdentity("cn.anitabi.navigator", 16, setOf("key"), setOf("key"))
        val next = installed.copy(versionCode = 17)
        assertTrue(canReplace(installed, next))
        assertFalse(canReplace(installed, installed))
        assertFalse(canReplace(installed, next.copy(versionCode = 15)))
        assertFalse(canReplace(installed, next.copy(packageName = "cn.anitabi.other")))
        assertFalse(canReplace(installed, next.copy(signers = setOf("other"), lineage = setOf("other"))))
        assertFalse(canReplace(installed, next.copy(signers = emptySet(), lineage = setOf("key"))))
        assertFalse(canReplace(installed.copy(signers = emptySet()), next))
        // A key rotated from the installed one is accepted, as Android accepts it.
        assertTrue(canReplace(installed, next.copy(signers = setOf("new"), lineage = setOf("key", "new"))))
    }
}
