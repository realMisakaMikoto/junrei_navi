package cn.anitabi.navigator.ui.basemap

import android.content.Context
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.descendants
import androidx.test.core.app.ApplicationProvider
import cn.anitabi.navigator.R
import cn.anitabi.navigator.navigation.*
import cn.anitabi.navigator.security.AppAppearance
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = BasemapApplication::class)
class GlanceFallbackTest {
    @Test fun noSnapshotViewIsCreatedEvenWhenTheFloatingPanelIsReopened() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val screen = NavigationOverlayScreen(context, context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
        val state = StudyData.guidance(StudyData.plan(), 0)
        val glance = GlanceGuidance("80 米", R.drawable.ic_glance_pending, "左转", "继续前行")
        for (theme in listOf(AppAppearance.LIGHT, AppAppearance.DARK)) {
            val window = GlanceWindow(context, screen, overlayPalette(context, theme), Actions)
            for (form in listOf(NavigationOverlayForm.PANEL, NavigationOverlayForm.BUBBLE, NavigationOverlayForm.PANEL)) {
                val root = FrameLayout(context)
                val view = window.build(form, root)
                view.guide(state, glance)
                assertFalse(root.descendants.any { it is GlanceMap })
                if (form == NavigationOverlayForm.PANEL) {
                    val labels = root.descendants.filterIsInstance<TextView>().map { it.text.toString() }.toList()
                    assertTrue(labels.containsAll(listOf("80 米", "左转", "继续前行")))
                }
                view.release()
            }
        }
    }

    private object Actions : NavigationOverlayActions {
        override fun dragToMove(handle: View) = Unit
        override fun dragToResize(handle: View) = Unit
        override fun onStep() = error("No auto step")
        override fun onPause() = error("No auto pause")
        override fun onOpenApp() = error("No auto open")
        override fun onEnd() = error("No auto end")
        override fun onCollapse() = Unit
        override fun onExpand() = Unit
        override fun onChangeCorner() = Unit
        override fun onToggleSize() = Unit
    }
}
