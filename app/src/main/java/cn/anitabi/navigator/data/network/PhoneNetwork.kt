package cn.anitabi.navigator.data.network

import android.content.Context
import android.net.ConnectivityManager

/** True when the phone has no network at all. One that is up but blocks a service still counts as one. */
fun isPhoneOffline(context: Context): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
    return connectivity.activeNetwork == null
}
