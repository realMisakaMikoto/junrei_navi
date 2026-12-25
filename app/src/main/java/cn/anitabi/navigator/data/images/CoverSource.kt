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
 * reached at all, the copy goes first for a while, and Bangumi is asked for what that does not give.
 */
internal class CoverSource(private val nowMillis: () -> Long) : Interceptor {
    @Volatile private var askBangumiFrom = Long.MIN_VALUE

    override fun intercept(chain: Interceptor.Chain): Response {
        val copy = chain.request()
        val original = AnitabiImageReference.originalOf(copy.url)?.let { copy.newBuilder().url(it).build() }
            ?: return chain.proceed(copy)
        if (nowMillis() < askBangumiFrom) {
            return chain.answerOrNull { proceed(copy).arrivedWhole() }?.takeIfGiven()
                ?: chain.askBangumi(original).also { if (it.isSuccessful) askBangumiFrom = Long.MIN_VALUE }
        }
        val askedAt = nowMillis()
        // Whoever has waited for long in vain has done so for the next cover as well, also when they scroll on.
        val answer = chain.answerOrNull(onFailure = { if (nowMillis() - askedAt >= LONG_WAIT_MILLIS) letTheCopyGoFirst() }) {
            askBangumi(original)
        }
        return answer?.takeIfGiven() ?: chain.proceed(copy).also { if (answer == null && it.isSuccessful) letTheCopyGoFirst() }
    }

    /** Null when the one asked by [ask] was out of reach. Whoever scrolls on ends the call, and then nobody else is asked. */
    private inline fun Interceptor.Chain.answerOrNull(onFailure: () -> Unit = {}, ask: Interceptor.Chain.() -> Response): Response? =
        try {
            ask()
        } catch (failure: IOException) {
            onFailure()
            if (call().isCanceled()) throw failure
            null
        }

    private fun Interceptor.Chain.askBangumi(original: Request): Response =
        withConnectTimeout(SILENCE_SECONDS, TimeUnit.SECONDS).withReadTimeout(SILENCE_SECONDS, TimeUnit.SECONDS).proceed(original).arrivedWhole()

    /** Waits for the picture itself, so that one that breaks off on the way can still come from the other one. */
    private fun Response.arrivedWhole(): Response = apply {
        try {
            if (isSuccessful) body.source().request(WHOLE_COVER_BYTES)
        } catch (failure: IOException) {
            close()
            throw failure
        }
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
