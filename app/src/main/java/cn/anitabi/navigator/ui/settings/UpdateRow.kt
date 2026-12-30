package cn.anitabi.navigator.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.UpdateCopy
import cn.anitabi.navigator.ui.design.SettingRow
import cn.anitabi.navigator.update.UpdateFailure
import cn.anitabi.navigator.update.UpdateState

private const val MEGABYTE = 1L shl 20
private const val HALF_MEGABYTE = MEGABYTE / 2

/** Looks for a newer release, fetches it and hands it over; the row itself says how far that is. */
@Composable
internal fun UpdateRow(update: UpdateState, onUpdate: () -> Unit) {
    val answer = rememberAnswerPause()
    SettingRow(
        UpdateCopy.CHECK,
        onClick = {
            if (startsCheck(update)) answer.holdBack()
            onUpdate()
        },
        modifier = Modifier
            .testTag(TestTags.APP_UPDATE)
            // Read out as it changes, except for a download: every percent of that would be spoken.
            .semantics { if (update !is UpdateState.Downloading) liveRegion = LiveRegionMode.Polite },
        value = if (answer.isHeldBack) UpdateCopy.CHECKING else updateValue(update),
    )
}

/** Whether a tap asks for the latest release, and not for the installer or for more patience. */
internal fun startsCheck(state: UpdateState): Boolean = when (state) {
    UpdateState.Idle, UpdateState.UpToDate, is UpdateState.Available, is UpdateState.Failed -> true
    UpdateState.Checking, is UpdateState.Downloading, is UpdateState.Ready -> false
}

/** What the update row says next to its label. */
internal fun updateValue(state: UpdateState): String? = when (state) {
    UpdateState.Idle -> null
    UpdateState.Checking -> UpdateCopy.CHECKING
    UpdateState.UpToDate -> UpdateCopy.LATEST
    is UpdateState.Available -> UpdateCopy.available(state.version.toString(), (state.sizeBytes + HALF_MEGABYTE) / MEGABYTE)
    is UpdateState.Downloading -> when {
        state.switching -> "正在切换下载线路"
        state.bytes == 0L && state.percent > 0 -> UpdateCopy.downloading(state.percent)
        state.bytes == 0L -> "正在连接下载服务器"
        else -> UpdateCopy.transfer(state.percent, state.bytes, state.speed)
    }
    is UpdateState.Ready -> UpdateCopy.ready(state.version.toString())
    is UpdateState.Failed -> when (state.failure) {
        UpdateFailure.CHECK_FAILED -> UpdateCopy.CHECK_FAILED
        UpdateFailure.DOWNLOAD_FAILED -> UpdateCopy.DOWNLOAD_FAILED
        UpdateFailure.BROKEN_DOWNLOAD -> UpdateCopy.BROKEN_DOWNLOAD
        UpdateFailure.NOT_INSTALLABLE -> UpdateCopy.NOT_INSTALLABLE
        UpdateFailure.NO_SPACE -> UpdateCopy.NO_SPACE
        UpdateFailure.INSTALLER_UNAVAILABLE -> UpdateCopy.INSTALLER_UNAVAILABLE
    }
}
