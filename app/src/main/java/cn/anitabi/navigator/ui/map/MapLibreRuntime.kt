package cn.anitabi.navigator.ui.map

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import cn.anitabi.navigator.BuildConfig
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * One MapLibre setup per process: the shared HTTP client, with the in-process tile server in front
 * of it, and the app's styles with the Mapbox public token filled in.
 */
internal object MapLibreRuntime {
    private const val TOKEN_PLACEHOLDER = "{{MAPBOX_TOKEN}}"
    private const val OPENGL_ES_3 = 0x00030000
    private const val LOG_TAG = "MapLibreRuntime"
    private val styles = ConcurrentHashMap<Boolean, String>()

    @Volatile private var ready = false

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
            HttpRequestUtil.setOkHttpClient(
                OkHttpClient.Builder().addInterceptor(LocalTileServer.interceptor)
                    .addInterceptor(keepRequestingTiles(context)).build(),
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

    /** The style JSON for the theme; a blank token leaves the base map empty but the app usable. */
    fun styleJson(context: Context, dark: Boolean): String = styles.getOrPut(dark) {
        val asset = if (dark) "map/style-dark.json" else "map/style-light.json"
        context.applicationContext.assets.open(asset).bufferedReader().use { it.readText() }
            .replace(TOKEN_PLACEHOLDER, BuildConfig.MAPBOX_PUBLIC_TOKEN)
    }

    val hasMapboxToken: Boolean get() = BuildConfig.MAPBOX_PUBLIC_TOKEN.isNotBlank()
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
