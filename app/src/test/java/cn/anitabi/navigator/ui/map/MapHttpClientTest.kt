package cn.anitabi.navigator.ui.map

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapHttpClientTest {
    @Test
    fun theTilesOfOneViewAreAllAskedForAtOnce() {
        val underWay = CountDownLatch(TILES)
        val answered = CountDownLatch(1)
        // Nothing leaves the test: every request waits here and then fails.
        val client = mapHttpClient(Interceptor {
            underWay.countDown()
            answered.await()
            throw IOException("synthetic")
        })
        try {
            repeat(TILES) { client.newCall(Request.Builder().url("https://tiles.synthetic.invalid/$it").build()).enqueue(Unheard) }
            assertTrue("${underWay.count} still wait for the others", underWay.await(5, TimeUnit.SECONDS))
            assertEquals(0, client.dispatcher.queuedCallsCount())
        } finally {
            answered.countDown()
            client.dispatcher.executorService.shutdown()
        }
    }

    private object Unheard : Callback {
        override fun onFailure(call: Call, e: IOException) = Unit
        override fun onResponse(call: Call, response: Response) = response.close()
    }

    private companion object {
        const val TILES = 20
    }
}
