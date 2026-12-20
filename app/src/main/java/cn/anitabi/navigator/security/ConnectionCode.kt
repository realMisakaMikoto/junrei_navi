package cn.anitabi.navigator.security

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Where a user's own server is and the code that opens it, in the one line its setup prints:
 * `https://routes.example.com#<access code>`. The code stands behind the `#`, the part of an address
 * that a browser keeps to itself should someone open the line as a link.
 */
class ConnectionCode private constructor(val address: String, val host: String, val accessCode: String) {
    /** The line as it is stored, without what may differ between two copies of it. */
    val text: String get() = "$address#$accessCode"

    override fun toString(): String = "ConnectionCode(…)"

    companion object {
        private val ACCESS_CODE = Regex("[A-Za-z0-9_-]{32,128}")
        private const val MAX_LENGTH = 512

        /** Null for anything but an HTTPS address with nothing in it besides a path and the access code. */
        fun parse(text: String): ConnectionCode? {
            val url = text.trim().takeIf { it.length <= MAX_LENGTH }?.toHttpUrlOrNull() ?: return null
            val accessCode = url.fragment?.takeIf(ACCESS_CODE::matches) ?: return null
            if (!url.isHttps || url.query != null || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            val address = url.newBuilder().fragment(null).build().toString().trimEnd('/')
            return ConnectionCode(address, url.host, accessCode)
        }
    }
}
