package cn.anitabi.navigator.navigation

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.core.routing.RouteSource
import cn.anitabi.navigator.data.network.backend.BackendCoordinate
import cn.anitabi.navigator.data.network.backend.TransitLiveApi
import cn.anitabi.navigator.data.network.backend.TransitLiveRequest
import kotlin.math.ceil
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** The bus somebody waits for. Planned again for another time it is still the same one. */
internal data class LiveBusKey(val provider: MapProvider, val request: TransitLiveRequest)

/** When the bus of [legKey] comes. Only ever kept in memory. */
internal data class LiveBusArrivalUi(
    val legKey: LiveBusKey,
    val etaSeconds: Long,
    /** By the clock that runs since the phone was started, which nobody can set. */
    val receivedAtElapsedRealtime: Long,
    /** When the prediction was observed, in UTC. */
    val observedAt: String?,
    val stopsAway: Int? = null,
) {
    fun ageMillis(elapsedRealtime: Long): Long = (elapsedRealtime - receivedAtElapsedRealtime).coerceAtLeast(0)

    fun secondsLeft(elapsedRealtime: Long): Long =
        (etaSeconds - ageMillis(elapsedRealtime) / MILLIS_PER_SECOND).coerceAtLeast(0)
}

/** Null once the bus is as good as there; a minute that has begun counts as a whole one. */
internal fun minutesUntilBus(secondsLeft: Long): Int? =
    if (secondsLeft <= ALMOST_THERE_SECONDS) null else ceil(secondsLeft / SECONDS_PER_MINUTE).toInt()

/** What to ask about this bus. Null where nobody could find it: it is not from a Chinese map, or a name is missing. */
internal fun TourLeg.liveBusKey(): LiveBusKey? {
    val ride = transit?.takeIf { provider.supportsBusArrivals } ?: return null
    return LiveBusKey(
        provider = provider,
        request = TransitLiveRequest(
            lineName = ride.line.asName() ?: return null,
            direction = ride.direction.asName(),
            departureStop = ride.departureStop.asName() ?: return null,
            arrivalStop = ride.arrivalStop.asName() ?: return null,
            boarding = from.toCoordinate(),
            alighting = to.toCoordinate(),
            stopCount = ride.stopCount?.takeIf { it > 0 },
        ),
    )
}

/**
 * Asks every half a minute when the bus comes that the user waits for, while the screen that shows
 * it is open. [buses] has the bus, or null while there is none to wait for.
 */
internal class BusArrivalTracker(
    scope: CoroutineScope,
    private val api: TransitLiveApi,
    buses: Flow<LiveBusKey?>,
    private val elapsedRealtime: () -> Long,
    source: Flow<RouteSource> = flowOf(RouteSource.OFFICIAL),
    private val jitterMillis: () -> Long = { Random.nextLong(MAX_JITTER_MILLIS + 1) },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val isVisible = MutableStateFlow(false)
    private val latest = MutableStateFlow<LiveBusArrivalUi?>(null)
    val arrival: StateFlow<LiveBusArrivalUi?> = latest.asStateFlow()

    init {
        scope.launch {
            combine(isVisible, source) { visible, selected -> visible && selected == RouteSource.OFFICIAL }
                .distinctUntilChanged().collectLatest { active ->
                    if (active) buses.distinctUntilChanged().collectLatest { bus ->
                        if (bus != null) follow(bus)
                    }
                }
        }
    }

    fun setVisible(visible: Boolean) {
        isVisible.value = visible
        if (!visible) latest.value = null
    }

    private suspend fun follow(bus: LiveBusKey): Unit = coroutineScope {
        try {
            launch { forgetWhatIsOld() }
            while (isVisible.value) {
                val started = elapsedRealtime()
                ask(bus)
                val interval = POLL_MILLIS + jitterMillis()
                sleep((interval - (elapsedRealtime() - started)).coerceAtLeast(0))
            }
        } finally {
            latest.value = null
        }
    }

    /** An old answer bridges a request that failed, but not for long. */
    private suspend fun forgetWhatIsOld(): Unit = latest.collectLatest { known ->
        if (known == null) return@collectLatest
        sleep((USABLE_MILLIS - known.ageMillis(elapsedRealtime())).coerceAtLeast(0))
        latest.compareAndSet(known, null)
    }

    private suspend fun ask(bus: LiveBusKey) {
        try {
            val answer = api.arrival(bus.request)
            currentCoroutineContext().ensureActive()
            if (!isVisible.value) return
            // A cached answer is still the same observation. Don't extend its lifetime.
            if (answer.etaSeconds != null && answer.observedAt != null && answer.observedAt == latest.value?.observedAt) return
            latest.value = answer.etaSeconds?.takeIf { it >= 0 }?.let { eta ->
                if (answer.ageMillis !in 0 until USABLE_MILLIS) return@let null
                LiveBusArrivalUi(
                    bus, eta, elapsedRealtime() - answer.ageMillis, answer.observedAt, answer.stopsAway?.takeIf { it >= 0 },
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Nothing on the trip depends on it: what is known stays until it is too old.
        }
    }

    private companion object {
        const val POLL_MILLIS = 30_000L
        const val MAX_JITTER_MILLIS = 3_000L
        const val USABLE_MILLIS = 45_000L
    }
}

private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60.0
private const val ALMOST_THERE_SECONDS = 30L

/** Bound the size of a stop or line name submitted to the source. */
private const val MAX_NAME_LENGTH = 80
internal val MapProvider.supportsBusArrivals: Boolean
    get() = this == MapProvider.AMAP || this == MapProvider.BAIDU

private fun String?.asName(): String? = this?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME_LENGTH }

private fun GeoPoint.toCoordinate() = BackendCoordinate(latitude, longitude)
