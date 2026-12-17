package cn.anitabi.navigator.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import androidx.core.content.FileProvider
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.createAppUserAgentInterceptor
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/** Hands downloaded updates to the system installer, and nothing else: see `res/xml/update_files.xml`. */
class UpdateFileProvider : FileProvider()

private const val UPDATE_DIRECTORY = "updates"
private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
private const val CONNECT_TIMEOUT_SECONDS = 15L
private const val READ_TIMEOUT_SECONDS = 30L
private val GITHUB_HOSTS = setOf("api.github.com", "github.com")
private const val GITHUB_ASSET_HOST_SUFFIX = ".githubusercontent.com"

/** The updater the app uses: GitHub over HTTPS only, downloads in the app's private cache. */
internal fun createAppUpdater(context: Context): AppUpdater {
    val appContext = context.applicationContext
    val client = OkHttpClient.Builder()
        .addInterceptor(createAppUserAgentInterceptor())
        .addNetworkInterceptor(GitHubOnly)
        .followSslRedirects(false)
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    return AppUpdater(
        source = GitHubReleaseSource(client),
        downloader = UpdateDownloader(client, File(appContext.cacheDir, UPDATE_DIRECTORY)),
        inspector = PackageManagerApkInspector(appContext),
        store = PreferencesUpdateStore(appContext),
        current = AppVersion.parse(BuildConfig.VERSION_NAME),
        automatic = BuildConfig.AUTO_UPDATE,
        downloadsAllowed = { downloadsAllowed(appContext) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )
}

/** Every hop of an update request, redirects included, goes over HTTPS to GitHub or its asset hosts. */
internal object GitHubOnly : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!isGitHubUrl(chain.request().url)) throw IOException("Update requests go to GitHub only")
        return chain.proceed(chain.request())
    }
}

internal fun isGitHubUrl(url: HttpUrl): Boolean =
    url.isHttps && url.port == HttpUrl.defaultPort("https") &&
        (url.host in GITHUB_HOSTS || url.host.endsWith(GITHUB_ASSET_HOST_SUFFIX))

/** Data Saver on a metered network leaves the download to the user. */
internal fun downloadsAllowed(context: Context): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
    return !connectivity.isActiveNetworkMetered ||
        connectivity.restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
}

internal fun installIntent(context: Context, apk: File): Intent = Intent(Intent.ACTION_VIEW)
    .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.updates", apk), APK_MIME_TYPE)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)

/**
 * Opens the system installer for [apk]. Android asks the user to confirm the update, and the first
 * time to allow installs from this app. Returns false when no installer took it.
 */
fun launchInstaller(context: Context, apk: File): Boolean = try {
    context.startActivity(installIntent(context, apk))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: IllegalArgumentException) {
    false
} catch (_: SecurityException) {
    false
}
