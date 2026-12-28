package cn.anitabi.navigator.data.images

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.disk.DiskCache
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Path.Companion.toOkioPath
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CoverSheetInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dir = File(context.cacheDir, "icon-sheet-${UUID.randomUUID()}")
    private val cache = DiskCache.Builder().directory(dir.toOkioPath()).maxSizeBytes(2_000_000L).build()
    private var time = 1L
    private var version = "a"
    private var sheet = webp()
    private val requests = mutableListOf<String>()
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        check(request.url.isHttps && request.url.host == "www.anitabi.cn")
        requests.add(request.url.encodedPath)
        val body = when (request.url.encodedPath) {
            "/d/bangumi-icons.json" ->
                """{"src":"/d/bangumi-icons.webp?v=$version","ids":[11,22],"fallbackSrc":"/unused.png"}""".encodeToByteArray()
            "/d/bangumi-icons.webp" -> sheet
            else -> error("Unexpected path")
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
            .message("Local fixture").body(body.toResponseBody()).build()
    }.build()

    private fun store() = CoverSheetStore({ cache }, client) { time }

    @After fun close() {
        cache.shutdown()
        dir.deleteRecursively()
    }

    @Test fun reuseWhileMeteredCheckOnlyTheIndexAfterADayAndKeepOldSheetIfAnUpdateIsCorrupt() = runBlocking {
        val source = store()
        assertTrue(source.sheets(false).toList().isEmpty())
        assertTrue(requests.isEmpty())
        val url = "https://image.anitabi.cn/bangumi/22.jpg?plan=h160"
        val first = source.sheets(true).toList().single()
        checkGreen(first, url)
        assertEquals(listOf("/d/bangumi-icons.json", "/d/bangumi-icons.webp"), requests)
        assertNull(first.icon(url.replace("/22.", "/33.")))
        assertNull(first.icon(url.replace("h160", "h360")))
        assertNull(first.icon("$url&v=next"))
        assertNull(first.icon(url.replace("/bangumi/", "/user/2/bangumi/")))
        checkGreen(store().sheets(true).toList().single(), url)
        time += 86_400_001L
        checkGreen(store().sheets(false).toList().single(), url)
        assertEquals(2, requests.size)
        checkGreen(source.sheets(true).toList().single(), url)
        assertEquals(3, requests.size)
        assertEquals("/d/bangumi-icons.json", requests.last())

        time += 86_400_001L
        sheet = "broken".encodeToByteArray()
        version = "b"
        checkGreen(source.sheets(true).toList().single(), url)
        checkGreen(source.sheets(true).toList().single(), url)
        assertEquals(5, requests.size)
        checkGreen(store().sheets(false).toList().single(), url)
        cache.clear()
        assertTrue(store().sheets(false).toList().isEmpty())
    }

    @Test fun rejectUnsupportedOriginsDuplicateIdsOversizedSheetsAndInconsistentDimensions() = runBlocking {
        version = "b&next=redirect"
        assertTrue(store().sheets(true).toList().isEmpty())
        assertEquals(1, requests.size)
        val input = CoverIndex("/d/bangumi-icons.webp?v=1", listOf(11L, 22L))
        assertFalse(input.copy(src = "https://example.org/d/bangumi-icons.webp?v=1").valid)
        assertFalse(input.copy(ids = listOf(1L, 1L)).valid)
        assertNull(CoverSheet.decode(input.copy(ids = (1L..21L).toList()), sheet))
        version = "x2"
        sheet = ByteArray(1_500_001)
        assertTrue(store().sheets(true).toList().isEmpty())
        assertEquals(0L, cache.size)
    }

    private fun checkGreen(sheet: CoverSheet, url: String) {
        val tile = requireNotNull(sheet.icon(url))
        assertEquals(60, tile.width)
        assertEquals(60, tile.height)
        assertTrue(Color.green(tile.getPixel(30, 30)) > 240)
    }

    @Suppress("DEPRECATION")
    private fun webp(): ByteArray {
        val bitmap = Bitmap.createBitmap(1200, 60, Bitmap.Config.ARGB_8888)
        return try {
            Canvas(bitmap).drawRect(60f, 0f, 120f, 60f, Paint().also { it.color = Color.GREEN })
            ByteArrayOutputStream().use { bytes ->
                check(bitmap.compress(Bitmap.CompressFormat.WEBP, 100, bytes))
                bytes.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
