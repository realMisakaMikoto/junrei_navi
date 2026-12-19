package cn.anitabi.navigator.ui.map

import android.net.ConnectivityManager
import android.net.Network
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Keeps map requests waiting while the phone is offline instead of letting them fail. MapLibre
 * drops a tile whose request failed and does not ask again, so the place would stay blank after
 * the network is back. MapLibre ends the requests of tiles that leave the screen, so only a few wait.
 */
internal class NetworkHold(isOnline: Boolean) : ConnectivityManager.NetworkCallback(), Interceptor {
    private val lock = ReentrantLock()
    private val networkBack = lock.newCondition()
    private var online = isOnline

    override fun onAvailable(network: Network) = setOnline(true)

    override fun onLost(network: Network) = setOnline(false)

    fun setOnline(isOnline: Boolean) = lock.withLock {
        online = isOnline
        if (isOnline) networkBack.signalAll()
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        lock.withLock {
            // A cancelled call goes on at once and ends in OkHttp.
            while (!online && !chain.call().isCanceled()) {
                networkBack.await(CANCEL_CHECK_MILLIS, TimeUnit.MILLISECONDS)
            }
        }
        return chain.proceed(chain.request())
    }

    private companion object {
        const val CANCEL_CHECK_MILLIS = 200L
    }
}
