package cn.anitabi.navigator.ui.map

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import cn.anitabi.navigator.BuildConfig
import cn.anitabi.navigator.data.offline.offlineLibrary
import cn.anitabi.navigator.security.ApiKey
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * One MapLibre setup per process: the shared HTTP client, with the in-process tile server in front
 * of it, and the app's styles. The Mapbox token joins each request on its way out: the user's own, or
 * else the public one this app was built with.
 */
internal object MapLibreRuntime {
    private const val TOKEN_QUERY = "?access_token={{MAPBOX_TOKEN}}"
    private const val OPENGL_ES_3 = 0x00030000
    private const val LOG_TAG = "MapLibreRuntime"
    private val styles = ConcurrentHashMap<Boolean, String>()

    @Volatile private var ready = false

    private val builtInToken: ApiKey? = BuildConfig.MAPBOX_PUBLIC_TOKEN.takeIf(String::isNotBlank)?.let(::ApiKey)

    /** The token the maps on screen use; null in a build without one while the user has none either. */
    @Volatile private var mapboxToken: ApiKey? = builtInToken

    /**
     * MapLibre's renderer needs OpenGL ES 3.0 and kills the process without it: the crash is in
     * native code, so it cannot be caught once a map view exists.
     */
    fun isRendererSupported(context: Context): Boolean =
        context.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion >= OPENGL_ES_3

    fun ensure(context: Context) {
        if (ready) return
        synchronized(this) {
            if (ready) return
            MapLibre.getInstance(context.applicationContext)
            // It would write down the address of every request it drops, and so where the user looked.
            HttpRequestUtil.setLogEnabled(false)
            HttpRequestUtil.setOkHttpClient(
                mapHttpClient(
                    LocalTileServer.interceptor,
                    context.offlineLibrary.maps.interceptor,
                    MapboxTokenInterceptor { mapboxToken },
                    keepRequestingTiles(context),
                ),
            )
            ready = true
        }
    }

    /**
     * MapLibre asks for no tiles while the phone is offline, not even for those [LocalTileServer]
     * makes without a network, and the app's own dots would be missing then. So it is told there
     * always is a connection, and the returned [NetworkHold] keeps the other requests waiting.
     */
    private fun keepRequestingTiles(context: Context): NetworkHold {
        MapLibre.setConnected(true)
        val connectivity = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        val hold = NetworkHold(isOnline = connectivity.activeNetwork != null)
        runCatching { connectivity.registerDefaultNetworkCallback(hold) }.onFailure {
            Log.w(LOG_TAG, "NETWORK_CALLBACK failed (${it.javaClass.name})")
            hold.setOnline(true)
        }
        return hold
    }

    fun snapshotStyle(context: Context, dark: Boolean): String = styleJson(context, dark, mapboxToken, systemText = false)

    /** Downloaded maps and builds without a token use the OpenMapTiles style, including in the floating window. */
    fun styleJson(context: Context, dark: Boolean, ownToken: ApiKey?, systemText: Boolean = true): String {
        val token = ownToken ?: builtInToken
        mapboxToken = token
        if (token == null || context.offlineLibrary.hasMaps()) return streetStyle(dark, systemText)
        val style = styles.getOrPut(dark) {
            val asset = if (dark) "map/style-dark.json" else "map/style-light.json"
            context.applicationContext.assets.open(asset).bufferedReader().use { it.readText() }
        }
        return style.replace(TOKEN_QUERY, "")
    }
}

/** What MapLibre's own client allows. */
private const val REQUESTS_PER_HOST = 20

/**
 * The client for everything a map asks for. What is not made in the app comes from one host, of which
 * OkHttp by itself asks five things at a time: the tiles and letters of one view would wait for each
 * other in several rounds, each as long as the way to Mapbox and back.
 */
internal fun mapHttpClient(vararg interceptors: Interceptor): OkHttpClient {
    val builder = OkHttpClient.Builder().dispatcher(Dispatcher().apply { maxRequestsPerHost = REQUESTS_PER_HOST })
    interceptors.forEach(builder::addInterceptor)
    return builder.build()
}

/**
 * Adds the Mapbox token to what is asked of Mapbox, and only there: MapLibre logs the
 * addresses it was given and keeps them as plain text in its cache, so the styles hold no token.
 *
 * Without a token nothing is sent that Mapbox would only refuse. The answer is then "nothing here"
 * and not an error, because MapLibre holds back every layer of a tile, the app's own included,
 * until its letters have arrived. The same goes for a token that Mapbox refuses.
 */
internal class MapboxTokenInterceptor(private val token: () -> ApiKey?) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host != MAPBOX_HOST || !request.isHttps) return chain.proceed(request)
        val key = token()?.takeUnless { NO_TOKEN in request.url.queryParameterNames } ?: return nothingFor(request)
        val signed = request.url.newBuilder().setQueryParameter(TOKEN_PARAMETER, key.value).build()
        val answer = chain.proceed(request.newBuilder().url(signed).build())
        if (answer.code in REFUSED) {
            answer.close()
            return nothingFor(request)
        }
        // MapLibre gets back the request it made, not the one with the token.
        return answer.newBuilder().request(request).build()
    }

    private fun nothingFor(request: Request): Response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(HTTP_NO_CONTENT).message("No usable token")
        .header("Cache-Control", "no-store")
        .body(ByteArray(0).toResponseBody())
        .build()

    companion object {
        /** Marks the addresses of a style made without a token, so that no cached map answers for them. */
        const val NO_TOKEN = "no-token"
        private const val MAPBOX_HOST = "api.mapbox.com"
        private const val TOKEN_PARAMETER = "access_token"
        private const val HTTP_NO_CONTENT = 204
        private val REFUSED = setOf(401, 403)
    }
}

/**
 * Serves vector tiles that the app makes itself, such as discovery dots, to MapLibre without a
 * network: tile URLs use a reserved `.invalid` host that only this interceptor answers.
 */
internal object LocalTileServer {
    const val HOST = "tiles.anitabi.invalid"

    /** Makes one tile. `null` means the tile is empty; a [RuntimeException] means try again later. */
    fun interface TileSource {
        fun tile(x: Int, y: Int, zoom: Int): ByteArray?
    }

    private class Entry(val source: TileSource, val onTile: () -> Unit)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val counter = AtomicLong()
    private val vectorTile = "application/x-protobuf".toMediaType()

    fun register(source: TileSource, onTile: () -> Unit = {}): String {
        val id = "layer${counter.incrementAndGet()}"
        entries[id] = Entry(source, onTile)
        return id
    }

    fun unregister(id: String) {
        entries.remove(id)
    }

    fun urlTemplate(id: String): String = "https://$HOST/$id/{z}/{x}/{y}.pbf"

    val interceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.url.host != HOST) return@Interceptor chain.proceed(request)
        val segments = request.url.pathSegments
        val entry = segments.getOrNull(0)?.let(entries::get)
        val zoom = segments.getOrNull(1)?.toIntOrNull()
        val x = segments.getOrNull(2)?.toIntOrNull()
        val y = segments.getOrNull(3)?.removeSuffix(".pbf")?.toIntOrNull()
        val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .header("Cache-Control", "no-store")
        if (entry == null || zoom == null || x == null || y == null) {
            return@Interceptor response.code(404).message("Not Found").body(ByteArray(0).toResponseBody()).build()
        }
        entry.onTile()
        val bytes = try {
            entry.source.tile(x, y, zoom)
        } catch (_: RuntimeException) {
            return@Interceptor response.code(503).message("Retry").body(ByteArray(0).toResponseBody()).build()
        }
        if (bytes == null) {
            response.code(404).message("Empty").body(ByteArray(0).toResponseBody()).build()
        } else {
            response.code(200).message("OK").body(bytes.toResponseBody(vectorTile)).build()
        }
    }
}
