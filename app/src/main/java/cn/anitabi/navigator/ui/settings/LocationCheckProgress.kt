package cn.anitabi.navigator.ui.settings

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import cn.anitabi.navigator.navigation.LocationCheckConclusion
import cn.anitabi.navigator.navigation.LocationCheckReport
import cn.anitabi.navigator.navigation.conclusion
import cn.anitabi.navigator.navigation.details

/** No check has finished yet; check numbers start at zero. */
private const val NONE_FINISHED = -1

/** What the phone lets the app do about the position at this moment. */
internal data class LocationAccess(val isAllowed: Boolean, val isPrecise: Boolean, val isSwitchedOn: Boolean)

/** The one thing that can be done about what a check found. */
internal enum class LocationCheckHelp {
    /** Let Android ask for the permission. */
    ASK,

    /** The app's page in the system settings, where a permission can be given that Android no longer asks for. */
    APP_SETTINGS,

    /** The system page with the location switch and what goes with it. */
    LOCATION_SETTINGS,
}

/** The checks of one visit to the page: which one is running, what the last one found and what was done about it. */
internal data class LocationCheckProgress(
    /** The number of the check that was asked for last. */
    val requested: Int = 0,
    /** The number of the check that finished last. */
    val finished: Int = NONE_FINISHED,
    val conclusion: LocationCheckConclusion? = null,
    val details: String = "",
    /** Android was asked for the permission, did not give it and will not ask the user again. */
    val isRefused: Boolean = false,
    /** The user was sent to the system settings from here and has not been back yet. */
    val isInSettings: Boolean = false,
    val settingsFailed: Boolean = false,
) {
    val isRunning: Boolean get() = finished != requested

    val help: LocationCheckHelp?
        get() = when (conclusion) {
            LocationCheckConclusion.NO_PERMISSION -> if (isRefused) LocationCheckHelp.APP_SETTINGS else LocationCheckHelp.ASK
            LocationCheckConclusion.APPROXIMATE_ONLY -> LocationCheckHelp.APP_SETTINGS
            LocationCheckConclusion.LOCATION_OFF, LocationCheckConclusion.SATELLITE_ONLY, LocationCheckConclusion.NOTHING ->
                LocationCheckHelp.LOCATION_SETTINGS
            LocationCheckConclusion.NETWORK_WORKS, null -> null
        }

    fun again(): LocationCheckProgress = copy(requested = requested + 1, isInSettings = false, settingsFailed = false)

    /** [report] is null when the check broke off. */
    fun finish(report: LocationCheckReport?): LocationCheckProgress =
        copy(finished = requested, conclusion = report?.conclusion(), details = report?.details().orEmpty())

    fun refuse(asksAgain: Boolean): LocationCheckProgress = copy(isRefused = !asksAgain)

    fun goToSettings(opened: Boolean): LocationCheckProgress = copy(isInSettings = opened, settingsFailed = !opened)

    /**
     * The user is back at the page, from the settings or from the quick settings above it. It checks
     * again by itself when the settings were its own advice, or when what was missing is there now.
     */
    fun comeBack(access: LocationAccess): LocationCheckProgress = when {
        isRunning -> this
        // The settings may have been told to ask every time, so the question is worth a try again.
        isInSettings -> again().copy(isRefused = false)
        isSettledBy(access) -> again()
        else -> this
    }

    private fun isSettledBy(access: LocationAccess): Boolean = when (conclusion) {
        LocationCheckConclusion.NO_PERMISSION -> access.isAllowed
        LocationCheckConclusion.LOCATION_OFF -> access.isSwitchedOn
        LocationCheckConclusion.APPROXIMATE_ONLY -> access.isPrecise
        else -> false
    }

    companion object {
        /** Keeps a finished check on screen through a rotation instead of running it again. */
        val Saver: Saver<LocationCheckProgress, Any> = listSaver(
            save = {
                listOf(it.requested, it.finished, it.conclusion?.name, it.details, it.isRefused, it.isInSettings, it.settingsFailed)
            },
            restore = { saved ->
                LocationCheckProgress(
                    requested = saved[0] as Int,
                    finished = saved[1] as Int,
                    conclusion = (saved[2] as String?)?.let(LocationCheckConclusion::valueOf),
                    details = saved[3] as String,
                    isRefused = saved[4] as Boolean,
                    isInSettings = saved[5] as Boolean,
                    settingsFailed = saved[6] as Boolean,
                )
            },
        )
    }
}
