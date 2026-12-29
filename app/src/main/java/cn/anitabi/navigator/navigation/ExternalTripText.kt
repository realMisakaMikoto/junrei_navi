package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.placeNameOf
import cn.anitabi.navigator.core.navigation.LEG_BEHIND_STATES
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.ExternalMapCopy

/** What the user can ask for next; the floating window, notification and card all offer the same. */
internal enum class HandoffMode {
    /** Opens the current leg in the map app. */
    OPEN,

    /** Leaves the current stop and opens the next leg. */
    NEXT,

    /** Confirms that the current stop is reached. */
    ARRIVE,

    END,
}

/** The main step for a trip in this state, or null when it is paused or over. */
internal fun externalTripStep(progress: NavigationProgress): HandoffMode? = when {
    progress.isPaused || progress.isOver -> null
    progress.state == NavigationState.ARRIVING -> HandoffMode.ARRIVE
    progress.state in LEG_BEHIND_STATES -> HandoffMode.NEXT
    else -> HandoffMode.OPEN
}

internal fun externalTripStepLabel(plan: TourPlan, progress: NavigationProgress): String? = when (externalTripStep(progress)) {
    HandoffMode.OPEN -> ExternalMapCopy.OPEN_LEG
    HandoffMode.ARRIVE -> ExternalMapCopy.CONFIRM_ARRIVAL
    HandoffMode.NEXT -> when {
        progress.legIndex >= plan.legs.lastIndex -> CommonCopy.DONE
        progress.state == NavigationState.DWELLING -> ExternalMapCopy.LEAVE_EARLY
        else -> ExternalMapCopy.NEXT_LEG
    }
    HandoffMode.END, null -> null
}

/** What a button of the notification does. */
internal enum class NoticeButton { PAUSE, RESUME, STEP, END }

/**
 * The buttons of the notification from the first to the last. The shade stays open when a trip is paused or goes on, so
 * those two share one place and 结束 keeps its own: the second of two quick taps never meets the step, which could count
 * a place as reached or end a stay. Taking the step closes the shade.
 */
internal fun noticeButtons(progress: NavigationProgress): List<NoticeButton> = when {
    progress.isOver -> emptyList()
    progress.isPaused -> listOf(NoticeButton.RESUME, NoticeButton.END)
    else -> listOf(NoticeButton.PAUSE, NoticeButton.END, NoticeButton.STEP)
}

/** Further than this from a place they came near to, the user has left it again. */
private const val AWAY_AGAIN_METERS = 300.0

/**
 * The user came near the place, never said that they were there, and is far from it again. They may
 * have seen it and walked on, or have only passed it on the way. Nor is anybody told to be almost
 * there whose position is not known now: in a train or a building they may be anywhere.
 */
internal fun mayBeAwayAgain(progress: NavigationProgress, targetDistanceMeters: Double?): Boolean =
    progress.state == NavigationState.ARRIVING && (targetDistanceMeters == null || targetDistanceMeters > AWAY_AGAIN_METERS)

/** One sentence for the notification, the card and the voice. */
internal fun externalTripInstruction(plan: TourPlan, progress: NavigationProgress, targetDistanceMeters: Double?): String {
    val app = requireNotNull(plan.externalMap)
    val target = externalTripTarget(plan, progress)
    if (progress.isPaused) return ExternalMapCopy.PAUSED
    return when (progress.state) {
        NavigationState.PLANNED -> ExternalMapCopy.READY
        NavigationState.NAVIGATING -> ExternalMapCopy.heading(target, app)
        NavigationState.ARRIVING ->
            if (mayBeAwayAgain(progress, targetDistanceMeters)) ExternalMapCopy.wasNear(target) else ExternalMapCopy.arriving(target)
        NavigationState.DWELLING -> ExternalMapCopy.staying(target)
        NavigationState.NEXT_STOP -> if (plan.dwellMinutes > 0) ExternalMapCopy.LEAVE_NOW else ExternalMapCopy.reached(target)
        NavigationState.COMPLETED -> cn.anitabi.navigator.ui.copy.NavigationCopy.finished(plan, progress)
        NavigationState.ENDED -> ExternalMapCopy.ENDED
    }
}

/** The stop without the work it belongs to: a trip through several works names that first, and the window is narrow. */
internal fun externalTripTarget(plan: TourPlan, progress: NavigationProgress): String {
    val id = plan.legs.getOrNull(progress.legIndex)?.destinationPointId ?: return ExternalMapCopy.STARTED_FROM
    val name = plan.selectedPoints.firstOrNull { it.id == id }?.name ?: return ExternalMapCopy.STARTED_FROM
    return placeNameOf(name).name
}

/** Everything the floating window shows. */
internal data class OverlayText(
    val title: String,
    val summary: String,
    val status: String,
    /** On the ball: which leg this is, or what waits for the user. */
    val ball: String,
    val description: String,
    /** The label of the main button. */
    val step: String,
)

internal fun overlayText(plan: TourPlan, progress: NavigationProgress, targetDistanceMeters: Double?): OverlayText {
    val app: ExternalMapApp = requireNotNull(plan.externalMap)
    val legCount = plan.legs.size.coerceAtLeast(1)
    val legNumber = (progress.legIndex + 1).coerceIn(1, legCount)
    val target = externalTripTarget(plan, progress)
    val distance = if (progress.state in LEG_BEHIND_STATES) {
        null
    } else {
        targetDistanceMeters?.let(CommonCopy::distance) ?: ExternalMapCopy.WAITING_LOCATION
    }
    val isAway = mayBeAwayAgain(progress, targetDistanceMeters)
    val status = when (progress.state) {
        NavigationState.ARRIVING -> if (isAway) ExternalMapCopy.STATUS_WAS_NEAR else ExternalMapCopy.STATUS_ARRIVING
        NavigationState.DWELLING -> ExternalMapCopy.STAYING
        NavigationState.NEXT_STOP -> if (plan.dwellMinutes > 0) ExternalMapCopy.STATUS_NEXT else ExternalMapCopy.STATUS_REACHED
        else -> ExternalMapCopy.plannedBy(app)
    }
    val summary = ExternalMapCopy.overlaySummary(legNumber, legCount, distance)
    return OverlayText(
        title = ExternalMapCopy.overlayTarget(target),
        summary = summary,
        status = status,
        ball = when (progress.state) {
            NavigationState.ARRIVING -> if (isAway) ExternalMapCopy.BALL_CONFIRM else ExternalMapCopy.BALL_ARRIVED
            NavigationState.NEXT_STOP -> ExternalMapCopy.BALL_LEAVE
            else -> "$legNumber/$legCount"
        },
        description = listOf(ExternalMapCopy.overlayTarget(target), summary, status).joinToString("，"),
        step = externalTripStepLabel(plan, progress) ?: ExternalMapCopy.OPEN_LEG,
    )
}
