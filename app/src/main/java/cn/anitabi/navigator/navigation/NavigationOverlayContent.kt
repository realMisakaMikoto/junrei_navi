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
import androidx.core.content.ContextCompat
import cn.anitabi.navigator.R
import cn.anitabi.navigator.ui.copy.ExternalMapCopy

/** What the buttons and handles of the floating window do. */
internal interface NavigationOverlayActions {
    fun onStep()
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
    fun show(text: OverlayText) = Unit
    fun guide(state: NavigationRuntimeState, glance: GlanceGuidance) = Unit
    fun release() = Unit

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
    fun build(form: NavigationOverlayForm, root: FrameLayout, guided: Boolean = false): NavigationOverlayContent {
        root.removeAllViews()
        root.setOnClickListener(null)
        root.setOnTouchListener(null)
        root.isClickable = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // At the edge, dragging the ball would otherwise be taken for the gesture to go back.
            val ball = Rect(0, 0, dp(NavigationOverlayScreen.BUBBLE_SIZE_DP), dp(NavigationOverlayScreen.BUBBLE_SIZE_DP))
            root.systemGestureExclusionRects = if (form == NavigationOverlayForm.BUBBLE) listOf(ball) else emptyList()
        }
        if (guided) return GlanceWindow(context, screen, palette, actions).build(form, root)
        return when (form) {
            NavigationOverlayForm.PANEL -> buildPanel(root)
            NavigationOverlayForm.BUBBLE -> buildBubble(root)
        }
    }

    private fun buildPanel(root: FrameLayout): NavigationOverlayContent {
        root.background = roundedOverlayBackground(palette.surface, dp(20), dp(1).coerceAtLeast(1), palette.outline)
        val panel = column().apply { setPadding(0, 0, 0, dp(4)) }
        root.addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val title = label(size = 17f, color = palette.text, lines = 2, strong = true).apply {
            minimumHeight = dp(48)
            setPadding(0, dp(4), 0, dp(4))
        }
        panel.addView(header(title), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val summary = label(size = 15f, color = palette.supportingText, lines = 2)
        val status = label(size = 15f, color = palette.supportingText, lines = 3)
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
        panel.addView(step, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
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
            }
        }
    }

    private fun header(title: TextView): View {
        val dragRegion = row().apply {
            isClickable = true
            contentDescription = ExternalMapCopy.OVERLAY_MOVE
            setOnClickListener { actions.onChangeCorner() }
            addView(OverlayDragGripView(context, palette.supportingText), LinearLayout.LayoutParams(dp(24), dp(48)))
            addView(title, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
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
            addView(dragRegion, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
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
        val large = context.resources.configuration.fontScale > 1.2f
        val pause = smallButton(ExternalMapCopy.PAUSE, R.drawable.ic_overlay_pause, large, actions::onPause)
        val open = smallButton(ExternalMapCopy.APP, R.drawable.ic_overlay_return, large, actions::onOpenApp).apply {
            contentDescription = ExternalMapCopy.BACK_TO_APP
        }
        val end = smallButton(ExternalMapCopy.END, R.drawable.ic_overlay_stop, large, actions::onEnd)
        val handle = LinearLayout.LayoutParams(dp(48), dp(48))
        val controls = row().apply {
            addView(pause, share())
            addView(open, share(LONGER_LABEL))
        }
        if (!large) return controls.apply {
            addView(end, share())
            addView(resize, handle)
        }
        return column().apply {
            controls.setPadding(0, 0, dp(8), 0)
            addView(controls, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(row().apply {
                addView(end, share())
                addView(resize, handle)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    private fun smallButton(label: String, icon: Int, large: Boolean, onClick: () -> Unit): Button =
        button(label, isMain = false, onClick).apply {
            val tint = currentTextColor
            val glyph = ContextCompat.getDrawable(context, icon)?.mutate()?.apply {
                setTint(tint)
                setBounds(0, 0, dp(24), dp(24))
            }
            if (large) {
                setCompoundDrawables(glyph, null, null, null)
                compoundDrawablePadding = dp(2)
                setPadding(dp(8), dp(6), dp(8), dp(6))
            } else {
                setCompoundDrawablesRelative(null, glyph, null, null)
                setPadding(dp(3), dp(8), dp(3), dp(8))
            }
            includeFontPadding = false
            maxLines = 2
        }

    private fun buildBubble(root: FrameLayout): NavigationOverlayContent {
        val radius = dp(NavigationOverlayScreen.BUBBLE_SIZE_DP) / 2
        fun background(side: NavigationOverlaySide?) =
            ballOverlayBackground(palette.primary, radius, side, dp(3), palette.surface)
        root.background = background(side = null)
        root.isClickable = true
        root.setOnClickListener { actions.onExpand() }
        actions.dragToMove(root)
        val counter = label(size = 12f, color = palette.onPrimary, lines = 1, strong = true).apply {
            // The ball does not grow with the font, so neither may this; screen readers get the whole text.
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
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
                addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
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

    /** A flat pill: ink for the main step, muted paper for the rest. */
    private fun button(label: String, isMain: Boolean, onClick: () -> Unit): Button = Button(context).apply {
        text = label
        textSize = if (isMain) 18f else 16f
        typeface = STRONG
        isAllCaps = false
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        minimumHeight = dp(48)
        stateListAnimator = null
        val color = if (isMain) palette.primary else palette.secondarySurface
        val warning = !isMain && label == ExternalMapCopy.END
        val edge = if (isMain) null else if (warning) palette.warning else palette.outline
        background = pillOverlayBackground(color, palette.pressed, screen.density, edge)
        setPadding(dp(4), dp(8), dp(4), dp(8))
        setTextColor(if (isMain) palette.onPrimary else if (warning) palette.warning else palette.text)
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

    private fun share(weight: Float = 1f) = LinearLayout.LayoutParams(0, WRAP_CONTENT, weight)

    private fun dp(value: Int) = screen.dp(value)

    private companion object {
        val STRONG: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        /** The room for three characters where the others have two. */
        const val LONGER_LABEL = 1.4f
    }
}
