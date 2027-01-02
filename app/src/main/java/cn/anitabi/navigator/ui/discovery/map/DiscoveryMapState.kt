package cn.anitabi.navigator.ui.discovery.map

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportToken
import cn.anitabi.navigator.ui.home.MapControlAreas
import kotlin.math.abs

/** The caller's callbacks, read through one updated state so effects never hold stale ones. */
internal class DiscoveryMapEvents(
    val onVisibleIdsChanged: (Set<String>) -> Unit,
    val onPointClick: (String) -> Unit,
    val onOverlapClick: (List<String>) -> Unit,
    val onSubjectClick: (Long) -> Unit,
    val onCameraChanged: (DiscoveryCameraPosition) -> Unit,
    val onManualMove: () -> Unit,
    val onUnavailable: () -> Unit,
    val onCameraCommandApplied: (Long, DiscoveryCameraPosition) -> Unit,
    val onViewportInvalidated: (DiscoveryViewportInvalidation) -> Unit,
    val onViewportCalculated: (DiscoveryViewportToken, Set<String>) -> Boolean,
)

/** This composition's inputs, gathered so effects take one argument instead of ten. */
internal class DiscoveryMapScene(
    val dataVersion: String,
    val points: List<DiscoveryMapPoint>,
    val selectedIds: Set<String>,
    val focusedPointId: String?,
    val imagesEnabled: Boolean,
    val darkTheme: Boolean,
    val padding: DiscoveryMapPadding,
    val viewportToken: DiscoveryViewportToken?,
    val fontDensity: Density,
    /** The colour of the rings around the places shown; null draws none. */
    val outlineColorArgb: Int? = null,
    /** What the map last showed, for the moment before any command has run. */
    val startCamera: DiscoveryCameraPosition? = null,
    /** The card has the height [padding] speaks of; while it moves, a camera move waits for it. */
    val isCardSettled: Boolean = true,
    val scenePreviews: Boolean = true,
    val controlAreas: List<ScreenRect> = emptyList(),
    val creditBottom: Dp? = null,
) {
    val density: Float get() = fontDensity.density
    val showsEveryWork: Boolean get() = outlineColorArgb == null
    val indexKey: DiscoveryIndexKey get() = DiscoveryIndexKey(dataVersion)
}

/** A work cover chosen for the current view, with what its artwork needs. */
internal data class DiscoveryAvatarPlacement(
    val avatar: DiscoveryWorkAvatar,
    val title: String,
    val colorArgb: Int,
    val coverUrl: String?,
    val bounds: ScreenRect,
)

/** The settled view: which dots are in it and which works show a cover. */
internal class DiscoveryViewportDots(
    val visible: List<DiscoveryVisibleDot>,
    val avatars: List<DiscoveryAvatarPlacement>,
    /** The inputs this was calculated for; a newer set makes it stale for diagnostics. */
    val inputs: Any?,
    val pictures: List<ScenePicture> = emptyList(),
    val unfinished: Set<Long> = emptySet(),
    val cameraRevision: Int = -1,
    val exposed: List<ScenePicture> = pictures.asReversed(),
    val clusters: List<DiscoveryCluster> = emptyList(),
) {
    /** Made along with the rest, away from the main thread: there can be tens of thousands. */
    val ids: Set<String> = visible.mapTo(HashSet(visible.size)) { it.id }

    companion object {
        val EMPTY = DiscoveryViewportDots(emptyList(), emptyList(), null)
    }
}

/** What one discovery map knows, for the life of its view. */
@Stable
internal class DiscoveryMapState {
    val credits = MapControlAreas()
    /** Kept while only some works are shown, so that the whole map is back at once. Plain: nothing is drawn from them directly. */
    var wholeIndex: DiscoveryWholeIndex? = null
    var wholeDots: DiscoveryWholeDots? = null
    var groupTargets: DiscoveryGroupTargets? = null
    var pictureTap: ((ScreenPoint, Boolean) -> Boolean)? = null
    var metadata: DiscoveryPointLookup? = null
    var adapter by mutableStateOf<DiscoveryMapAdapter?>(null)
    var width by mutableIntStateOf(0)
    var height by mutableIntStateOf(0)
    var cameraRevision by mutableIntStateOf(0)
    // Read only while drawing the location overlay, never when computing a settled viewport.
    var projectionFrame by mutableIntStateOf(0)
    var cameraMoving by mutableStateOf(false)
    var index by mutableStateOf<DiscoverySpatialIndex?>(null)
    var displayPoints by mutableStateOf<Map<String, GeoPoint>>(emptyMap())
    var consumedCommand by mutableStateOf<Long?>(null)
    /** A replacement view resumes only a request that actually remained unfinished. */
    var interruptedCommand: Long? = null
    var lastCamera: DiscoveryCameraPosition? = null
    var viewport by mutableStateOf(DiscoveryViewportDots.EMPTY)
    /** The newest viewport inputs, written after each composition; plain so writing it recomposes nothing. */
    var currentInputs: Any? = null
    val generation = DiscoveryRequestGeneration()
}

/** Where the places of every work are on this map. */
internal class DiscoveryPointLookup(val items: List<DiscoveryMapPoint>) {
    val byId = items.associateBy { it.id }
}

internal class DiscoveryWholeIndex(val index: DiscoverySpatialIndex, val displayPoints: Map<String, GeoPoint>)

/** The dots of every work, and the lists they were made from. */
internal class DiscoveryWholeDots(
    private val points: List<DiscoveryMapPoint>,
    private val displayPoints: Map<String, GeoPoint>,
    val snapshot: DiscoveryDotSnapshot,
) {
    /** Whether these are certainly the dots of [points]; a list published anew has to be compared first. */
    fun areOf(points: List<DiscoveryMapPoint>, displayPoints: Map<String, GeoPoint>): Boolean =
        this.points === points && this.displayPoints === displayPoints
}

/** State that lives exactly as long as one SDK map. */
@Stable
internal class DiscoveryMapSession(val map: DiscoveryMapAdapter, clock: () -> Long = SystemClock::uptimeMillis) {
    /** The command whose move is under way; null while the map rests or follows the user's fingers. */
    var pendingCommand by mutableStateOf<Long?>(null)
    var cameraRequestGeneration = 0
    /** The map can be seen. It is hidden at first, so that nobody sees it jump to where it opens. */
    var isShown by mutableStateOf(false)
    /** Its view is set for the room it has, or the user has moved it. Before that every new room sets the first view again. */
    var isPlaced = false
    /** The room the map was last given. */
    var layout: DiscoveryMapLayout? = null
    /** New room stopped the move of [pendingCommand] half-way; it has to go on from there. */
    var isMoveCutShort = false
    /** The zoom the locate under way ends at. The map itself is further out while it flies. */
    var locateZoom: Float? = null
    var userDisplayCoordinate by mutableStateOf<GeoPoint?>(null)
    val flights = DiscoveryFlightRunner()
    /** Only a map that has already shown a settled camera flies; a new map jumps into place. */
    var mapSettled = false
    val dots = DiscoveryDotLayer(map, clock)
    /** Bumped whenever a dot layer is added, so the sweep that retires the old one restarts. */
    var dotRevision by mutableIntStateOf(0)
    val markers = DiscoveryMarkerSet(map)
    private var measuredWorldPixels: Double? = null

    /**
     * Screen pixels the world spans at zoom 0, measured once through this map's projection. The map
     * nominally uses 256 dp; a measurement close to that snaps to it.
     */
    fun worldPixelsAtZoomZero(density: Float): Double {
        measuredWorldPixels?.let { return it }
        val nominal = NOMINAL_WORLD_DP * density
        val camera = map.camera()
        val measured = measuredWorldPixelsAtZoomZero(camera.center, camera.zoom, map.projector()) ?: return nominal
        val settled = if (abs(measured / nominal - 1.0) < NOMINAL_SNAP_TOLERANCE) nominal else measured
        measuredWorldPixels = settled
        return settled
    }

    /** Where places are in the view of now. The map is asked once, on the main thread; the answers are worked out on any. */
    fun flatProjector(density: Float): (GeoPoint) -> ScreenPoint {
        val camera = map.camera()
        return flatProjector(camera, map.project(camera.center), worldPixelsAtZoomZero(density))
    }

    private companion object {
        const val NOMINAL_WORLD_DP = 256.0
        const val NOMINAL_SNAP_TOLERANCE = .05
    }
}
