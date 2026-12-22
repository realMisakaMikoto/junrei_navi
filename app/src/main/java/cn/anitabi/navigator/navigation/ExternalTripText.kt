package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.NavigationState
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.model.placeNameOf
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
    progress.state == NavigationState.DWELLING || progress.state == NavigationState.NEXT_STOP -> HandoffMode.NEXT
    else -> HandoffMode.OPEN
}

internal fun externalTripStepLabel(progress: NavigationProgress): String? = when (externalTripStep(progress)) {
    HandoffMode.OPEN -> ExternalMapCopy.OPEN_LEG
    HandoffMode.ARRIVE -> ExternalMapCopy.CONFIRM_ARRIVAL
    HandoffMode.NEXT -> if (progress.state == NavigationState.DWELLING) ExternalMapCopy.LEAVE_EARLY else ExternalMapCopy.NEXT_LEG
    HandoffMode.END, null -> null
}

/** One sentence for the notification, the card and the voice. */
internal fun externalTripInstruction(plan: TourPlan, progress: NavigationProgress): String {
    val app = requireNotNull(plan.externalMap)
    val target = externalTripTarget(plan, progress)
    if (progress.isPaused) return ExternalMapCopy.PAUSED
    return when (progress.state) {
        NavigationState.PLANNED -> ExternalMapCopy.READY
        NavigationState.NAVIGATING -> ExternalMapCopy.heading(target, app)
        NavigationState.ARRIVING -> ExternalMapCopy.arriving(target)
        NavigationState.DWELLING -> ExternalMapCopy.staying(target)
        NavigationState.NEXT_STOP -> ExternalMapCopy.LEAVE_NOW
        NavigationState.COMPLETED -> ExternalMapCopy.FINISHED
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
    /** The label of the main button, also while staying at a stop, when it cannot be pressed. */
    val step: String,
    val isStepEnabled: Boolean,
    val canLeaveEarly: Boolean,
)

internal fun overlayText(plan: TourPlan, progress: NavigationProgress, targetDistanceMeters: Double?): OverlayText {
    val app: ExternalMapApp = requireNotNull(plan.externalMap)
    val legCount = plan.legs.size.coerceAtLeast(1)
    val legNumber = (progress.legIndex + 1).coerceIn(1, legCount)
    val target = externalTripTarget(plan, progress)
    val distance = targetDistanceMeters?.let(CommonCopy::distance) ?: ExternalMapCopy.WAITING_LOCATION
    val isStaying = progress.state == NavigationState.DWELLING
    val status = when (progress.state) {
        NavigationState.ARRIVING -> ExternalMapCopy.STATUS_ARRIVING
        NavigationState.DWELLING -> ExternalMapCopy.STAYING
        NavigationState.NEXT_STOP -> ExternalMapCopy.STATUS_NEXT
        else -> ExternalMapCopy.plannedBy(app)
    }
    val summary = ExternalMapCopy.overlaySummary(legNumber, legCount, distance)
    return OverlayText(
        title = ExternalMapCopy.overlayTarget(target),
        summary = summary,
        status = status,
        ball = when (progress.state) {
            NavigationState.ARRIVING -> ExternalMapCopy.BALL_ARRIVED
            NavigationState.NEXT_STOP -> ExternalMapCopy.BALL_LEAVE
            else -> "$legNumber/$legCount"
        },
        description = listOf(ExternalMapCopy.overlayTarget(target), summary, status).joinToString("，"),
        step = if (isStaying) ExternalMapCopy.STAYING else externalTripStepLabel(progress) ?: ExternalMapCopy.OPEN_LEG,
        isStepEnabled = !isStaying,
        canLeaveEarly = isStaying,
    )
}
