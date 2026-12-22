package cn.anitabi.navigator.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/** True when the phone has no network at all. One that is up but blocks a service still counts as one. */
fun isPhoneOffline(context: Context): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
    return connectivity.activeNetwork == null
}

/** Calls [onNewNetwork] whenever the phone gets a network it did not have before, as long as the app lives. */
fun watchForNetwork(context: Context, onNewNetwork: () -> Unit) {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return
    val watch = NewNetworkWatch(connectivity.activeNetwork?.networkHandle, onNewNetwork)
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = watch.onAvailable(network.networkHandle)
        override fun onLost(network: Network) = watch.onLost()
    }
    try {
        connectivity.registerDefaultNetworkCallback(callback)
    } catch (_: RuntimeException) {
        // The system allows only so many of these. Opening the app again does the same work then.
    }
}

/**
 * Tells a network the phone did not have before from the one it had all along, which Android reports
 * as well as soon as somebody listens. Moving from mobile data to Wi-Fi counts as a new one: the old
 * one may have been there without getting anything through.
 */
internal class NewNetworkWatch(private var known: Long?, private val onNewNetwork: () -> Unit) {
    fun onAvailable(handle: Long) {
        if (handle == known) return
        known = handle
        onNewNetwork()
    }

    fun onLost() {
        known = null
    }
}
