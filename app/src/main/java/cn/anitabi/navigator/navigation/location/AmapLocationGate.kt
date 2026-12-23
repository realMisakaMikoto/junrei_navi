package cn.anitabi.navigator.navigation.location

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.TerritoryRegion
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the user's answer about AMap location is kept. Null means they were never asked. */
interface AmapLocationConsentStore {
    fun amapLocationConsent(): Boolean?

    /** False when the phone could not keep it. A yes does not count then; a no does, until the app ends. */
    fun setAmapLocationConsent(agreed: Boolean): Boolean
}

/** What is known when deciding whether AMap location may run. */
internal data class AmapGateInput(
    val keyConfigured: Boolean,
    val hasLocationPermission: Boolean,
    val consent: Boolean?,
    /** The region of the current position; null when there is no position or it is in no known region. */
    val region: TerritoryRegion?,
    val networkCountryIso: String?,
)

internal enum class AmapGateDecision { RUN, ASK, OFF }

/**
 * AMap location runs only in mainland China, on a build that carries its key, and after the user
 * agreed. Before the first position the mobile network's country stands in for the place.
 */
internal fun decideAmapLocation(input: AmapGateInput): AmapGateDecision {
    if (!input.keyConfigured || !input.hasLocationPermission) return AmapGateDecision.OFF
    val byNetwork = input.networkCountryIso.equals(MAINLAND_CHINA_ISO, ignoreCase = true)
    val inMainland = when {
        input.region != null -> input.region == TerritoryRegion.MAINLAND_CHINA
        // A position outside every known region, or region data that could not be read.
        else -> byNetwork
    }
    return when {
        !inMainland -> AmapGateDecision.OFF
        input.consent == null -> AmapGateDecision.ASK
        input.consent -> AmapGateDecision.RUN
        else -> AmapGateDecision.OFF
    }
}

private const val MAINLAND_CHINA_ISO = "cn"

/**
 * Keeps AMap location switched on or off as the user moves and answers. [consentNeeded] is true
 * while the user is in mainland China and was never asked; the screen then asks once.
 */
internal class AmapLocationController(
    private val tracker: LiveLocationTracker,
    private val store: AmapLocationConsentStore,
    private val keyConfigured: Boolean,
    private val classify: (GeoPoint) -> TerritoryRegion?,
    private val networkCountryIso: () -> String?,
    private val hasLocationPermission: () -> Boolean,
    private val onWithdrawn: () -> Unit,
    scope: CoroutineScope,
    private val classifyDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val mutableConsentNeeded = MutableStateFlow(false)
    val consentNeeded: StateFlow<Boolean> = mutableConsentNeeded.asStateFlow()

    /** Whether this build can use AMap location at all; the settings switch is hidden otherwise. */
    val available: Boolean get() = keyConfigured

    /** What was decided last; [AmapGateDecision.OFF] while nothing watches the position. */
    var lastDecision = AmapGateDecision.OFF
        private set

    /** An answer the phone could not keep. It counts until the app ends, and the next start asks again. */
    private var unkeptAnswer: Boolean? = null

    init {
        if (keyConfigured) scope.launch {
            tracker.running.collectLatest { running ->
                if (!running) {
                    apply(AmapGateDecision.OFF)
                    return@collectLatest
                }
                while (true) {
                    val hasFix = evaluate()
                    delay(if (hasFix) SETTLED_CHECK_MILLIS else FIRST_FIX_CHECK_MILLIS)
                }
            }
        }
    }

    fun consent(): Boolean? = unkeptAnswer ?: store.amapLocationConsent()

    /** The user's answer to the one-time question. */
    fun answer(agreed: Boolean) {
        unkeptAnswer = agreed.takeUnless { store.setAmapLocationConsent(agreed) }
        follow(agreed)
    }

    /** The switch in the settings. False when the phone could not keep it: a yes does not count then, a no does. */
    fun change(agreed: Boolean): Boolean {
        val isKept = store.setAmapLocationConsent(agreed)
        if (agreed && !isKept) return false
        unkeptAnswer = agreed.takeUnless { isKept }
        follow(agreed)
        return isKept
    }

    private fun follow(agreed: Boolean) {
        if (!agreed) {
            apply(AmapGateDecision.OFF)
            onWithdrawn()
        } else if (lastDecision == AmapGateDecision.ASK) {
            apply(AmapGateDecision.RUN)
        }
    }

    /** Returns whether there was a position to place the user by. */
    private suspend fun evaluate(): Boolean {
        val fix = tracker.fixes.value
        val region = fix?.let { withContext(classifyDispatcher) { classify(it.coordinate) } }
        apply(decideAmapLocation(AmapGateInput(
            keyConfigured = keyConfigured,
            hasLocationPermission = hasLocationPermission(),
            consent = consent(),
            region = region,
            networkCountryIso = networkCountryIso(),
        )))
        return fix != null
    }

    private fun apply(decision: AmapGateDecision) {
        lastDecision = decision
        mutableConsentNeeded.value = decision == AmapGateDecision.ASK
        tracker.setOptionalEnabled(decision == AmapGateDecision.RUN)
    }

    private companion object {
        /** Until there is a position the place is a guess, so it is looked at again soon. */
        const val FIRST_FIX_CHECK_MILLIS = 2_000L

        /** Nobody crosses a border within a minute. */
        const val SETTLED_CHECK_MILLIS = 60_000L
    }
}
