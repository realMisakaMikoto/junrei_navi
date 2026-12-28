package cn.anitabi.navigator.navigation

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The platform decides which ongoing notifications are promoted. Capability alone doesn't imply promotion. */
internal fun hasPromotedNavigation(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 36) return false
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    return runCatching {
        manager.canPostPromotedNotifications() && manager.activeNotifications.any {
            it.id == NavigationService.NOTIFICATION_ID && it.notification.flags and Notification.FLAG_PROMOTED_ONGOING != 0
        }
    }.getOrDefault(false)
}

internal fun allowsGuidanceBall(context: Context) =
    context.getSharedPreferences("guide_overlay", Context.MODE_PRIVATE).getBoolean("enabled", true)

internal fun setGuidanceBall(context: Context, enabled: Boolean) {
    context.getSharedPreferences("guide_overlay", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
}

/** Owns only the supplementary window. The foreground service keeps its required notification. */
internal class GuidanceSurfaces(private val context: Context, private val scope: CoroutineScope) {
    private val lock = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
    private val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val overlay = NavigationOverlayController(
        context,
        openHandoff = { _, _, _ -> },
        pause = {},
        openApp = { context.startActivity(openAppIntent(context)) },
        guided = true,
    )
    private var state: NavigationRuntimeState? = null
    private var glance: GlanceGuidance? = null
    private var pending: Job? = null
    private var lastCheck = 0L
    private var promoted = false

    init {
        scope.launch {
            appPagesOnScreen.collect { pages ->
                pending?.cancel()
                if (pages > 0) overlay.remove() else scheduleCheck()
            }
        }
    }

    fun show(state: NavigationRuntimeState, glance: GlanceGuidance?) {
        if (glance == null || state.progress?.isPaused != false) return clear()
        val starting = this.glance == null
        this.state = state
        this.glance = glance
        if (appPagesOnScreen.value > 0) return
        if (starting) scheduleCheck() else if (pending?.isActive != true) refresh()
    }

    private fun scheduleCheck() {
        pending?.cancel()
        pending = scope.launch {
            // Let SystemUI apply promotion before choosing a surface.
            delay(400)
            refresh(force = true)
        }
    }

    private fun refresh(force: Boolean = false) {
        val reading = state ?: return
        val text = glance ?: return
        if (appPagesOnScreen.value > 0 || !power.isInteractive || lock.isKeyguardLocked ||
            !NavigationControlAvailability.canShowOverlay(context) || !allowsGuidanceBall(context)
        ) return overlay.remove()
        val now = android.os.SystemClock.elapsedRealtime()
        if (force || now - lastCheck >= 3_000) {
            promoted = hasPromotedNavigation(context)
            lastCheck = now
        }
        if (promoted) overlay.remove() else overlay.renderGuidance(reading, text)
    }

    fun reflow() = overlay.reflow()

    fun clear() {
        pending?.cancel()
        state = null
        glance = null
        overlay.remove()
    }
}
