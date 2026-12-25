package cn.anitabi.navigator.data.images

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Takes the covers that Anitabi's index names on its copy of Bangumi's pictures from Bangumi itself.
 * What that copy may hand out in a day is shared by everybody who visits Anitabi, and in the afternoon
 * it can be used up. So it is only asked for what Bangumi does not give. Where Bangumi can not be
 * reached at all, the copy is asked right away for a while.
 */
internal class CoverSource(private val nowMillis: () -> Long) : Interceptor {
    @Volatile private var askBangumiFrom = Long.MIN_VALUE

    override fun intercept(chain: Interceptor.Chain): Response {
        val copy = chain.request()
        val original = AnitabiImageReference.originalOf(copy.url)?.takeIf { nowMillis() >= askBangumiFrom }
            ?: return chain.proceed(copy)
        val answer = try {
            chain.withConnectTimeout(CONNECT_SECONDS, TimeUnit.SECONDS).proceed(copy.newBuilder().url(original).build())
        } catch (failure: IOException) {
            if (chain.call().isCanceled()) throw failure
            null
        }
        if (answer?.isSuccessful == true) return answer
        answer?.close()
        return chain.proceed(copy).also {
            if (answer == null && it.isSuccessful) askBangumiFrom = nowMillis() + OUT_OF_REACH_MILLIS
        }
    }

    private companion object {
        const val CONNECT_SECONDS = 5
        const val OUT_OF_REACH_MILLIS = 10 * 60_000L
    }
}
