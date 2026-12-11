package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraCommand
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.WorldPoint
import cn.anitabi.navigator.ui.discovery.map.toGeo
import cn.anitabi.navigator.ui.discovery.map.toWorld

/** How far a switch has got. The leaving map is on screen only while [DEPARTING]. */
internal enum class HandoffStage { DEPARTING, COVERING, REVEALING }

/** Where a command takes the map, in stored WGS84, and the zoom it ends at. */
internal data class HandoffDestination(val coordinate: GeoPoint, val zoom: Float)

/**
 * One animated switch between AMap and Google. The leaving map flies out and captures itself;
 * the arriving map opens at the same place under that capture, which fades as the command flies in.
 */
internal data class DiscoveryHandoff(
    val sequence: Long,
    val from: MapProvider,
    val to: MapProvider,
    val destination: HandoffDestination,
    val stage: HandoffStage = HandoffStage.DEPARTING,
    val bridge: DiscoveryCameraPosition? = null,
) {
    /** The map on screen. */
    val shownProvider: MapProvider get() = if (stage == HandoffStage.DEPARTING) from else to

    /** The command waits until the arriving map is in place, then flies in while the cover fades. */
    val releasesCommand: Boolean get() = stage == HandoffStage.REVEALING
}

/** What is known at the moment the app asks for the other map. */
internal data class HandoffRequest(
    val from: MapProvider,
    val to: MapProvider,
    val fromShowing: Boolean,
    val toAvailable: Boolean,
    val motionEnabled: Boolean,
    val destination: HandoffDestination?,
)

/** A switch animates only between two live maps, towards a place, with system animations on. */
internal fun startHandoff(sequence: Long, request: HandoffRequest): DiscoveryHandoff? {
    val destination = request.destination ?: return null
    if (request.from == request.to || !request.fromShowing || !request.toAvailable || !request.motionEnabled) return null
    return DiscoveryHandoff(sequence, request.from, request.to, destination)
}

/** The leaving map has reported. Without a place to open the next map at, the switch ends. */
internal fun DiscoveryHandoff.departed(reported: Long, bridge: DiscoveryCameraPosition?): DiscoveryHandoff? = when {
    reported != sequence || stage != HandoffStage.DEPARTING -> this
    bridge == null -> null
    else -> copy(stage = HandoffStage.COVERING, bridge = bridge)
}

internal fun DiscoveryHandoff.arrived(reported: Long): DiscoveryHandoff =
    if (reported == sequence && stage == HandoffStage.COVERING) copy(stage = HandoffStage.REVEALING) else this

internal fun DiscoveryHandoff.revealed(reported: Long): DiscoveryHandoff? =
    if (reported == sequence && stage == HandoffStage.REVEALING) null else this

/** The street zoom a locate or a focused place ends at, as on either map. */
private const val HANDOFF_PLACE_ZOOM = 15f
/** Only shapes the bridge of a fit: the arriving map then fits the places itself. */
private const val HANDOFF_FIT_ZOOM = 10f

/**
 * Where [command] takes the map, or null for a command without a place (a restore, a bearing
 * reset), whose switch is immediate. [everyPlace] is the target map's places, for a fit of all.
 */
internal fun handoffDestination(
    command: DiscoveryCameraCommand?,
    coordinateOf: (String) -> GeoPoint?,
    everyPlace: () -> List<GeoPoint>,
): HandoffDestination? = when (command) {
    is DiscoveryCameraCommand.Locate -> HandoffDestination(command.coordinate, command.zoom ?: HANDOFF_PLACE_ZOOM)
    is DiscoveryCameraCommand.Focus -> coordinateOf(command.pointId)?.let { HandoffDestination(it, HANDOFF_PLACE_ZOOM) }
    is DiscoveryCameraCommand.FitAll -> centreOf(command.pointIds?.mapNotNull(coordinateOf) ?: everyPlace())
        ?.let { HandoffDestination(it, HANDOFF_FIT_ZOOM) }
    else -> null
}

/** The centre of the places' bounds on the map plane; null for none. */
internal fun centreOf(places: List<GeoPoint>): GeoPoint? {
    if (places.isEmpty()) return null
    val world = places.map { it.toWorld() }
    return WorldPoint((world.minOf { it.x } + world.maxOf { it.x }) / 2, (world.minOf { it.y } + world.maxOf { it.y }) / 2).toGeo()
}
