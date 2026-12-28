package cn.anitabi.navigator.data.images

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.anitabi.navigator.data.discovery.DiscoveryLoadCounter
import cn.anitabi.navigator.data.discovery.DiscoveryLoadEndpoint
import cn.anitabi.navigator.data.discovery.DiscoveryLoadError
import cn.anitabi.navigator.data.discovery.DiscoveryLoadOutcome
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTraceConfig
import coil3.decode.DataSource
import coil3.disk.DiskCache
import coil3.request.CachePolicy
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Path.Companion.toOkioPath
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real Coil network fetcher and Android decoder; authored responses are injected, not public HTTPS. */
@RunWith(AndroidJUnit4::class)
class AppImageLoaderTraceInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun decodedNetworkMemoryAndDiskResultsKeepSeparateTraceCountsWithoutClaimingPixels() = runBlocking {
        val trace = enabled()
        val bytes = png()
        val calls = AtomicInteger()
        val client = createAppImageHttpClient().newBuilder().addInterceptor { chain ->
            calls.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("Synthetic image").body(bytes.toResponseBody("image/png".toMediaType())).build()
        }.build()
        val directory = File(context.cacheDir, "image-trace-${UUID.randomUUID()}")
        val diskCache = DiskCache.Builder().directory(directory.toOkioPath()).maxSizeBytes(1_048_576).build()
        val loader = createAppImageLoader(context, client, trace).newBuilder().diskCache(diskCache).build()
        try {
            val request = ImageRequest.Builder(context).data("https://image.anitabi.cn/points/synthetic/trace.png?plan=h160")
                .size(8, 6).allowHardware(false).build()
            val network = loader.execute(request) as SuccessResult
            assertEquals(DataSource.NETWORK, network.dataSource)
            assertEquals(0xff1f71b3.toInt(), network.image.toBitmap().getPixel(0, 0))
            assertEquals(DataSource.MEMORY_CACHE, (loader.execute(request) as SuccessResult).dataSource)
            val disk = loader.execute(request.newBuilder().memoryCachePolicy(CachePolicy.DISABLED).build()) as SuccessResult
            assertEquals(DataSource.DISK, disk.dataSource)
            assertEquals(0xff1f71b3.toInt(), disk.image.toBitmap().getPixel(0, 0))
            val state = trace.snapshot()
            assertEquals(1, calls.get())
            assertEquals(3L, state.counters[DiscoveryLoadCounter.IMAGE_REQUEST_COUNT])
            assertEquals(3L, state.counters[DiscoveryLoadCounter.IMAGE_SUCCESS_COUNT])
            assertEquals(1L, state.counters[DiscoveryLoadCounter.IMAGE_MEMORY_HIT_COUNT])
            assertEquals(1L, state.counters[DiscoveryLoadCounter.IMAGE_DISK_HIT_COUNT])
            assertEquals(2L, state.counters[DiscoveryLoadCounter.IMAGE_DECODE_COUNT])
            val http = state.requests.single { it.endpoint == DiscoveryLoadEndpoint.IMAGE }
            assertEquals(1L, http.completedCount)
            assertEquals(bytes.size.toLong(), http.receivedBytes)
            assertEquals(2, state.events.count { it.phase == DiscoveryLoadPhase.IMAGE_DECODE && it.outcome == DiscoveryLoadOutcome.OBSERVED })
            assertTrue(state.events.none { it.phase == DiscoveryLoadPhase.FIRST_VISIBLE_IMAGE })
            assertTrue(state.pendingSpans.isEmpty())
        } finally {
            loader.shutdown()
            diskCache.shutdown()
            directory.deleteRecursively()
        }
    }

    @Test fun successfulHttpBodyAndFailedActualDecoderAreDifferentResults() = runBlocking {
        val trace = enabled()
        val client = createAppImageHttpClient().newBuilder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("Synthetic corrupt image").body("not-image".toResponseBody("image/png".toMediaType())).build()
        }.build()
        val loader = createAppImageLoader(context, client, trace)
        try {
            val result = loader.execute(ImageRequest.Builder(context)
                .data("https://image.anitabi.cn/points/synthetic/corrupt.png?plan=h160")
                .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build())
            assertTrue(result is ErrorResult)
            val state = trace.snapshot()
            assertEquals(1L, state.counters[DiscoveryLoadCounter.IMAGE_ERROR_COUNT])
            val load = state.events.single { it.phase == DiscoveryLoadPhase.IMAGE_LOAD }
            assertEquals(DiscoveryLoadOutcome.FAILED, load.outcome)
            assertEquals(DiscoveryLoadError.DECODE, load.error)
            val http = state.requests.single { it.endpoint == DiscoveryLoadEndpoint.IMAGE }
            assertEquals(mapOf(DiscoveryLoadOutcome.OBSERVED to 1L), http.outcomes)
            assertEquals(9L, http.receivedBytes)
            assertTrue(state.pendingSpans.isEmpty())
        } finally { loader.shutdown() }
    }

    @Test fun cancellationClosesLogicalLoadAndLaterTransportWithoutFailureCounters() = runBlocking {
        val trace = enabled()
        val entered = CompletableDeferred<Unit>()
        val failed = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val client = createAppImageHttpClient().newBuilder()
            .eventListener(object : okhttp3.EventListener() {
                override fun callFailed(call: okhttp3.Call, ioe: IOException) { failed.complete(Unit) }
            })
            .addInterceptor {
                entered.complete(Unit)
                release.await()
                throw IOException("Synthetic cancelled image")
            }.build()
        val loader = createAppImageLoader(context, client, trace)
        try {
            val load = async(Dispatchers.Default) {
                loader.execute(ImageRequest.Builder(context).data("https://image.anitabi.cn/points/synthetic/cancel.png")
                    .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build())
            }
            withTimeout(10_000) { entered.await() }
            load.cancelAndJoin()
            release.countDown()
            withTimeout(10_000) { failed.await() }
            val state = trace.snapshot()
            assertEquals(1L, state.counters[DiscoveryLoadCounter.IMAGE_CANCEL_COUNT])
            assertEquals(0L, state.counters[DiscoveryLoadCounter.IMAGE_ERROR_COUNT] ?: 0)
            assertEquals(DiscoveryLoadOutcome.CANCELLED, state.events.single { it.phase == DiscoveryLoadPhase.IMAGE_LOAD }.outcome)
            val http = state.requests.single { it.endpoint == DiscoveryLoadEndpoint.IMAGE }
            assertEquals(mapOf(DiscoveryLoadOutcome.CANCELLED to 1L), http.outcomes)
            assertTrue(state.pendingSpans.isEmpty())
        } finally {
            release.countDown()
            loader.shutdown()
        }
    }

    @Test fun identicalColdLoadsShareOneDownloadAndAnotherLoaderReadsTheSavedBytes() = runBlocking {
        val bytes = png()
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val http = createAppImageHttpClient().newBuilder().addInterceptor { chain ->
            calls.incrementAndGet()
            entered.complete(Unit)
            if (!release.await(10, TimeUnit.SECONDS)) throw IOException("Test did not release image")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("Synthetic image").body(bytes.toResponseBody("image/png".toMediaType())).build()
        }.build()
        val dir = File(context.cacheDir, "browsing-${UUID.randomUUID()}")
        fun cache() = DiskCache.Builder().directory(dir.toOkioPath()).maxSizeBytes(BROWSING_IMAGE_BYTES).build()
        val request = ImageRequest.Builder(context).data("https://image.anitabi.cn/points/test/same.jpg?plan=h160")
            .allowHardware(false).size(8, 6).build()
        val disk = cache()
        val first = createAppImageLoader(context, http).newBuilder().diskCache(disk).build()
        try {
            val loads = List(10) { async { first.execute(request) } }
            withTimeout(10_000) { entered.await() }
            release.countDown()
            val results = withTimeout(10_000) { loads.awaitAll() }
            assertTrue(results.all { it is SuccessResult })
            assertEquals(1, calls.get())
            assertEquals(DataSource.MEMORY_CACHE, (first.execute(request) as SuccessResult).dataSource)
        } finally {
            release.countDown()
            first.shutdown()
            disk.shutdown()
        }
        val reopened = cache()
        val second = createAppImageLoader(context, http).newBuilder().diskCache(reopened).build()
        try {
            val saved = second.execute(request) as SuccessResult
            assertEquals(DataSource.DISK, saved.dataSource)
            assertEquals(0xff1f71b3.toInt(), saved.image.toBitmap().getPixel(0, 0))
            assertEquals(1, calls.get())
        } finally {
            second.shutdown()
            reopened.shutdown()
            dir.deleteRecursively()
        }
    }

    @Test fun openingADetailDoesNotWaitForAQueueOfMapThumbnails() = runBlocking {
        val bytes = png()
        val thumbs = AtomicInteger()
        val full = AtomicInteger()
        val busy = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val http = createAppImageHttpClient().newBuilder().addInterceptor { chain ->
            when (chain.request().url.queryParameter("plan")) {
                "h160" -> {
                    if (thumbs.incrementAndGet() == 6) busy.complete(Unit)
                    if (!release.await(15, TimeUnit.SECONDS)) throw IOException("Thumbnails blocked the detail")
                }
                "h360" -> full.incrementAndGet()
                else -> throw IOException("Unexpected full-size request")
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("Synthetic image").body(bytes.toResponseBody("image/png".toMediaType())).build()
        }.build()
        val loader = createAppImageLoader(context, http)
        fun request(id: Int, plan: String) = ImageRequest.Builder(context)
            .data("https://image.anitabi.cn/points/test/$id.jpg?plan=$plan")
            .diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED).build()
        try {
            val queue = List(16) { async { loader.execute(request(it, "h160")) } }
            withTimeout(10_000) { busy.await() }
            val detail = withTimeout(10_000) { loader.execute(request(0, "h360")) }
            assertTrue(detail is SuccessResult)
            assertEquals(1, full.get())
            assertEquals(6, thumbs.get())
            release.countDown()
            assertTrue(withTimeout(10_000) { queue.awaitAll() }.all { it is SuccessResult })
        } finally {
            release.countDown()
            loader.shutdown()
        }
    }

    private fun enabled() = DiscoveryLoadTrace(DiscoveryLoadTraceConfig(enabled = true))
    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(8, 6, Bitmap.Config.ARGB_8888)
        return try {
            bitmap.eraseColor(0xff1f71b3.toInt())
            ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}
