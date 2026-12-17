package cn.anitabi.navigator.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

/** Who an APK is: its package, its build number and the SHA-256 of its signing certificates. */
internal data class ApkIdentity(
    val packageName: String,
    val versionCode: Long,
    /** The certificates that sign it now. */
    val signers: Set<String>,
    /** [signers] and every certificate they were rotated from. */
    val lineage: Set<String>,
)

/**
 * Whether [candidate] may replace [installed]: the same package, a higher build number, and signed
 * by the installed app's key or a key rotated from it. Android checks the signature again when it
 * installs; this check keeps the app from offering an APK the system would refuse.
 */
internal fun canReplace(installed: ApkIdentity, candidate: ApkIdentity): Boolean =
    candidate.packageName == installed.packageName &&
        candidate.versionCode > installed.versionCode &&
        installed.signers.isNotEmpty() && candidate.signers.isNotEmpty() &&
        installed.signers.all { it in candidate.lineage }

internal interface ApkInspector {
    fun installed(): ApkIdentity

    /** Null when Android cannot read the file as a signed APK. */
    fun inspect(apk: File): ApkIdentity?
}

internal class PackageManagerApkInspector(private val context: Context) : ApkInspector {
    override fun installed(): ApkIdentity = identity(installedInfo()) ?: error("The installed app has no signature")

    override fun inspect(apk: File): ApkIdentity? = archiveInfo(apk)?.let(::identity)

    @Suppress("DEPRECATION")
    private fun installedInfo(): PackageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(FLAGS.toLong()))
    } else {
        context.packageManager.getPackageInfo(context.packageName, FLAGS)
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(apk: File): PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.packageManager.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(FLAGS.toLong()))
    } else {
        context.packageManager.getPackageArchiveInfo(apk.path, FLAGS)
    }

    @Suppress("DEPRECATION")
    private fun identity(info: PackageInfo): ApkIdentity? {
        val signing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.signingInfo else null
        val (signers, lineage) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && signing != null) {
            certificates(signing)
        } else {
            info.signatures.digests().let { it to it }
        }
        if (signers.isEmpty()) return null
        return ApkIdentity(info.packageName, PackageInfoCompat.getLongVersionCode(info), signers, lineage)
    }

    /** The signers, and with a single signer also every certificate it was rotated from. */
    @RequiresApi(Build.VERSION_CODES.P)
    private fun certificates(signing: SigningInfo): Pair<Set<String>, Set<String>> {
        val signers = signing.apkContentsSigners.digests()
        return if (signing.hasMultipleSigners()) signers to signers else signers to signers + signing.signingCertificateHistory.digests()
    }

    private fun Array<out Signature>?.digests(): Set<String> = orEmpty().map { certificate ->
        MessageDigest.getInstance("SHA-256").digest(certificate.toByteArray()).toHex()
    }.toSet()

    private companion object {
        /**
         * GET_SIGNATURES as well: on Android 9 an APK file's certificates are read only with that flag.
         * It is the multiple-certificate flaw of Android 4.4 and older that makes lint warn about it.
         */
        @Suppress("DEPRECATION")
        val FLAGS = PackageManager.GET_SIGNATURES or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0)
    }
}
