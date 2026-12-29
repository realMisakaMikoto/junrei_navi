package cn.anitabi.navigator.navigation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TravelMode
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MapChooserInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val preferences = MapPreferences(context)
    private val previous = preferences.saved()
    private val target = MapTarget("公开测试地点", GeoPoint(31.2, 121.4), TravelMode.BIKE)
    private val options = listOf(MapOption("one", "路线地图", false), MapOption("two", "地点地图", true))

    @After fun restore() {
        preferences.save(previous)
    }

    @Test fun oneTimeSelectionDoesNotOverwriteTheDefaultAndResetIsPersistent() {
        assertTrue(preferences.save("one"))
        val choices = mutableListOf<MapChoice>()
        compose.setContent {
            AnitabiTheme {
                MapChooserDialog(target, options, close = {}, choose = { choice ->
                    choices += choice
                    if (choice.remember) preferences.save(choice.option.packageName)
                })
            }
        }
        compose.letButtonsSettle()
        compose.onNodeWithText("仅查看地点").assertIsDisplayed()
        compose.onNodeWithTag("map-option-two").performClick()
        compose.onNodeWithText("仅本次").performClick()
        compose.runOnIdle {
            assertEquals(MapChoice(options.last(), false), choices.single())
            assertEquals("one", MapPreferences(context).saved())
        }
        compose.onNodeWithText("始终使用").performClick()
        compose.runOnIdle {
            assertEquals(MapChoice(options.last(), true), choices.last())
            assertEquals("two", MapPreferences(context).saved())
            assertTrue(preferences.save(null))
            assertNull(MapPreferences(context).saved())
        }
    }

    @Test fun copyingWhenNoApplicationIsAvailableDoesNotLaunchAnything() {
        var closed = false
        compose.setContent {
            AnitabiTheme {
                MapChooserDialog(target, emptyList(), close = { closed = true }, choose = { error("No application") })
            }
        }
        compose.letButtonsSettle()
        compose.onNodeWithText("复制目的地").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test fun cancellingDoesNotPassTheDestinationToAnyone() {
        var closed = false
        compose.setContent {
            AnitabiTheme {
                MapChooserDialog(target, options, close = { closed = true }, choose = { error("Cancelled") })
            }
        }
        compose.letButtonsSettle()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(closed) }
    }
}
