package cn.anitabi.navigator.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A release number such as 0.4.2. Anything with a suffix, such as 0.4.2-rc1, is not a release. */
data class AppVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<AppVersion> {
    override fun compareTo(other: AppVersion): Int =
        compareValuesBy(this, other, AppVersion::major, AppVersion::minor, AppVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val PLAIN = Regex("""(\d{1,4})\.(\d{1,4})\.(\d{1,4})""")

        fun parse(text: String): AppVersion? = PLAIN.matchEntire(text)?.destructured?.let { (major, minor, patch) ->
            AppVersion(major.toInt(), minor.toInt(), patch.toInt())
        }
    }
}

/** The one APK of a published release that the app may download and hand to the system installer. */
data class AppRelease(val version: AppVersion, val apkUrl: String, val sizeBytes: Long, val sha256: String)

/** Where releases live and what they must look like. `docs/APP_UPDATE.md` and the release checklist repeat these rules. */
internal object ReleaseRules {
    private const val REPOSITORY = "realMisakaMikoto/junrei_navi"
    const val MIRROR = "https://afunnypersonlol0.site/junrei_navi/updates/"
    fun mirrorUrl(version: AppVersion) = MIRROR + apkName(version)
    const val LATEST_URL = "https://api.github.com/repos/$REPOSITORY/releases/latest"
    const val MIN_APK_BYTES = 1L shl 20
    const val MAX_APK_BYTES = 200L shl 20

    fun tag(version: AppVersion) = "v$version"
    fun apkName(version: AppVersion) = "anitabi-v$version.apk"
    fun apkUrl(version: AppVersion) = "https://github.com/$REPOSITORY/releases/download/${tag(version)}/${apkName(version)}"
}

@Serializable
internal data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
internal data class GitHubAsset(
    val name: String,
    val size: Long,
    val state: String? = null,
    /** `sha256:<hex>`, computed by GitHub when the asset was uploaded. */
    val digest: String? = null,
    @SerialName("browser_download_url") val downloadUrl: String,
)

private val SHA256_DIGEST = Regex("sha256:([0-9a-f]{64})")

/**
 * The release's APK, or null when this release is not one to install: a draft or prerelease, a tag
 * that is not `v<major>.<minor>.<patch>`, no single APK named after the tag, an APK still uploading,
 * an implausible size, a download address outside this repository's release, or no SHA-256.
 */
internal fun GitHubRelease.toAppRelease(): AppRelease? {
    if (draft || prerelease) return null
    val version = AppVersion.parse(tagName.removePrefix("v"))?.takeIf { ReleaseRules.tag(it) == tagName } ?: return null
    val apk = assets.singleOrNull { it.name == ReleaseRules.apkName(version) } ?: return null
    if (apk.state != "uploaded" || apk.size !in ReleaseRules.MIN_APK_BYTES..ReleaseRules.MAX_APK_BYTES) return null
    if (apk.downloadUrl != ReleaseRules.apkUrl(version)) return null
    val sha256 = apk.digest?.lowercase()?.let(SHA256_DIGEST::matchEntire)?.groupValues?.get(1) ?: return null
    return AppRelease(version, apk.downloadUrl, apk.size, sha256)
}
