package cn.anitabi.navigator.data.network.baidu

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.baidu.mapapi.CoordType
import com.baidu.mapapi.OpenLogUtil
import com.baidu.mapapi.RequestAuthResultListener
import com.baidu.mapapi.SDKInitializer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** The only production entry to global Search/Map SDK state. Never change CRS when switching views. */
internal class AndroidBaiduInitializer(private val context: Context) : BaiduInitializer {
    private var configured = false

    override suspend fun authenticate(): Int? {
        if (!configured) {
            SDKInitializer.setAgreePrivacy(context, true)
            SDKInitializer.setDebugMode(false)
            OpenLogUtil.setMapLogEnable(false)
            OpenLogUtil.setNativeLogAnalysisEnable(false)
        }
        val auth = CompletableDeferred<Int>()
        val main = Handler(Looper.getMainLooper())
        val listener = RequestAuthResultListener { code, _ ->
            // Remove the listener only after the SDK finishes iterating its live listener set.
            if (code != RequestAuthResultListener.STATUS_AUTH_RESULT_NULL) main.post { auth.complete(code) }
        }
        SDKInitializer.addAuthResultListener(listener)
        try {
            if (!SDKInitializer.isInitialized()) SDKInitializer.initialize(context)
            if (!configured) {
                SDKInitializer.setHttpsEnable(true)
                SDKInitializer.setCoordType(CoordType.BD09LL)
                configured = true
            }
            return withTimeoutOrNull(6_000L) { auth.await() }
        } finally {
            auth.cancel()
            SDKInitializer.removeAuthResultListener(listener)
        }
    }

    override fun revoke() {
        configured = false
        runCatching { SDKInitializer.setAgreePrivacy(context, false) }
    }
}
