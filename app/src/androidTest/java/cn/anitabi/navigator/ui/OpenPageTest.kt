package cn.anitabi.navigator.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** What becomes of a page that is asked for while it is open. The pages are empty; what counts is how often one begins. */
class OpenPageTest {
    @get:Rule val composeRule = createComposeRule()

    private lateinit var controller: NavHostController
    private val begun = mutableListOf<String>()

    @Test
    fun thePageThatIsOpenGoesOnAsItIs() {
        show()
        composeRule.runOnIdle { controller.open(AppRoutes.NAVIGATION) }
        composeRule.runOnIdle { controller.open(AppRoutes.NAVIGATION) }
        composeRule.runOnIdle {
            assertEquals(listOf(AppRoutes.HOME, AppRoutes.NAVIGATION), begun)
            controller.popBackStack()
        }
        composeRule.runOnIdle { assertEquals(AppRoutes.HOME, controller.currentDestination?.route) }
    }

    private fun show() = composeRule.setContent {
        controller = rememberNavController()
        NavHost(controller, startDestination = AppRoutes.HOME) {
            composable(AppRoutes.HOME) { Page(AppRoutes.HOME) }
            composable(AppRoutes.NAVIGATION) { Page(AppRoutes.NAVIGATION) }
        }
    }

    @Composable
    private fun Page(route: String) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            begun += route
            onDispose {}
        }
    }
}
