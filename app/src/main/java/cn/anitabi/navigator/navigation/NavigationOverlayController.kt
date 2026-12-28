package cn.anitabi.navigator.navigation

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.core.animation.doOnEnd
import cn.anitabi.navigator.core.model.NavigationProgress
import cn.anitabi.navigator.core.model.TourPlan
import cn.anitabi.navigator.core.navigation.isOver
import cn.anitabi.navigator.security.AppSettingsStore
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The floating window over the map app: a panel with the current stop and the next step, which
 * folds into a small ball at the side of the screen. It can be dragged, resized and sent from
 * corner to corner, and comes back where it was left.
 */
internal class NavigationOverlayController(
    private val context: Context,
    private val openHandoff: (HandoffMode, plan: TourPlan, progress: NavigationProgress) -> Unit,
    private val pause: () -> Unit,
    private val openApp: () -> Unit,
    private val guided: Boolean = false,
) {
    private class Trip(val plan: TourPlan, val progress: NavigationProgress, val targetDistanceMeters: Double?)

    private class Window(val root: OverlayRoot, val params: WindowManager.LayoutParams)

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val screen = NavigationOverlayScreen(context, windowManager)
    private val store = NavigationOverlayStore(context, screen, guided)
    private var guidance: Pair<NavigationRuntimeState, GlanceGuidance>? = null
    private val settings = AppSettingsStore(context)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var window: Window? = null
    private var content: NavigationOverlayContent? = null
    private var layout: NavigationOverlayLayout? = null
    private var trip: Trip? = null
    private var builtForm: NavigationOverlayForm? = null
    private var builtPalette: OverlayPalette? = null
    private var shownSide: NavigationOverlaySide? = null
    private var docking: ValueAnimator? = null
    private var density = screen.density
    private var fontScale = context.resources.configuration.fontScale

    /** Folded and opened, the window has something else at every spot. */
    private val formRest = TapRest()

    /** The main button offers the next step as soon as one is done, or when the user comes near a place. */
    private val stepRest = TapRest()

    val isShowing: Boolean get() = window != null

    /** Out of sight for a moment, without giving up the window. */
    var isHidden = false
        set(value) {
            field = value
            window?.root?.visibility = rootVisibility()
        }

    /** Shows the trip, or nothing while it is paused or over or the permission is missing. */
    fun renderGuidance(state: NavigationRuntimeState, glance: GlanceGuidance) {
        guidance = state to glance
        render(state.plan ?: return, state.progress ?: return, state.currentTargetDistanceMeters)
    }

    fun render(plan: TourPlan, progress: NavigationProgress, targetDistanceMeters: Double?) {
        if (!NavigationControlAvailability.canShowOverlay(context) || progress.isPaused || progress.isOver) {
            remove()
            return
        }
        trip = Trip(plan, progress, targetDistanceMeters)
        if (window == null && !attach()) return
        refresh()
    }

    /** The screen turned or its density, font size or colours changed. */
    fun reflow() {
        val root = window?.root ?: return
        root.post { if (window?.root === root) refresh() }
    }

    fun remove() {
        guidance = null
        trip = null
        val attached = window ?: return
        saveLayout()
        detach(attached)
    }

    private fun rootVisibility() = if (isHidden) View.GONE else View.VISIBLE

    private fun attach(): Boolean {
        val saved = layout ?: store.restore()
        val shown = if (guided) dockNavigationOverlay(saved.copy(form = NavigationOverlayForm.BUBBLE)) else saved
        layout = shown
        val root = OverlayRoot(context, formRest).apply {
            elevation = screen.dp(ELEVATION_DP).toFloat()
            clipToOutline = true
            visibility = rootVisibility()
            setOnApplyWindowInsetsListener { _, insets ->
                screen.noteInsets(insets)
                reflow()
                insets
            }
        }
        val params = windowParams(navigationOverlayFrame(shown, screen.viewport, screen.sizing))
        window = Window(root, params)
        refreshContent()
        return try {
            windowManager.addView(root, params)
            true
        } catch (_: RuntimeException) {
            // The permission can be withdrawn at any moment; the notification still works then.
            forgetWindow()
            false
        }
    }

    @SuppressLint("RtlHardcoded")
    private fun windowParams(frame: NavigationOverlayFrame) = WindowManager.LayoutParams(
        frame.width,
        frame.height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        x = frame.x
        y = frame.y
    }

    private fun refresh() {
        refreshContent()
        applyLayout()
    }

    private fun refreshContent() {
        val root = window?.root ?: return
        val metricsChanged = rescaleAfterDensityChange()
        val form = layout?.form ?: return
        formRest.show(form, SystemClock.uptimeMillis())
        val palette = overlayPalette(context, settings.appearance())
        if (metricsChanged || content == null || form != builtForm || palette != builtPalette) {
            content?.release()
            content = NavigationOverlayViews(context, screen, palette, actions).build(form, root, guided)
            builtForm = form
            builtPalette = palette
            shownSide = null
        }
        showSide()
        trip?.let { showTrip(it) }
    }

    private fun showTrip(shown: Trip) {
        guidance?.let { (state, glance) ->
            content?.guide(state, glance)
            return
        }
        stepRest.show(externalTripStep(shown.progress) to shown.progress.legIndex, SystemClock.uptimeMillis())
        content?.show(overlayText(shown.plan, shown.progress, shown.targetDistanceMeters))
    }

    private fun showSide() {
        val side = layout?.dockedSide
        if (side == shownSide) return
        shownSide = side
        content?.dock(side)
    }

    private fun applyLayout() {
        val attached = window ?: return
        if (docking != null) return
        val frame = navigationOverlayFrame(layout ?: return, screen.viewport, screen.sizing)
        val params = attached.params
        if (params.x == frame.x && params.y == frame.y && params.width == frame.width && params.height == frame.height) return
        params.x = frame.x
        params.y = frame.y
        params.width = frame.width
        params.height = frame.height
        update(attached)
    }

    private fun update(attached: Window) {
        try {
            windowManager.updateViewLayout(attached.root, attached.params)
        } catch (_: RuntimeException) {
            saveLayout()
            detach(attached)
        }
    }

    /** Lets go of the ball: it slides to the nearer side of the screen and stays there. */
    private fun dock() {
        val attached = window ?: return
        val docked = dockNavigationOverlay(layout ?: return)
        layout = docked
        saveLayout()
        val edges = screen.viewport.forForm(NavigationOverlayForm.BUBBLE)
        val target = if (docked.dockedSide == NavigationOverlaySide.LEFT) edges.left else edges.right - attached.params.width
        val slide = ValueAnimator.ofInt(attached.params.x, target).apply {
            duration = DOCK_MILLIS
            addUpdateListener {
                attached.params.x = it.animatedValue as Int
                if (window === attached) update(attached)
            }
            doOnEnd {
                docking = null
                if (window === attached) refresh()
            }
        }
        // Set first: with animations switched off in the system, the slide may be over at once.
        docking = slide
        slide.start()
    }

    private fun detach(attached: Window) {
        forgetWindow()
        runCatching { windowManager.removeViewImmediate(attached.root) }
    }

    private fun forgetWindow() {
        window = null
        docking?.cancel()
        docking = null
        content?.release()
        content = null
        builtForm = null
        builtPalette = null
    }

    private fun saveLayout() {
        layout?.let(store::save)
    }

    /** Keeps the panel the same size to the eye when the pixels per dp change. */
    private fun rescaleAfterDensityChange(): Boolean {
        val newDensity = screen.density
        val newFontScale = context.resources.configuration.fontScale
        if (newDensity == density && newFontScale == fontScale) return false
        layout = layout?.let {
            it.copy(
                panelWidth = (it.panelWidth / density * newDensity).roundToInt(),
                panelHeight = (it.panelHeight / density * newDensity).roundToInt(),
            )
        }
        density = newDensity
        fontScale = newFontScale
        return true
    }

    private fun changeLayout(change: (NavigationOverlayLayout) -> NavigationOverlayLayout) {
        layout = change(layout ?: return)
        saveLayout()
        refresh()
    }

    private fun nextCorner(current: NavigationOverlayLayout): NavigationOverlayLayout {
        val viewport = screen.viewport
        val frame = navigationOverlayFrame(current, viewport, screen.sizing)
        val isRight = frame.x + frame.width / 2 > viewport.left + viewport.width / 2
        val isBottom = frame.y + frame.height / 2 > viewport.top + viewport.height / 2
        // Clockwise, starting at the top right, where the window first appears.
        val targetX = if (isBottom) viewport.left else viewport.right - frame.width
        val targetY = if (isRight) viewport.bottom - frame.height else viewport.top
        return moveNavigationOverlay(current, targetX - frame.x, targetY - frame.y, viewport, screen.sizing)
    }

    private fun toggledSize(current: NavigationOverlayLayout): NavigationOverlayLayout {
        val viewport = screen.viewport
        val sizing = screen.sizing
        val frame = navigationOverlayFrame(current, viewport, sizing)
        val isSmall = frame.width <= sizing.minimumPanelWidth && frame.height <= sizing.minimumPanelHeight
        return resizeNavigationOverlayFromNearestCorner(
            current,
            if (isSmall) sizing.defaultPanelWidth else sizing.minimumPanelWidth,
            if (isSmall) sizing.defaultPanelHeight else sizing.minimumPanelHeight,
            viewport,
            sizing,
        )
    }

    /** Moving the finger changes the layout through [change]; lifting it without moving is a click. */
    @SuppressLint("ClickableViewAccessibility")
    private fun installDrag(
        handle: View,
        change: (start: NavigationOverlayLayout, deltaX: Int, deltaY: Int) -> NavigationOverlayLayout,
    ) {
        var downX = 0f
        var downY = 0f
        var start: NavigationOverlayLayout? = null
        var isDragging = false
        fun finish() {
            if (isDragging) {
                if (layout?.form == NavigationOverlayForm.BUBBLE) dock() else saveLayout()
            }
            isDragging = false
            start = null
            handle.parent?.requestDisallowInterceptTouchEvent(false)
        }
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    docking?.end()
                    downX = event.rawX
                    downY = event.rawY
                    start = layout
                    isDragging = false
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> start?.let { from ->
                    val deltaX = event.rawX - downX
                    val deltaY = event.rawY - downY
                    isDragging = isDragging || hypot(deltaX, deltaY) >= touchSlop
                    if (isDragging) {
                        layout = change(from, deltaX.roundToInt(), deltaY.roundToInt())
                        showSide()
                        applyLayout()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val isClick = start != null && !isDragging
                    finish()
                    if (isClick) view.performClick()
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> finish()
            }
            true
        }
    }

    private val actions = object : NavigationOverlayActions {
        override fun onStep() = withTrip { plan, progress ->
            val step = externalTripStep(progress)
            if (step != null && stepRest.isOver(SystemClock.uptimeMillis())) openHandoff(step, plan, progress)
        }

        override fun onPause() {
            pause()
            openApp()
        }

        override fun onOpenApp() = openApp()

        override fun onEnd() = withTrip { plan, progress -> openHandoff(HandoffMode.END, plan, progress) }

        override fun onCollapse() = changeLayout { collapseNavigationOverlay(it, screen.viewport, screen.sizing) }

        override fun onExpand() = changeLayout { expandNavigationOverlay(it, screen.viewport, screen.sizing) }

        override fun onChangeCorner() = changeLayout(::nextCorner)

        override fun onToggleSize() = changeLayout(::toggledSize)

        override fun dragToMove(handle: View) = installDrag(handle) { start, deltaX, deltaY ->
            moveNavigationOverlay(start, deltaX, deltaY, screen.viewport, screen.sizing)
        }

        override fun dragToResize(handle: View) = installDrag(handle) { start, deltaX, deltaY ->
            resizeNavigationOverlay(start, deltaX, deltaY, screen.viewport, screen.sizing)
        }

        private fun withTrip(block: (TourPlan, NavigationProgress) -> Unit) {
            trip?.let { block(it.plan, it.progress) }
        }
    }

    private companion object {
        const val ELEVATION_DP = 12
        const val DOCK_MILLIS = 180L
    }
}

/** What the floating window is made in. No finger that comes down before [rest] is over gets through. */
private class OverlayRoot(context: Context, private val rest: TapRest) : FrameLayout(context) {
    private var isResting = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) isResting = !rest.isOver(event.eventTime)
        return isResting || super.dispatchTouchEvent(event)
    }
}
