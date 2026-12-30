package cn.anitabi.navigator.ui.discovery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.PilgrimagePoint
import cn.anitabi.navigator.data.journal.Scene
import cn.anitabi.navigator.ui.journal.SceneViewer
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import cn.anitabi.navigator.ui.copy.ImageCopy
import cn.anitabi.navigator.ui.home.HomeFixture
import cn.anitabi.navigator.ui.home.HomeNearby
import cn.anitabi.navigator.ui.home.areaWorks
import cn.anitabi.navigator.ui.home.layers.MapWorks
import cn.anitabi.navigator.ui.home.layers.PhotoStrip
import cn.anitabi.navigator.ui.home.layers.Screenshot
import cn.anitabi.navigator.ui.home.layers.areaPhotos
import cn.anitabi.navigator.ui.theme.AnitabiTheme
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.SuccessResult
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Pictures that fail in a long list, and looking at one closely. No picture leaves the device. */
@OptIn(DelicateCoilApi::class)
class PictureInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<PlatformContext>()
    private val asked = CopyOnWriteArrayList<String>()

    @Volatile
    private var online = true

    @Volatile
    private var pending: CompletableDeferred<Unit>? = null

    /** Red on the left, blue on the right, in the shape of this screen so that the whole picture fills it. */
    private lateinit var picture: Bitmap
    private lateinit var previous: ImageLoader
    private lateinit var loader: ImageLoader

    @Before
    fun answerFromMemory() {
        val screen = screenshot()
        picture = Bitmap.createBitmap(screen.width / 4, screen.height / 4, Bitmap.Config.ARGB_8888)
        screen.recycle()
        val half = picture.width / 2f
        Canvas(picture).run {
            drawRect(0f, 0f, half, picture.height.toFloat(), Paint().apply { color = LEFT })
            drawRect(half, 0f, picture.width.toFloat(), picture.height.toFloat(), Paint().apply { color = RIGHT })
        }
        previous = SingletonImageLoader.get(context)
        loader = ImageLoader.Builder(context).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    asked += chain.request.data.toString()
                    pending?.await()
                    return if (online) SuccessResult(picture.asImage(), chain.request, DataSource.MEMORY)
                    else ErrorResult(image = null, request = chain.request, throwable = IOException("No connection"))
                }
            })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
    }

    @After
    fun restoreLoader() {
        SingletonImageLoader.setUnsafe(previous)
        loader.shutdown()
    }

    @Test
    fun mapCountsIncludeEverySpotButOnlyDistinctFramesOpenFromTheGallery() {
        val spots = HomeFixture.points.take(3).mapIndexed { index, point ->
            point.copy(imageUrl = if (index == 2) null else url(1))
        }
        val outside = HomeFixture.points.last().copy(imageUrl = url(2))
        val state = HomeFixture.fixture().copy(
            pointsById = (spots + outside).associateBy { it.id }, viewportSnapshot = null,
            lastAreaIds = spots.mapTo(linkedSetOf()) { it.id },
        )
        val nearby = HomeNearby.Found(listOf(DiscoveryNearbyEntry(outside.id, 12.0)))
        val frames = areaPhotos(state, nearby)
        assertEquals(listOf(spots.first()), frames)
        assertEquals(listOf(outside), areaPhotos(state.copy(lastAreaIds = emptySet()), nearby))
        val subjects = HomeFixture.subjects.associateBy { it.id }
        val works = areaWorks(state.areaIds, state.pointsById, subjects)
        var subject: Long? = null
        var opened: String? = null
        var zoomed = false
        compose.setContent {
            AnitabiTheme {
                Column {
                    MapWorks(works, covers = false, open = { subject = it })
                    PhotoStrip(frames, subjects, open = { id, _ -> opened = id })
                    Screenshot(url(1), "放大镜头", Modifier.testTag("hero"), caption = "EP02 01:30") { zoomed = true }
                }
            }
        }
        compose.onNodeWithTag("map_work_101").assertTextContains("3").performClick()
        compose.onNodeWithTag("area_photo_${spots.first().id}").assertTextContains("EP01").performClick()
        compose.onNodeWithTag("hero").assertTextContains("EP02 01:30").performClick()
        compose.runOnIdle {
            assertEquals(101L, subject)
            assertEquals(spots.first().id, opened)
            assertTrue(zoomed)
        }
    }

    @Test
    fun failedPicturesAreNotAskedForWhileScrollingAndComeBackTogetherWithOneTap() {
        online = false
        compose.setContent {
            AnitabiTheme {
                // With a clock that stands still every row waits its full time again when it comes back.
                CompositionLocalProvider(LocalPictureFailures provides PictureFailures { 0L }) {
                    LazyColumn(Modifier.fillMaxSize().testTag(LIST)) {
                        items(60) { DiscoveryThumbnail(url(it), Modifier.size(64.dp)) }
                    }
                }
            }
        }
        compose.waitUntil(5_000) { failedOnScreen() >= 3 }
        compose.onNodeWithTag(LIST).performScrollToIndex(59)
        compose.waitUntil(5_000) { asked.any { url(59) in it } }
        compose.onNodeWithTag(LIST).performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals("the row remembers", 1, asked.count { url(1) in it })
        assertTrue(failedOnScreen() >= 3)

        online = true
        compose.onAllNodesWithContentDescription(ImageCopy.RETRY_ICON).onFirst().performClick()
        compose.waitUntil(5_000) { failedOnScreen() == 0 }
        assertEquals("one tap was for all of them", 2, asked.count { url(1) in it })
    }

    @Test
    fun aDoubleTapGoesCloseToTheSpotAndBackAndNoDragShowsBlack() {
        openViewer()
        waitForColors(0.05f to LEFT, 0.75f to RIGHT)

        compose.onNodeWithContentDescription(ImageCopy.VIEWER).performTouchInput { doubleClick(Offset(width * 0.25f, centerY)) }
        // The middle of the picture has moved from the middle of the screen to seven eighths of it.
        waitForColors(0.05f to LEFT, 0.75f to LEFT, 0.95f to RIGHT)

        compose.onNodeWithContentDescription(ImageCopy.VIEWER).performTouchInput {
            swipe(Offset(width * 0.2f, centerY), Offset(width * 0.9f, centerY), durationMillis = 200)
        }
        waitForColors(0.02f to LEFT, 0.95f to LEFT)
        repeat(4) {
            compose.onNodeWithContentDescription(ImageCopy.VIEWER).performTouchInput {
                swipe(Offset(width * 0.9f, centerY), Offset(width * 0.1f, centerY), durationMillis = 200)
            }
        }
        waitForColors(0.05f to RIGHT, 0.98f to RIGHT)

        compose.onNodeWithContentDescription(ImageCopy.VIEWER).performTouchInput { doubleClick(center) }
        waitForColors(0.05f to LEFT, 0.75f to RIGHT)
    }

    @Test
    fun twoFingersEnlargeWhatIsBetweenThem() {
        openViewer()
        waitForColors(0.05f to LEFT, 0.75f to RIGHT)
        compose.onNodeWithContentDescription(ImageCopy.VIEWER).performTouchInput {
            val y = centerY
            pinch(
                Offset(width * 0.20f, y), Offset(width * 0.05f, y),
                Offset(width * 0.30f, y), Offset(width * 0.45f, y),
            )
        }
        waitForColors(0.05f to LEFT, 0.75f to LEFT)
    }

    @Test
    fun aPictureThatFailedInTheViewerCanBeAskedForAgainAndTheOriginalKeepsTheSmallOneOnScreen() {
        online = false
        openViewer()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(ImageCopy.RETRY).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(ImageCopy.CLOSE_VIEWER).assertIsDisplayed()
        online = true
        compose.onNodeWithText(ImageCopy.RETRY).performClick()
        waitForColors(0.05f to LEFT, 0.75f to RIGHT)

        online = false
        compose.onNodeWithText(ImageCopy.FULL).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(ImageCopy.RETRY).fetchSemanticsNodes().isNotEmpty() }
        waitForColors(0.05f to LEFT, 0.75f to RIGHT)
        online = true
        compose.onNodeWithText(ImageCopy.RETRY).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(ImageCopy.RETRY).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText(ImageCopy.FULL).assertDoesNotExist()
        assertEquals(listOf(true, true, false, false), asked.map { "plan=h360" in it })
    }

    @Test
    fun cachedMapThumbnailIsVisibleWhileTheLargerPictureIsStillPending() {
        val gate = CompletableDeferred<Unit>()
        pending = gate
        val preview = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        preview.eraseColor(Color.GREEN)
        val key = MemoryCache.Key(url(0) + "?plan=h160")
        requireNotNull(loader.memoryCache)[key] = MemoryCache.Value(preview.asImage())
        try {
            openViewer()
            waitForColors(0.25f to Color.GREEN, 0.75f to Color.GREEN)
            assertEquals(listOf(url(0) + "?plan=h360"), asked.toList())
        } finally {
            gate.complete(Unit)
        }
        waitForColors(0.25f to LEFT, 0.75f to RIGHT)
    }

    @Test
    fun overlappingPicturesCanBePagedInBothDirectionsWithoutRequestingOriginals() {
        val index = mutableIntStateOf(0)
        compose.setContent {
            AnitabiTheme {
                DiscoveryImageViewer(url(index.intValue), index = index.intValue, count = 3,
                    onSelect = { index.intValue = it }, onClose = {})
            }
        }
        compose.waitUntil(5_000) { asked.size == 1 }
        compose.onNodeWithContentDescription("上一张").performClick()
        compose.waitUntil(5_000) { asked.size == 2 }
        compose.onNodeWithText("3 / 3").assertIsDisplayed()
        compose.onNodeWithContentDescription("下一张").performClick()
        compose.waitUntil(5_000) { asked.size == 3 }
        compose.onNodeWithText("1 / 3").assertIsDisplayed()
        assertEquals(listOf(0, 2, 0).map { url(it) + "?plan=h360" }, asked.toList())
        compose.onNodeWithText("1 / 3").performTouchInput {
            swipe(start = center.copy(y = center.y + 180f), end = center.copy(x = center.x - 400f, y = center.y + 180f))
        }
        compose.onNodeWithText("2 / 3").assertIsDisplayed()
    }

    @Test
    fun sameImageCanBelongToTwoFramesAndRefreshingTheirOrderKeepsTheChosenOne() {
        fun frame(id: String) = Scene(PilgrimagePoint("1::$id", id, GeoPoint(35.0, 139.0), url(0)))
        val first = frame("one")
        val second = frame("two")
        val shots = mutableStateOf(listOf(first, second))
        var opened: String? = null
        compose.setContent {
            AnitabiTheme { SceneViewer(first, shots.value, {}) { opened = it.id } }
        }
        compose.onNodeWithContentDescription("下一张").performClick()
        compose.onNodeWithText("two").assertIsDisplayed()
        compose.runOnIdle { shots.value = listOf(first, frame("extra"), second) }
        compose.onNodeWithText("3 / 3").assertIsDisplayed()
        compose.onNodeWithText("查看机位").performClick()
        compose.runOnIdle { assertEquals(second.id, opened) }
    }

    private fun openViewer() {
        compose.setContent { AnitabiTheme { DiscoveryImageViewer(url(0)) { } } }
        compose.waitUntil(5_000) { asked.isNotEmpty() }
    }

    private fun failedOnScreen() = compose.onAllNodesWithContentDescription(ImageCopy.RETRY_ICON).fetchSemanticsNodes().size

    /** Waits until the screen shows these colors in the middle row, each at its share of the width. */
    private fun waitForColors(vararg expected: Pair<Float, Int>) {
        compose.waitUntil("the picture lies as expected", 5_000) {
            val screen = screenshot()
            try {
                expected.all { (share, color) -> screen.getPixel((screen.width * share).toInt(), screen.height / 2) == color }
            } finally {
                screen.recycle()
            }
        }
    }

    private fun screenshot(): Bitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())

    private fun url(index: Int) = "https://image.anitabi.cn/points/synthetic-owner/picture-$index.png"

    private companion object {
        const val LIST = "pictures"
        val LEFT = Color.rgb(200, 40, 40)
        val RIGHT = Color.rgb(40, 40, 200)
    }
}
