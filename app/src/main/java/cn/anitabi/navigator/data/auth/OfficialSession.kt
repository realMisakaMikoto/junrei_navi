package cn.anitabi.navigator.data.auth

import android.content.Context
import cn.anitabi.navigator.data.network.ApiException
import cn.anitabi.navigator.data.network.ApiHttpClient
import cn.anitabi.navigator.data.network.UserAgentInterceptor
import cn.anitabi.navigator.data.network.backend.BackendApi
import cn.anitabi.navigator.security.DeviceCipher
import cn.anitabi.navigator.security.writeNow
import com.google.firebase.auth.FirebaseAuth
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

@Serializable
private class SessionCapability(val enabled: Boolean)

@Serializable
internal class SessionResponse(val token: String, val refresh: String, val lifetime: Long)

/** Keep the refresh credential in the Keystore-backed store. Never create a replacement on failure. */
internal class OfficialSession(
    private val load: () -> String?,
    private val save: (String) -> Boolean,
    private val issue: suspend (String?) -> SessionResponse,
    private val now: () -> Long = System::nanoTime,
) : IdTokenProvider {
    private val lock = Mutex()
    private var cached: String? = null
    private var expires = 0L

    override suspend fun idToken() = acquire(null)
    override suspend fun tokenAfter(refused: String) = acquire(refused)

    private suspend fun acquire(refused: String?): String = lock.withLock {
        cached?.takeIf { it != refused && now() < expires }?.let { return it }
        cached = null
        try {
            val started = now()
            val previous = load()
            val response = try {
                issue(previous)
            } catch (network: ApiException.Network) {
                // A broken connection may have already sent a signup. Only renew an existing
                // credential, at most once. Never replay route requests or a refused refresh.
                if (previous == null) throw network
                issue(previous)
            }
            check(response.token.isNotBlank() && response.refresh.isNotBlank() && response.lifetime in 1..3600)
            if (previous != response.refresh) check(save(response.refresh))
            expires = started + (response.lifetime - 60).coerceAtLeast(0) * 1_000_000_000L
            cached = response.token
            response.token
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (network: ApiException.Network) {
            throw network
        } catch (limited: ApiException.RateLimited) {
            throw limited
        } catch (failure: Exception) {
            throw ApiException.Unauthenticated(failure)
        }
    }
}

/** The old SDK identity is left intact. Only a network timeout can start an independent
 * anonymous route session, never an account refusal, a quota error or cancellation. */
internal class LegacyRouteAccess(
    private val sdk: IdTokenProvider,
    private val guest: IdTokenProvider,
    private val blocked: () -> Boolean,
    private val markDisabled: () -> Unit,
) : IdTokenProvider {
    private val lock = Mutex()
    private var guestActive = false

    override suspend fun idToken(): String = choose(null)
    override suspend fun tokenAfter(refused: String): String = choose(refused)

    private suspend fun choose(refused: String?): String = lock.withLock {
        if (blocked()) throw ApiException.Unauthenticated(AccountSwitchedOffException())
        if (!guestActive) {
            try {
                return@withLock if (refused == null) sdk.idToken() else
                    sdk.tokenAfter(refused) ?: throw ApiException.Unauthenticated()
            } catch (failure: ApiException.Unauthenticated) {
                val cause = failure.cause
                if (cause is AccountSwitchedOffException) {
                    markDisabled()
                    throw failure
                }
                if (cause !is SocketTimeoutException && cause?.cause !is SocketTimeoutException) throw failure
            }
            // Persist the guest's refresh credential before using it for any billable request.
            val token = guest.idToken()
            guestActive = true
            return@withLock token
        }
        if (refused == null) guest.idToken() else guest.tokenAfter(refused) ?: throw ApiException.Unauthenticated()
    }
}

/** Release builds can mount the official route API below a path prefix. Authentication always
 * goes to the fixed origin's root, never to a configured path or to a self-hosted server. */
internal fun usesOfficialOrigin(baseUrl: String): Boolean {
    val url = baseUrl.toHttpUrlOrNull() ?: return false
    val official = BackendApi.PRODUCTION_BASE_URL.toHttpUrl()
    return url.scheme == official.scheme && url.host == official.host && url.port == official.port &&
        url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null
}

internal fun officialTokenProvider(
    context: Context,
    agent: UserAgentInterceptor,
    // The separate field package has no legacy Firebase users or registered Firebase app.
    existingAccount: () -> Boolean = {
        context.packageName != "cn.anitabi.navigator.baidutest" && FirebaseAuth.getInstance().currentUser != null
    },
    sdk: () -> IdTokenProvider = { FirebaseAnonymousTokenProvider() },
    preferences: String = "official_session",
    connections: ConnectionPool = ConnectionPool(),
): IdTokenProvider {
    if (!usesOfficialOrigin(BackendApi.BASE_URL)) return sdk()
    val store = context.getSharedPreferences(preferences, Context.MODE_PRIVATE)
    val hasLegacy = !store.contains("refresh") && existingAccount()
    val cipher = DeviceCipher("junrei_official_session_v1")
    val http = ApiHttpClient(
        agent,
        clientBuilder = OkHttpClient.Builder().connectionPool(connections)
            .followRedirects(false).followSslRedirects(false).callTimeout(6, TimeUnit.SECONDS),
    )
    val endpoint = Request.Builder().url("${BackendApi.PRODUCTION_BASE_URL}/v3/auth/anonymous").build()
    val session = OfficialSession(
        load = { store.getString("refresh", null)?.let { checkNotNull(cipher.decrypt(it)) } },
        save = { store.writeNow("refresh", cipher.encrypt(it)) },
        issue = { refresh ->
            val body = buildJsonObject { if (refresh != null) put("refresh", refresh) }
            val request = endpoint.newBuilder()
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            http.execute(request, SessionResponse.serializer(), errorMapper = { status, _, _ ->
                if (status == 429) ApiException.RateLimited() else ApiException.Http(status)
            })
        },
    )
    val legacy by lazy(sdk)
    val access = if (hasLegacy) LegacyRouteAccess(
        legacy, session,
        blocked = { store.getBoolean("disabled", false) },
        markDisabled = { check(store.writeNow("disabled", true)) },
    ) else session
    return object : IdTokenProvider {
        private val choose = Mutex()
        private var useLegacy: Boolean? = null

        override suspend fun idToken() = withContext(Dispatchers.IO) {
            choose.withLock {
                if (store.getBoolean("disabled", false)) throw ApiException.Unauthenticated()
                if (useLegacy == null) {
                    // Old servers return 401 on unknown POST routes. Probe with GET first.
                    useLegacy = !hasLegacy && !store.contains("refresh") && try {
                        !http.execute(
                            endpoint, SessionCapability.serializer(),
                            errorMapper = { status, _, _ -> ApiException.Http(status) },
                        ).enabled
                    } catch (missing: ApiException.Http) {
                        if (missing.status != 404) throw missing
                        true
                    }
                }
                if (useLegacy == true) legacy.idToken() else access.idToken()
            }
        }

        override suspend fun tokenAfter(refused: String) = withContext(Dispatchers.IO) {
            choose.withLock { if (useLegacy == true) legacy.tokenAfter(refused) else access.tokenAfter(refused) }
        }
    }
}
