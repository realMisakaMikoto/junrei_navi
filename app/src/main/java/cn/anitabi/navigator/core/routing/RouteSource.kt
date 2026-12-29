package cn.anitabi.navigator.core.routing

/** Who is asked for overseas routes. The user picks one; none of them ever stands in for another. */
enum class RouteSource {
    /** The project's server. Its allowance is shared by everyone who uses the app. */
    OFFICIAL,

    /** Google and Transitous themselves, with the user's own keys. */
    OWN_KEYS,

    /** A server the user, or someone they know, runs from `backend/own`. */
    OWN_SERVER,
}
