package cn.anitabi.navigator.data.images

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/**
 * Takes the covers that Anitabi's index names on its copy of Bangumi's pictures from Bangumi itself.
 * What that copy may hand out in a day is shared by everybody who visits Anitabi, and in the afternoon
 * it can be used up. So it is only asked for what Bangumi does not give. Where Bangumi can not be
 * reached at all, the copy goes first for a while.
 */
internal class CoverSource(private val nowMillis: () -> Long) : Interceptor {
    @Volatile private var askBangumiFrom = Long.MIN_VALUE

    override fun intercept(chain: Interceptor.Chain): Response {
        val copy = chain.request()
        val original = AnitabiImageReference.originalOf(copy.url)?.let { copy.newBuilder().url(it).build() }
            ?: return chain.proceed(copy)
        if (nowMillis() < askBangumiFrom) {
            return chain.proceed(copy).takeIfGiven()
                ?: chain.askBangumi(original).also { if (it.isSuccessful) askBangumiFrom = Long.MIN_VALUE }
        }
        val answer = answerOfBangumi(chain, original)
        return answer?.takeIfGiven() ?: chain.proceed(copy).also { if (answer == null && it.isSuccessful) letTheCopyGoFirst() }
    }

    /** Null when Bangumi was out of reach. Whoever scrolls on ends the call; if it had waited for long by then, the next cover need not. */
    private fun answerOfBangumi(chain: Interceptor.Chain, original: Request): Response? {
        val askedAt = nowMillis()
        return try {
            chain.askBangumi(original)
        } catch (failure: IOException) {
            if (!chain.call().isCanceled()) return null
            if (nowMillis() - askedAt >= LONG_WAIT_MILLIS) letTheCopyGoFirst()
            throw failure
        }
    }

    /** The picture has arrived with the answer, so one that breaks off on the way can still come from the copy. */
    private fun Interceptor.Chain.askBangumi(original: Request): Response {
        val answer = withConnectTimeout(SILENCE_SECONDS, TimeUnit.SECONDS).withReadTimeout(SILENCE_SECONDS, TimeUnit.SECONDS).proceed(original)
        try {
            if (answer.isSuccessful) answer.body.source().request(WHOLE_COVER_BYTES)
        } catch (failure: IOException) {
            answer.close()
            throw failure
        }
        return answer
    }

    private fun Response.takeIfGiven(): Response? = if (isSuccessful) this else null.also { close() }

    private fun letTheCopyGoFirst() {
        askBangumiFrom = nowMillis() + OUT_OF_REACH_MILLIS
    }

    private companion object {
        const val SILENCE_SECONDS = 5
        const val LONG_WAIT_MILLIS = 3_000L
        const val OUT_OF_REACH_MILLIS = 10 * 60_000L

        /** More than any cover has. What is larger comes in as it is read. */
        const val WHOLE_COVER_BYTES = 4L * 1024 * 1024
    }
}
