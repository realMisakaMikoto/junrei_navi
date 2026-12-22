package cn.anitabi.navigator.navigation

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import cn.anitabi.navigator.R
import cn.anitabi.navigator.ui.copy.ExternalMapCopy

/** What the buttons and handles of the floating window do. */
internal interface NavigationOverlayActions {
    fun onStep()
    fun onLeaveEarly()
    fun onPause()
    fun onOpenApp()
    fun onEnd()
    fun onCollapse()
    fun onExpand()
    fun onChangeCorner()
    fun onToggleSize()
    fun dragToMove(handle: View)
    fun dragToResize(handle: View)
}

/** One form of the floating window: a panel with every control, or a ball with a word on it. */
internal interface NavigationOverlayContent {
    fun show(text: OverlayText)

    /** The ball came to an edge of the screen or left it. */
    fun dock(side: NavigationOverlaySide?) = Unit
}

/** Builds the views of one form inside its window. */
internal class NavigationOverlayViews(
    private val context: Context,
    private val screen: NavigationOverlayScreen,
    private val palette: OverlayPalette,
    private val actions: NavigationOverlayActions,
) {
    fun build(form: NavigationOverlayForm, root: FrameLayout): NavigationOverlayContent {
        root.removeAllViews()
        root.setOnClickListener(null)
        root.setOnTouchListener(null)
        root.isClickable = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // At the edge, dragging the ball would otherwise be taken for the gesture to go back.
            val ball = Rect(0, 0, dp(NavigationOverlayScreen.BUBBLE_SIZE_DP), dp(NavigationOverlayScreen.BUBBLE_SIZE_DP))
            root.systemGestureExclusionRects = if (form == NavigationOverlayForm.BUBBLE) listOf(ball) else emptyList()
        }
        return when (form) {
            NavigationOverlayForm.PANEL -> buildPanel(root)
            NavigationOverlayForm.BUBBLE -> buildBubble(root)
        }
    }

    private fun buildPanel(root: FrameLayout): NavigationOverlayContent {
        root.background = roundedOverlayBackground(palette.surface, dp(20), dp(1).coerceAtLeast(1), palette.outline)
        val panel = column().apply { setPadding(0, 0, 0, dp(4)) }
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val title = label(size = 16f, color = palette.text, lines = 1, strong = true)
        panel.addView(header(title), LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))

        val summary = label(size = 14f, color = palette.supportingText, lines = 2)
        val status = label(size = 14f, color = palette.supportingText, lines = 3)
        val body = column().apply {
            setPadding(dp(8), 0, dp(8), 0)
            addView(summary, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val scroller = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addView(body, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        panel.addView(scroller, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        val step = button(ExternalMapCopy.OPEN_LEG, isMain = true, actions::onStep)
        val leaveEarly = button(ExternalMapCopy.LEAVE_EARLY, isMain = true, actions::onLeaveEarly)
        val steps = row().apply {
            addView(step, share())
            addView(leaveEarly, share())
        }
        panel.addView(steps, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            leftMargin = dp(8)
            rightMargin = dp(8)
        })
        panel.addView(toolbar(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { leftMargin = dp(8) })

        return object : NavigationOverlayContent {
            override fun show(text: OverlayText) {
                title.text = text.title
                summary.text = text.summary
                status.text = text.status
                root.contentDescription = text.description
                step.text = text.step
                step.isEnabled = text.isStepEnabled
                leaveEarly.visibility = if (text.canLeaveEarly) View.VISIBLE else View.GONE
            }
        }
    }

    private fun header(title: TextView): View {
        val dragRegion = row().apply {
            isClickable = true
            contentDescription = ExternalMapCopy.OVERLAY_MOVE
            setOnClickListener { actions.onChangeCorner() }
            addView(OverlayDragGripView(context, palette.supportingText), LinearLayout.LayoutParams(dp(24), MATCH_PARENT))
            addView(title, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        actions.dragToMove(dragRegion)
        val collapse = ImageButton(context).apply {
            setImageResource(R.drawable.ic_overlay_collapse)
            imageTintList = ColorStateList.valueOf(palette.text)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            contentDescription = ExternalMapCopy.OVERLAY_COLLAPSE
            setOnClickListener { actions.onCollapse() }
        }
        return row().apply {
            setPadding(dp(8), 0, 0, 0)
            addView(dragRegion, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(collapse, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
    }

    private fun toolbar(): View {
        val resize = OverlayResizeHandleView(context, palette.supportingText).apply {
            isClickable = true
            contentDescription = ExternalMapCopy.OVERLAY_RESIZE
            setOnClickListener { actions.onToggleSize() }
        }
        actions.dragToResize(resize)
        return row().apply {
            addView(button(ExternalMapCopy.PAUSE, isMain = false, actions::onPause), share())
            addView(
                button(ExternalMapCopy.APP, isMain = false, actions::onOpenApp).apply {
                    contentDescription = ExternalMapCopy.BACK_TO_APP
                },
                share(),
            )
            addView(button(ExternalMapCopy.END, isMain = false, actions::onEnd), share())
            addView(resize, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
    }

    private fun buildBubble(root: FrameLayout): NavigationOverlayContent {
        val radius = dp(NavigationOverlayScreen.BUBBLE_SIZE_DP) / 2
        fun background(side: NavigationOverlaySide?) =
            ballOverlayBackground(palette.primary, radius, side, dp(2), palette.surface)
        root.background = background(side = null)
        root.isClickable = true
        root.setOnClickListener { actions.onExpand() }
        actions.dragToMove(root)
        val counter = label(size = 12f, color = palette.onPrimary, lines = 1, strong = true).apply {
            // The ball does not grow with the font, so neither may this; screen readers get the whole text.
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            gravity = Gravity.CENTER
            minimumHeight = 0
            includeFontPadding = false
        }
        val icon = ImageView(context).apply {
            setImageResource(R.drawable.ic_navigation_notification)
            imageTintList = ColorStateList.valueOf(palette.onPrimary)
            contentDescription = null
        }
        root.addView(
            column().apply {
                gravity = Gravity.CENTER
                addView(icon, LinearLayout.LayoutParams(dp(20), dp(20)))
                addView(counter, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            },
            FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT),
        )
        return object : NavigationOverlayContent {
            override fun show(text: OverlayText) {
                counter.text = text.ball
                root.contentDescription = "${text.description}，${ExternalMapCopy.OVERLAY_EXPAND}"
            }

            override fun dock(side: NavigationOverlaySide?) {
                root.background = background(side)
            }
        }
    }

    /** A flat pill: ink for the main step, muted paper for the rest and for what cannot be pressed now. */
    private fun button(label: String, isMain: Boolean, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        textSize = 14f
        typeface = STRONG
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        minimumHeight = dp(48)
        stateListAnimator = null
        background = pillOverlayBackground(
            overlayStateColors(if (isMain) palette.primary else palette.secondarySurface, palette.secondarySurface),
            palette.pressed,
            screen.density,
        )
        setPadding(0, 0, 0, 0)
        setTextColor(overlayStateColors(if (isMain) palette.onPrimary else palette.text, palette.supportingText))
        setOnClickListener { onClick() }
    }

    private fun label(size: Float, color: Int, lines: Int, strong: Boolean = false): TextView = TextView(context).apply {
        textSize = size
        setTextColor(color)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(20)
        if (strong) typeface = STRONG
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun share() = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)

    private fun dp(value: Int) = screen.dp(value)

    private companion object {
        val STRONG: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
