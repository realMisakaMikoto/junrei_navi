package cn.anitabi.navigator.ui.basemap

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.map.ScreenPoint
import cn.anitabi.navigator.ui.discovery.map.discoveryUserLocationColor
import cn.anitabi.navigator.ui.map.*
import cn.anitabi.navigator.ui.sheet.LocalSheetMoving

/** Installed only by the offline activity. Planner, saved trips, journal and guidance use RouteMap. */
internal object RoutePages : RouteMapHost {
    @Composable
    override fun render(page: RoutePage, modifier: Modifier): RouteView? {
        val controls = LocalPageControls.current
        val guidance = page.guidance
        val colors = routeColors()
        if (guidance?.framing?.tilt?.let { it != 0.0 } == true) {
            // Tilt is a native MapLibre capability. Keep that camera, its gestures and native layers.
            SideEffect { controls.status = SampleStatus(Engine.GLOBAL, Reason.UNSUPPORTED) }
            return MapLibreRouteHost.render(page, modifier)
        }
        val density = LocalDensity.current
        val overlay = remember(colors, density) { RoutePageOverlay(density.density, colors.isDark) }
        val latest by rememberUpdatedState(page)
        val left = page.last.position?.copy(tilt = 0.0)
        val initial = left?.businessPosition() ?: DiscoveryCameraPosition(
            guidance?.location ?: page.content.stops.firstOrNull()?.coordinate ?: SampleScene.stop.coordinate, 15f,
        )
        val host = rememberPage(overlay, initial, onPosition = { at ->
            latest.movedTo(at.routePose(), placed = true)
        }, onStatus = { overlay.changed() })
        val session = remember(host) { RouteMapSession(PageRouteCamera(host, density.density), left) }
        SideEffect {
            overlay.owner = host
            host.onMovedByUser = page.onMoved
        }
        DisposableEffect(host) { onDispose { overlay.owner = null } }
        val settings = if (!page.room.hasSize) null else {
            val scene = page.content.scene(guidance != null, guidance?.legIndex)
            val following = guidance?.takeIf { it.view == GuidanceView.FOLLOW && it.location != null }
            val clear = if (following == null) page.room.frameInsets.padding() else {
                val (leftPx, top, right, bottom) = followPadding(following.framing, page.room.frameInsets, page.room.viewport)
                DiscoveryMapPadding(leftPx.toInt(), top.toInt(), right.toInt(), bottom.toInt())
            }
            controls.settings(scene, clear).copy(
                anchor = page.selectedStopId?.let { id -> page.content.stops.find { it.id == id } },
                followLeg = following?.legIndex,
                cardMoving = LocalSheetMoving.current || (!session.isPlaced && !page.room.isCardAtRest),
            )
        }
        RouteArtwork(page, overlay, colors)
        PageSurface(host, settings, modifier, page.onSize)
        return RouteView(session, overlay)
    }
}

@Composable
private fun RouteArtwork(page: RoutePage, overlay: RoutePageOverlay, colors: RouteColors) {
    val density = LocalDensity.current
    val guidance = page.guidance
    val drawing = remember(page.content, page.customStops, colors, guidance?.legIndex) {
        if (page.customStops) null else page.content.drawing(colors, guidance?.legIndex)
    }
    val icons = remember(drawing, density, colors) {
        drawing?.pins?.map { stopBitmap(it.number, density, colors) }.orEmpty()
    }
    val progress = remember(page.content, colors, guidance?.legIndex, guidance?.position) {
        if (guidance != null) page.content.progress(colors, guidance.legIndex, guidance.position) else RouteProgress()
    }
    SideEffect { overlay.update(drawing, icons, progress) }
    val accuracy = rememberAccuracyHaloMeters(guidance?.accuracyMeters?.takeIf { guidance.location != null })
    LaunchedEffect(overlay, page.location, page.heading, guidance?.isApproximate, colors) {
        if (guidance == null) return@LaunchedEffect overlay.updateUser(null)
        snapshotFlow {
            RouteUser(page.location.value, page.heading.value, guidance.isApproximate, accuracy.value,
                discoveryUserLocationColor(colors.isDark))
        }.collect(overlay::updateUser)
    }
}

private class PageRouteCamera(
    private val host: SampleController,
    private val density: Float,
) : RouteCamera {
    private lateinit var room: RouteRoom

    override fun prepare(room: RouteRoom, isFollowing: Boolean) {
        this.room = room
    }

    override fun frame(places: List<GeoPoint>, clear: MapInsetsPx, isAnimated: Boolean) {
        val (width, height) = room.viewport
        val center = fitPosition(places, width - clear.left - clear.right, height - clear.top - clear.bottom,
            density, RoutePose(places.first(), 14.0).businessPosition().zoom)
        val layout = MapLayout(width, height, room.frameInsets.padding(), density, 0L)
        val free = layout.content.center
        val middle = ScreenPoint((width + clear.left - clear.right) / 2f, (height + clear.top - clear.bottom) / 2f)
        host.place(BusinessCamera(center, layout, 0L).move(free, middle).position)
    }

    override fun goTo(position: RoutePose, clear: MapInsetsPx) = host.place(position.businessPosition())

    override suspend fun follow(
        framing: FollowFraming, room: RouteRoom, location: State<GeoPoint?>, heading: State<Float?>, isJump: Boolean,
    ) {
        followUser(framing, location, heading, isJump, current = { host.position.routePose() }) { pose, _ ->
            host.place(pose.businessPosition())
        }
    }
}

/** Never request a remote style in the offline, native-only tilted view. */
internal fun localStreetStyle(dark: Boolean): String {
    val paper = if (dark) "#17252C" else "#E8EFEF"
    val road = if (dark) "#484F50" else "#FEFEFD"
    val lines = SampleScene.blocks.joinToString(",") { line ->
        line.joinToString(",", "[", "]") { "[${it.longitude},${it.latitude}]" }
    }
    return """{"version":8,"sources":{"local":{"type":"geojson","data":{"type":"MultiLineString","coordinates":[$lines]}}},
        "layers":[{"id":"paper","type":"background","paint":{"background-color":"$paper"}},
        {"id":"blocks","type":"line","source":"local","paint":{"line-color":"$road","line-width":5}}]}"""
}
