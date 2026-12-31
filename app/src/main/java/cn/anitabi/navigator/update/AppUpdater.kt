package cn.anitabi.navigator.update

import androidx.annotation.MainThread
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the updater is doing, for the settings row and the install prompt. */
sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object UpToDate : UpdateState

    /** A newer release that waits for the user because Data Saver is on. */
    data class Available(val version: AppVersion, val sizeBytes: Long) : UpdateState
    data class Downloading(val version: AppVersion, val percent: Int, val bytes: Long = 0, val speed: Long = 0, val switching: Boolean = false) : UpdateState

    /** Downloaded and checked; the system installer can take it. */
    data class Ready(val version: AppVersion, val apk: File) : UpdateState
    data class Failed(val failure: UpdateFailure, val version: AppVersion? = null) : UpdateState
}

/**
 * Keeps the app on the latest GitHub release. Whenever the app comes to the foreground, and at most
 * every [CHECK_INTERVAL_MS], it asks GitHub for the latest release. A newer one is downloaded at once
 * (unless Data Saver is on), checked against GitHub's SHA-256, this app's package name, a higher build
 * number and this app's signing key, and offered to the system installer, which asks the user to
 * confirm. Nothing is offered while a trip is being navigated.
 */
class AppUpdater internal constructor(
    private val source: ReleaseSource,
    private val downloader: ApkDownloader,
    private val inspector: ApkInspector,
    private val store: UpdateStore,
    /** Null when this build's version name is not a plain release number; the updater then stays idle. */
    private val current: AppVersion?,
    /** False in debug builds: they are signed with another key, so a release could never replace them. */
    private val automatic: Boolean,
    private val downloadsAllowed: () -> Boolean,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutableState = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()
    private var job: Job? = null
    private var lastCheck: Long? = null

    /** The user tapped the update row and the APK was not there yet: the installer opens as soon as it is. */
    private var isUserWaiting = false

    /** The app came to the foreground. */
    @MainThread
    fun onForeground() {
        if (!automatic) return
        if (lastCheck?.let { isWithin(CHECK_INTERVAL_MS, since = it) } == true) return
        start(userAsked = false)
    }

    /** The user tapped the update row: returns the APK to install now, or starts a check and download. */
    @MainThread
    fun onUserRequest(): File? {
        val ready = state.value as? UpdateState.Ready
        if (ready != null && ready.apk.isFile) return prompt(ready)
        start(userAsked = true)
        return null
    }

    /** The APK to show the installer for now, or null: nothing ready, a trip running, or shown too recently. */
    @MainThread
    fun apkToPrompt(navigating: Boolean): File? {
        val ready = state.value as? UpdateState.Ready ?: return null
        if (navigating || (!isUserWaiting && wasJustPrompted(ready.version))) return null
        if (!ready.apk.isFile) {
            // The system cleared the cache; the next check downloads it again.
            mutableState.value = UpdateState.Idle
            lastCheck = null
            return null
        }
        return prompt(ready)
    }

    private fun prompt(ready: UpdateState.Ready): File {
        isUserWaiting = false
        store.savePrompt(InstallPrompt(ready.version, clock()))
        return ready.apk
    }

    /** The pause is for the version the user has just put off. A newer one may ask at once. */
    private fun wasJustPrompted(version: AppVersion): Boolean =
        store.lastPrompt()?.let { it.version == version && isWithin(PROMPT_INTERVAL_MS, since = it.atMillis) } == true

    /** A moment that lies ahead means the phone's clock was set back since: nothing is held up by that. */
    private fun isWithin(intervalMillis: Long, since: Long): Boolean = clock() - since in 0 until intervalMillis

    /** No installer took the APK the app tried to hand over. */
    @MainThread
    fun onInstallerUnavailable() {
        val ready = state.value as? UpdateState.Ready ?: return
        mutableState.value = UpdateState.Failed(UpdateFailure.INSTALLER_UNAVAILABLE, ready.version)
    }

    private fun start(userAsked: Boolean) {
        val current = current ?: return
        if (job?.isActive == true) {
            isUserWaiting = isUserWaiting || userAsked
            return
        }
        isUserWaiting = userAsked
        lastCheck = clock()
        job = scope.launch {
            try {
                update(current, userAsked)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Storage or the system failed where no step expected it, such as the cache being
                // cleared mid-check. Show it in Settings, where a tap tries again, instead of crashing.
                val downloading = state.value as? UpdateState.Downloading
                mutableState.value = if (downloading != null) {
                    UpdateState.Failed(UpdateFailure.DOWNLOAD_FAILED, downloading.version)
                } else {
                    UpdateState.Failed(UpdateFailure.CHECK_FAILED)
                }
            }
        }
    }

    private suspend fun update(current: AppVersion, userAsked: Boolean) {
        mutableState.value = UpdateState.Checking
        val release = try {
            latestRelease()
        } catch (_: ReleaseConflict) {
            mutableState.value = UpdateState.Failed(UpdateFailure.CHECK_FAILED)
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            offerSavedDownload(current)
            return
        }
        val rejected = store.rejected()?.takeIf { it.sha256 == release?.sha256 }
        when {
            release == null || release.version <= current -> {
                downloader.clear()
                mutableState.value = UpdateState.UpToDate
            }
            !userAsked && rejected != null -> mutableState.value = UpdateState.Failed(rejected.failure, release.version)
            !userAsked && !downloadsAllowed() && downloader.complete(release) == null ->
                mutableState.value = UpdateState.Available(release.version, release.sizeBytes)
            else -> download(release)
        }
    }

    private suspend fun latestRelease(): AppRelease? {
        val saved = store.latest()
        // The ETag is sent only with a release to fall back on, so a 304 always has an answer.
        return when (val check = source.latest(saved?.second)) {
            ReleaseCheck.Unchanged -> saved?.first
            is ReleaseCheck.Latest -> check.release.also { store.saveLatest(it, check.etag) }
        }
    }

    /** GitHub is often out of reach in mainland China; an APK finished on an earlier launch can still be offered. */
    private suspend fun offerSavedDownload(current: AppVersion) {
        val saved = store.latest()?.first?.takeIf { it.version > current && it.sha256 != store.rejected()?.sha256 }
        val apk = saved?.let { downloader.complete(it) }
        if (saved != null && apk != null) offer(saved, apk) else mutableState.value = UpdateState.Failed(UpdateFailure.CHECK_FAILED)
    }

    private suspend fun download(release: AppRelease) {
        mutableState.value = UpdateState.Downloading(release.version, 0)
        val apk = try {
            downloader.fetch(release, object : DownloadProgress {
                override fun invoke(bytes: Long) = status(bytes, 0, false)
                override fun status(bytes: Long, speed: Long, switching: Boolean) {
                    val percent = (bytes * PERCENT / release.sizeBytes).toInt()
                    mutableState.value = UpdateState.Downloading(release.version, percent, bytes, speed, switching)
                }
            })
        } catch (failure: UpdateException) {
            if (failure.failure == UpdateFailure.BROKEN_DOWNLOAD) store.reject(Rejection(release.sha256, failure.failure))
            mutableState.value = UpdateState.Failed(failure.failure, release.version)
            return
        } catch (_: IOException) {
            mutableState.value = UpdateState.Failed(UpdateFailure.DOWNLOAD_FAILED, release.version)
            return
        }
        offer(release, apk)
    }

    private suspend fun offer(release: AppRelease, apk: File) {
        val installable = try {
            inspector.inspect(apk)?.let { canReplace(inspector.installed(), it) } == true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (installable) {
            // An earlier download of it may have been broken; this one is good.
            downloader.accepted()
            store.clearRejection()
            mutableState.value = UpdateState.Ready(release.version, apk)
        } else {
            store.reject(Rejection(release.sha256, UpdateFailure.NOT_INSTALLABLE))
            downloader.clear()
            mutableState.value = UpdateState.Failed(UpdateFailure.NOT_INSTALLABLE, release.version)
        }
    }

    companion object {
        /** Coming back to the app checks again once this much time has passed. */
        const val CHECK_INTERVAL_MS = 10 * 60 * 1000L

        /** After the installer was shown and dismissed, opening or coming back to the app shows it again after this. */
        const val PROMPT_INTERVAL_MS = 30 * 60 * 1000L
        private const val PERCENT = 100
    }
}
