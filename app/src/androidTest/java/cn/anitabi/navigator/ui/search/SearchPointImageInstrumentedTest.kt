package cn.anitabi.navigator.ui.search

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import cn.anitabi.navigator.core.model.Anime
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryPoint
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.DiscoveryState
import cn.anitabi.navigator.data.discovery.DiscoverySubject
import cn.anitabi.navigator.data.images.ControlledImageTransport
import cn.anitabi.navigator.data.images.createAppImageLoader
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.PointCopy
import cn.anitabi.navigator.ui.design.Size
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.home.HomeActions
import cn.anitabi.navigator.ui.home.HomeUi
import cn.anitabi.navigator.ui.home.MapHomeScreen
import cn.anitabi.navigator.ui.letButtonsSettle
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Explicit controlled-HTTPS selector with real Coil/Android PNG decoding in a home spot row
 * (the v0.3 work card; before v0.3 this covered the old selection page row).
 * Run with a fresh ControlledImageServer: its retry resource fails the first request per server.
 * All metadata is authored; no public image/data request, map, route or device permission is used.
 */
@OptIn(coil3.annotation.DelicateCoilApi::class)
class SearchPointImageInstrumentedTest {
    @get:Rule val compose = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var transport: ControlledImageTransport
    private lateinit var previous: ImageLoader
    private lateinit var loader: ImageLoader

    @Before fun installControlledTransport() {
        transport = ControlledImageTransport(context)
        previous = SingletonImageLoader.get(context)
        loader = createAppImageLoader(context, transport.client).newBuilder()
            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
        SingletonImageLoader.setUnsafe(loader)
    }

    @After fun restoreLoader() {
        if (::previous.isInitialized) SingletonImageLoader.setUnsafe(previous)
        if (::loader.isInitialized) loader.shutdown()
    }

    @Test fun pointThumbnailMissingFailureAndRetryKeepRowSelectionAndDecodedPixels() {
        val point = DiscoveryPoint(901L, "synthetic-search-point", GeoPoint(0.0, 0.0), name = POINT_NAME, detailsVersion = "fixture")
        var state by mutableStateOf(workLayer(point))
        var selected by mutableStateOf(emptySet<String>())
        var toggles = 0
        var opens = 0
        compose.setContent { AnitabiTheme {
            MapHomeScreen(
                ui = HomeUi(discovery = state, selection = SearchUiState(selectedPointIds = selected)),
                actions = HomeActions(
                    onPoint = { _, _ -> opens++ },
                    onTogglePoint = { entry ->
                        assertEquals(SCOPED_POINT_ID, entry.id)
                        toggles++
                        selected = if (entry.id in selected) emptySet() else setOf(entry.id)
                    },
                ),
                mapContent = { Box(it) },
            )
        } }
        compose.onNodeWithContentDescription(NO_IMAGE, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription(RETRY).assertDoesNotExist()
        assertTrue("NoImage must not perform an image request", transport.responses.isEmpty())
        compose.onNodeWithContentDescription(PointCopy.ADD).assertIsOff().performClick().assertIsOn()
        compose.runOnIdle {
            state = workLayer(point.copy(imageUrl = "/images/points/synthetic-owner/retry.png?v=search-ui-fixture"))
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(RETRY).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription(NO_IMAGE, useUnmergedTree = true).assertDoesNotExist()
        assertEquals(listOf(404), transport.responses.map { it.status })
        compose.onNodeWithContentDescription(PointCopy.ADD).assertIsOn()
        compose.onNodeWithContentDescription(RETRY).assertIsDisplayed().performClick()
        compose.waitUntil(10_000) {
            val image = compose.onNodeWithTag(TestTags.thumb(SCOPED_POINT_ID), useUnmergedTree = true).captureToImage()
            val pixel = image.toPixelMap()[image.width / 2, image.height / 2]
            abs(pixel.red * 255 - 31) < 1 && abs(pixel.green * 255 - 113) < 1 && abs(pixel.blue * 255 - 179) < 1
        }
        assertEquals(listOf(404, 200), transport.responses.map { it.status })
        assertTrue(transport.responses.all { it.anitabi && !it.control && !it.legacyPrefix &&
            it.plan == "h160" && it.sensitiveHeadersAbsent })
        compose.onNodeWithContentDescription(RETRY).assertDoesNotExist()
        compose.onNodeWithTag(TestTags.thumb(SCOPED_POINT_ID), useUnmergedTree = true)
            .assertWidthIsEqualTo(92.dp).assertHeightIsEqualTo(Size.thumb)
        compose.onNodeWithContentDescription(PointCopy.ADD).assertIsOn()
        compose.runOnIdle {
            assertEquals("Image retry must not toggle the row's add action", 1, toggles)
            assertEquals("Image retry must not open the spot", 0, opens)
            assertEquals(setOf(SCOPED_POINT_ID), selected)
            assertTrue("Image recovery must preserve the authored WGS84 position",
                state.pointsById.getValue(SCOPED_POINT_ID).coordinate == point.coordinate)
        }
        compose.letButtonsSettle()
        compose.onNodeWithContentDescription(PointCopy.ADD).performClick().assertIsOff()
        compose.runOnIdle { assertEquals(2, toggles) }
    }

    /** The home card opened on the work layer for one authored spot. */
    private fun workLayer(point: DiscoveryPoint): DiscoveryUiState {
        val subject = DiscoverySubject(Anime(point.subjectId, "Synthetic search work"), pointIds = listOf(point.id))
        val snapshot = DiscoverySnapshot("fixture", 1, 1, listOf(subject), listOf(point), loadedPages = setOf(0), endVersionVerified = true)
        val base = DiscoveryUiState(data = DiscoveryState(snapshot = snapshot, initialized = true), pointsById = mapOf(point.id to point))
        return base.copy(panel = base.panel.open(DiscoveryPanel.Subject(point.subjectId)))
    }

    private companion object {
        const val POINT_NAME = "Synthetic search point"
        const val SCOPED_POINT_ID = "901::synthetic-search-point"
        const val NO_IMAGE = "\u6682\u65e0\u56fe\u7247"
        const val RETRY = "\u56fe\u7247\u52a0\u8f7d\u5931\u8d25\uff0c\u91cd\u8bd5"
    }
}
