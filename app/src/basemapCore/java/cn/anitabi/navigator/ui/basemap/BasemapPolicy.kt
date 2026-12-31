package cn.anitabi.navigator.ui.basemap

/** Rendering only. These values have no relationship to a journey's routing provider. */
internal enum class Engine { GLOBAL, MAINLAND }
internal enum class Scene { SAMPLE, DISCOVERY, WALK_PREVIEW, WALK_FOLLOW, CYCLE, DRIVE, TRANSIT, PICK_EMPTY }
internal enum class Coverage { INSIDE, MIXED, EXCLUDED, SPECIAL, UNKNOWN }

/** Eligibility of the actual source chosen by MapLibreRuntime, independent of the camera country.
 * These are reviewed distribution rights, never inferred from GPS, locale, SIM, or a working token.
 */
internal data class GlobalRights(
    val mapboxForAudience: Boolean = false,
    val openFreeMapForAudience: Boolean = false,
    val downloadedMaps: Boolean = false,
) {
    fun permits(hasToken: Boolean, hasMaps: Boolean, online: Boolean): Boolean = when {
        hasMaps && !online -> downloadedMaps
        !online -> false
        hasMaps -> downloadedMaps && openFreeMapForAudience
        hasToken -> mapboxForAudience
        else -> openFreeMapForAudience
    }
}

/** A fresh decision starts with all permissions closed. A simulation supplies its own test grants. */
internal data class Access(
    val enabled: Boolean = false,
    val scenes: Set<Scene> = emptySet(),
    val globalAllowed: Boolean = false,
    val online: Boolean = false,
    val hasMaps: Boolean = false,
    val consent: Boolean? = null,
    val channelAllowed: Boolean = false,
    val keyBound: Boolean = false,
    val sdkAvailable: Boolean = false,
    val requestsBounded: Boolean = false,
    val specialGlobalAllowed: Boolean = false,
    val concurrentViewsAllowed: Boolean = false,
    val revision: Long = 0,
)

internal data class Interaction(
    val touching: Boolean = false,
    val animating: Boolean = false,
    val cardMoving: Boolean = false,
    val forceGlobal: Boolean = false,
    /** Only while following the same leg. Leave false on entry, leg change and return from overview. */
    val sameFollowLeg: Boolean = false,
    /** Only a preference within an already eligible area, never evidence of territory or consent. */
    val baiduRoute: Boolean = false,
) {
    val busy get() = touching || animating || cardMoving
}

internal enum class Reason {
    DISABLED, OFFLINE_MAP, OFFLINE, UNSUPPORTED, CONSENT, CHANNEL, KEY, SDK, COST, AREA, SPECIAL,
    COMMAND, FOLLOW, WIDE, STREET, HOLD, LOADING, TIMEOUT, FAILED, ALIGNMENT, BACKGROUND, CLOSED,
}

internal data class Decision(val target: Engine?, val stopCurrent: Boolean, val reason: Reason)

internal object BasemapPolicy {
    fun decide(
        scene: Scene, access: Access, coverage: Coverage, current: Engine?, zoom: Double,
        interaction: Interaction = Interaction(),
    ): Decision {
        val special = coverage == Coverage.SPECIAL
        val global = Engine.GLOBAL.takeIf {
            access.globalAllowed && (access.online || access.hasMaps) && (!special || access.specialGlobalAllowed)
        }
        fun fallback(reason: Reason) = Decision(global, current != null && current != global, reason)
        when {
            !access.enabled -> return fallback(Reason.DISABLED)
            access.hasMaps -> return fallback(Reason.OFFLINE_MAP)
            !access.online -> return fallback(Reason.OFFLINE)
            scene == Scene.PICK_EMPTY || scene !in access.scenes -> return fallback(Reason.UNSUPPORTED)
            access.consent != true -> return fallback(Reason.CONSENT)
            !access.channelAllowed -> return fallback(Reason.CHANNEL)
            !access.keyBound -> return fallback(Reason.KEY)
            !access.sdkAvailable -> return fallback(Reason.SDK)
            !access.requestsBounded -> return fallback(Reason.COST)
            special -> return fallback(Reason.SPECIAL)
            coverage != Coverage.INSIDE || !zoom.isFinite() -> return fallback(Reason.AREA)
            interaction.forceGlobal -> return fallback(Reason.COMMAND)
        }
        val following = when (scene) {
            Scene.WALK_FOLLOW, Scene.CYCLE, Scene.DRIVE, Scene.TRANSIT -> true
            else -> false
        }
        val locked = following && interaction.sameFollowLeg && current != null
        val reason = when {
            interaction.baiduRoute && scene in routeScenes && zoom > 11.0 -> Reason.STREET
            locked -> Reason.FOLLOW
            zoom >= 13.0 -> Reason.STREET
            zoom <= 11.0 -> Reason.WIDE
            else -> Reason.HOLD
        }
        val target = when (reason) {
            Reason.STREET -> Engine.MAINLAND
            Reason.WIDE -> global
            else -> current?.takeIf { it == Engine.MAINLAND } ?: global
        }
        // Crossing a scale threshold alone never invalidates the old, still permitted map.
        return Decision(target, current != null && (target == null || current == Engine.GLOBAL && global == null), reason)
    }

    private val routeScenes = setOf(Scene.WALK_PREVIEW, Scene.WALK_FOLLOW, Scene.CYCLE, Scene.DRIVE, Scene.TRANSIT)
}
