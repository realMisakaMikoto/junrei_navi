package cn.anitabi.navigator.navigation

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import androidx.core.view.descendants
import androidx.core.view.drawToBitmap
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.security.AppAppearance
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/** Use the real View hierarchy without opening a map app or sending navigation commands. */
class NavigationToolWindowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext

    @Test fun stepAndToolsFitAtMinimumAndDefaultSizes() {
        instrumentation.runOnMainSync {
            for (font in listOf(1f, 1.15f, 1.6f, 2f)) {
                val context = app.createConfigurationContext(Configuration(app.resources.configuration).apply { fontScale = font })
                val screen = NavigationOverlayScreen(context, app.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                val sizing = screen.sizing
                for (minimum in listOf(true, false)) {
                    val width = minOf(screen.dp(304), if (minimum) sizing.minimumPanelWidth else sizing.defaultPanelWidth)
                    val height = if (minimum) sizing.minimumPanelHeight else sizing.defaultPanelHeight
                    checkControls(context, screen, width, height, font, minimum)
                }
            }
        }
    }

    private fun checkControls(context: Context, screen: NavigationOverlayScreen, width: Int, height: Int, font: Float, minimum: Boolean) {
        val actions = ActionLog()
        val root = FrameLayout(context)
        val appearance = if (font > 1.2f) AppAppearance.DARK else AppAppearance.LIGHT
        val views = NavigationOverlayViews(context, screen, overlayPalette(context, appearance), actions)
        val panel = views.build(NavigationOverlayForm.PANEL, root)
        val text = OverlayText("下一站 · 站前广场", "第 2 / 5 段 · 还剩 80 米", "快到了，到达后请确认", "到了",
            "前往站前广场", ExternalMapCopy.CONFIRM_ARRIVAL)
        for (label in listOf(ExternalMapCopy.CONFIRM_ARRIVAL, ExternalMapCopy.NEXT_LEG)) {
            panel.show(text.copy(step = label))
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, width, height)
            val buttons = root.descendants.filterIsInstance<Button>().toList()
            assertEquals(listOf(label, ExternalMapCopy.PAUSE, ExternalMapCopy.APP, ExternalMapCopy.END), buttons.map { it.text.toString() })
            val bounds = mutableListOf<Rect>()
            for (button in buttons) {
                val box = Rect(0, 0, button.width, button.height)
                root.offsetDescendantRectToMyCoords(button, box)
                val message = "${button.text}, $font × at ${width}x$height, $box"
                assertTrue(message, box.width() >= screen.dp(48) && box.height() >= screen.dp(48))
                assertTrue(message, box.left >= 0 && box.top >= 0 && box.right <= width && box.bottom <= height)
                assertTrue(message, bounds.none { Rect.intersects(it, box) })
                bounds.add(box)
                val layout = requireNotNull(button.layout)
                assertEquals(message, button.text.length, layout.getLineEnd(layout.lineCount - 1))
                assertTrue(message, layout.height <= button.height - button.compoundPaddingTop - button.compoundPaddingBottom)
                button.performClick()
            }
            if (!minimum && (font == 1f || font == 1.6f) && label == ExternalMapCopy.CONFIRM_ARRIVAL) {
                capture(root, if (font == 1f) "external" else "external-large")
            }
        }
        actions.move!!.performClick()
        actions.resize!!.performClick()
        root.descendants.first { it.contentDescription == ExternalMapCopy.OVERLAY_COLLAPSE }.performClick()
        views.build(NavigationOverlayForm.BUBBLE, root).show(text)
        root.performClick()
        assertEquals(listOf("step", "pause", "return", "end", "step", "pause", "return", "end",
            "move", "resize", "collapse", "expand"), actions.calls)
    }

    private fun capture(view: View, name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureFrontendReview") != "true") return
        val image = view.drawToBitmap()
        val file = File(app.getExternalFilesDir("frontend-review"), "$name-api${Build.VERSION.SDK_INT}.png")
        try {
            file.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
    }

    private class ActionLog : NavigationOverlayActions {
        val calls = mutableListOf<String>()
        var move: View? = null
        var resize: View? = null
        override fun dragToMove(handle: View) { move = handle }
        override fun dragToResize(handle: View) { resize = handle }
        override fun onStep() { calls += "step" }
        override fun onPause() { calls += "pause" }
        override fun onOpenApp() { calls += "return" }
        override fun onEnd() { calls += "end" }
        override fun onCollapse() { calls += "collapse" }
        override fun onExpand() { calls += "expand" }
        override fun onChangeCorner() { calls += "move" }
        override fun onToggleSize() { calls += "resize" }
    }
}
