package cn.anitabi.navigator.navigation

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import cn.anitabi.navigator.R
import cn.anitabi.navigator.ui.navigation.TransitVehicle
import cn.anitabi.navigator.ui.navigation.vehicle

/** One touch expands in place. Only the labelled return action opens the full app. */
internal class GlanceWindow(
    private val context: Context,
    private val screen: NavigationOverlayScreen,
    private val palette: OverlayPalette,
    private val actions: NavigationOverlayActions,
) {
    private val teal = Color.rgb(0, 84, 82)
    private fun dp(value: Int) = screen.dp(value)

    private fun ImageView.showVehicle(state: NavigationRuntimeState) {
        val mode = state.plan?.legs?.getOrNull(state.progress?.legIndex ?: -1)?.vehicle()
        val icon = when (mode) {
            TransitVehicle.FERRY -> R.drawable.ic_glance_ferry
            TransitVehicle.COACH, TransitVehicle.BUS -> R.drawable.ic_glance_bus
            else -> R.drawable.ic_glance_train
        }
        if (tag != icon) {
            setImageResource(icon)
            tag = icon
        }
    }

    fun build(form: NavigationOverlayForm, root: FrameLayout): NavigationOverlayContent {
        root.contentDescription = null
        root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        return if (form == NavigationOverlayForm.BUBBLE) bubble(root) else panel(root)
    }

    private fun bubble(root: FrameLayout): NavigationOverlayContent {
        val face = label(25f, 1, true).apply {
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            includeFontPadding = false
            setAutoSizeTextTypeUniformWithConfiguration(10, 26, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val vehicle = ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        root.addView(face, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(vehicle, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(4)
        })
        root.setOnClickListener { actions.onExpand() }
        actions.dragToMove(root)
        return object : NavigationOverlayContent {
            override fun dock(side: NavigationOverlaySide?) {
                root.background = ballOverlayBackground(teal, dp(24), side, dp(2), Color.WHITE)
            }

            override fun guide(state: NavigationRuntimeState, glance: GlanceGuidance) {
                vehicle.visibility = if (glance.riding) View.VISIBLE else View.GONE
                if (glance.riding) vehicle.showVehicle(state)
                face.setPadding(dp(3), dp(if (glance.riding) 22 else 3), dp(3), dp(3))
                face.text = if (glance.riding && glance.chip == "下站下车") "1站" else if (glance.riding) glance.chip else glance.symbol
                root.contentDescription = "展开导航小窗，${glance.words}"
            }
        }.also { it.dock(null) }
    }

    private fun panel(root: FrameLayout): NavigationOverlayContent {
        root.background = roundedOverlayBackground(teal, dp(18))
        val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val map = GlanceMap(context, palette)
        val header = FrameLayout(context).apply {
            addView(map, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            setOnClickListener { actions.onCollapse() }
            contentDescription = "收起导航小窗，可拖动移位"
            actions.dragToMove(this)
        }
        body.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val collapse = label(22f, 1, true).apply {
            text = "−"
            contentDescription = "收回贴边球"
            gravity = Gravity.CENTER
            background = roundedOverlayBackground(Color.argb(206, 30, 45, 46), dp(24))
            setOnClickListener { actions.onCollapse() }
        }
        header.addView(collapse, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
            topMargin = dp(5)
            marginEnd = dp(5)
        })
        val symbol = label(24f, 1, true).apply {
            gravity = Gravity.CENTER
            setAutoSizeTextTypeUniformWithConfiguration(11, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val vehicle = ImageView(context).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val sign = FrameLayout(context).apply {
            addView(symbol, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(vehicle, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
        val action = label(16f, 2, true)
        val detail = label(14f, 2, false).apply { setTextColor(Color.rgb(187, 233, 225)) }
        val words = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(action, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(detail, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val footer = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(10), dp(9))
            minimumHeight = dp(58)
            addView(sign, LinearLayout.LayoutParams(dp(36), dp(38)))
            addView(words, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            setOnClickListener { actions.onOpenApp() }
            actions.dragToMove(this)
        }
        body.addView(footer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(body, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        return object : NavigationOverlayContent {
            override fun guide(state: NavigationRuntimeState, glance: GlanceGuidance) {
                action.text = glance.action
                vehicle.visibility = if (glance.riding) View.VISIBLE else View.GONE
                symbol.visibility = if (glance.riding) View.GONE else View.VISIBLE
                if (glance.riding) vehicle.showVehicle(state) else symbol.text = glance.symbol
                detail.text = glance.detail
                detail.visibility = if (glance.detail.isEmpty()) View.GONE else View.VISIBLE
                footer.contentDescription = "${glance.words}。返回完整导航"
                map.follow(state)
            }

            override fun release() = map.release()
        }
    }

    private fun label(size: Float, lines: Int, bold: Boolean) = TextView(context).apply {
        textSize = size
        setTextColor(Color.WHITE)
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }
}
