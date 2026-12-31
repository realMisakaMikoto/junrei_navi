package cn.anitabi.navigator.update

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.BufferedSource

/** What GitHub said about the latest release. */
internal sealed interface ReleaseCheck {
    /** The same answer as last time, under the ETag the app sent. */
    data object Unchanged : ReleaseCheck

    /** [release] is null when there is no release, or none this app may install. */
    data class Latest(val release: AppRelease?, val etag: String?) : ReleaseCheck
}

internal fun interface ReleaseSource {
    /** Throws [IOException] when GitHub cannot be reached or answers with an error. */
    suspend fun latest(etag: String?): ReleaseCheck
}

/**
 * Asks GitHub's REST API for the latest release. An unchanged release comes back as 304 under the
 * stored ETag, which GitHub does not count against the hourly limit for unauthenticated clients.
 */
internal class GitHubReleaseSource(
    private val client: OkHttpClient,
    private val url: String = ReleaseRules.LATEST_URL,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : ReleaseSource {
    override suspend fun latest(etag: String?): ReleaseCheck {
        val request = Request.Builder().url(url)
            .apply {
                if (url.startsWith(ReleaseRules.MIRROR)) {
                    header("Accept", "application/json")
                } else {
                    header("Accept", "application/vnd.github+json")
                    header("X-GitHub-Api-Version", API_VERSION)
                }
            }
            .apply { if (etag != null) header("If-None-Match", etag) }
            .build()
        return client.newCall(request).await().use { response ->
            when (response.code) {
                HTTP_NOT_MODIFIED -> if (etag != null) ReleaseCheck.Unchanged else throw IOException("Unrequested 304")
                HTTP_OK -> withContext(Dispatchers.IO) {
                    val body = response.body.source().readUtf8AtMost(MAX_BODY_BYTES)
                    val release = json.decodeFromString(GitHubRelease.serializer(), body).toAppRelease()
                    ReleaseCheck.Latest(release, response.header("ETag"))
                }
                HTTP_NOT_FOUND -> ReleaseCheck.Latest(release = null, etag = null)
                else -> throw IOException("GitHub answered ${response.code}")
            }
        }
    }

    private companion object {
        const val API_VERSION = "2022-11-28"
        const val MAX_BODY_BYTES = 1L shl 20
        const val HTTP_OK = 200
        const val HTTP_NOT_MODIFIED = 304
        const val HTTP_NOT_FOUND = 404
    }
}

/** Reads the whole source as UTF-8, refusing anything longer than [limit] bytes. */
internal fun BufferedSource.readUtf8AtMost(limit: Long): String {
    if (request(limit + 1)) throw IOException("Response longer than $limit bytes")
    return readUtf8()
}

/** Runs the call without blocking the caller; cancelling the coroutine cancels the call. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWith(Result.failure(e))
        }

        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, unused, _ -> unused.close() }
        }
    })
}

internal class ReleaseConflict : IOException("Conflicting release metadata")

/** Each endpoint has its own ETag. Never pair a 304 from one with the other's digest. */
internal class CachedSource(private val source: ReleaseSource, private val store: UpdateStore) {
    suspend fun read(): AppRelease? {
        val cached = store.latest()
        return try {
            when (val result = source.latest(cached?.second)) {
                ReleaseCheck.Unchanged -> cached?.first
                is ReleaseCheck.Latest -> result.release?.also { store.saveLatest(it, result.etag) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

internal class DualSource(private val github: CachedSource, private val mirror: CachedSource) : ReleaseSource {
    override suspend fun latest(etag: String?): ReleaseCheck = coroutineScope {
        val first = async { github.read() }
        val second = mirror.read()
        val releases = listOfNotNull(first.await(), second)
        if (releases.size == 2 && releases[0].version == releases[1].version && releases[0] != releases[1]) {
            throw ReleaseConflict()
        }
        ReleaseCheck.Latest(releases.maxByOrNull { it.version } ?: throw IOException("No valid release"), null)
    }
}
