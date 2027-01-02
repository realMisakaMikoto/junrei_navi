package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPoint
import cn.anitabi.navigator.ui.journal.LocalBook
import cn.anitabi.navigator.ui.journal.Page
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.copy.WorkCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMap
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.subjectColor
import cn.anitabi.navigator.ui.map.MapMessage
import cn.anitabi.navigator.ui.map.rememberPhoneHeading
import cn.anitabi.navigator.ui.sheet.SheetInsets

/**
 * The discovery map behind the card. Map padding follows the settled card
 * height only, and a new camera move waits until the card of the current layer
 * has settled, so a moving card never moves the camera. A move that is already
 * under way goes on while the card changes.
 */
@Composable
internal fun HomeMap(
    ui: HomeUi,
    actions: HomeActions,
    insets: SheetInsets,
    onBearing: (Float) -> Unit,
    onDrag: () -> Unit,
    mapContent: (@Composable (Modifier) -> Unit)?,
    controls: MapControlAreas,
    freeMapTop: Dp? = null,
) {
    val d = ui.discovery
    val book = LocalBook.current
    val target = book?.pages?.onMap
    val offline = book?.app?.offlineLibrary?.checks?.collectAsStateWithLifecycle()?.value.orEmpty()
    val bundle = book?.pages?.offline
    val extra = remember(offline, target, d.pointsById, d.scope.shownIds, bundle) {
        if (bundle != null) return@remember bundle.scenes.associateBy { it.id }
        val saved = offline.flatMap { it.bundle.scenes }.filter { place ->
            place.id !in d.pointsById && (d.scope.shownIds.isEmpty() || place.work?.subjectId in d.scope.shownIds)
        }
        (saved + listOfNotNull(target)).associateBy { it.id }
    }
    val density = LocalDensity.current
    val shownIds = if (bundle == null) d.scope.shownIds else emptySet()
    val points = remember(d.mapPoints, shownIds, extra, bundle) {
        val visible = if (bundle != null && extra.isNotEmpty()) emptyList() else if (shownIds.isEmpty()) d.mapPoints else d.mapPoints.filter { it.subjectId in shownIds }
        if (extra.isEmpty()) visible else visible.filterNot { it.id in extra } + extra.values.map { site ->
            val work = site.work?.subjectId ?: -1L
            DiscoveryMapPoint(site.id, work, site.point.coordinate, site.name, subjectColor(site.color, work),
                site.point.imageUrl, site.work?.imageUrl, site.workName)
        }
    }
    val ownLocation = d.location.takeIf { d.locationShown }
    // A rough position has no direction worth drawing, so the compass is left alone for it.
    val ownLocationApproximate = d.isLocationApproximate
    val mapAvailable = d.mapAvailable() || !d.listMode && (extra.isNotEmpty() || offline.isNotEmpty())

    val heading by rememberPhoneHeading(ownLocation, enabled = !ownLocationApproximate && mapAvailable)

    val padding = homeMapPadding(insets, WindowInsets.statusBars.getTop(density) + with(density) { (freeMapTop ?: 0.dp).roundToPx() }, density)
    val invalidate by rememberUpdatedState(actions.onViewportInvalidated)
    LaunchedEffect(padding) { invalidate(DiscoveryViewportInvalidation.LAYOUT) }

    val c = LocalAppColors.current
    Box(Modifier.fillMaxSize().background(c.surfaceMuted)) {
        when {
            mapAvailable -> {
                val detached by rememberUpdatedState(actions.onMapDetached)
                DisposableEffect(Unit) { onDispose { detached() } }
                val mapModifier = Modifier.fillMaxSize().testTag(TestTags.DISCOVERY_MAP).then(controls.mapOrigin)
                if (mapContent != null) mapContent(mapModifier) else DiscoveryMap(
                    dataVersion = "${d.mapDataVersion}:${shownIds.sorted()}:${extra.hashCode()}",
                    points = points,
                    selectedIds = ui.selection.selectedPointIds,
                    focusedPointId = (d.panel.current as? cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Point)?.pointId,
                    imagesEnabled = ui.imagesEnabled,
                    scenePreviews = ui.scenePreviews,
                    controlAreas = controls.onMap(),
                    creditBottom = insets.liveBottom,
                    onNeedDetails = actions.onRetryDetails,
                    darkTheme = ui.darkTheme,
                    padding = padding,
                    cameraCommand = d.cameraCommand,
                    onVisibleIdsChanged = actions.onVisibleIds,
                    onPointClick = { id ->
                        // Only the journal knows about offline and personal points missing from discovery.
                        val site = extra[id]
                        if (site != null && book != null) book.open(Page.View(site))
                        else actions.onPoint(id, true)
                    },
                    onOverlapClick = { ids ->
                        val saved = ids.mapNotNull(extra::get)
                        if (bundle != null && saved.isNotEmpty()) book.open(Page.Overlap(saved, ""))
                        else actions.onOverlap(ids)
                    },
                    onCameraChanged = { onBearing(it.bearing); actions.onCameraChanged(it) },
                    onManualMove = onDrag,
                    onUnavailable = actions.onMapUnavailable,
                    modifier = mapModifier,
                    onCameraCommandApplied = { sequence, camera ->
                        onBearing(camera.bearing)
                        actions.onCameraCommandApplied(sequence, camera)
                    },
                    viewportToken = d.viewportToken,
                    onViewportInvalidated = actions.onViewportInvalidated,
                    onViewportCalculated = actions.onViewportCalculated,
                    userLocation = ownLocation,
                    userHeading = heading,
                    userLocationApproximate = ownLocationApproximate,
                    // A position that could not be renewed says nothing about how exact it still is.
                    userAccuracyMeters = d.locationAccuracyMeters.takeIf { ownLocation != null && !d.isLocationStale },
                    outlineColorArgb = if (bundle == null) d.outlineColorArgb(c.ink.toArgb()) else null,
                    onSubjectClick = actions.onSubject,
                    startCamera = d.camera,
                    isCardSettled = insets.isAtRestFor(d.panel.current.key),
                )
            }
            d.mapFailed -> MapMessage(insets.mapPadding) {
                Text(HomeCopy.MAP_FAILED, style = MaterialTheme.typography.bodyLarge, color = c.ink, textAlign = TextAlign.Center)
                OutlineButton(CommonCopy.RETRY, actions.onRetryMap, Modifier.testTag(TestTags.MAP_RETRY))
            }
            // The full-screen map has no discovery sheet to report an empty first download.
            freeMapTop != null && !d.listMode -> MapMessage(insets.mapPadding) {
                val failed = homeDataStatus(d.data) == HomeDataStatus.FAILED
                Text(if (failed) WorkCopy.COULD_NOT_LOAD else HomeCopy.PLACES_LOADING,
                    style = MaterialTheme.typography.bodyLarge, color = c.ink, textAlign = TextAlign.Center)
                if (failed) OutlineButton(CommonCopy.RETRY, actions.onRefresh)
            }
        }
    }
}

/** Both positions are measured from the bottom of the map, including the tabs below the card. */
internal fun SheetInsets.aboveTabs(height: Dp): SheetInsets = if (height == 0.dp) this else
    copy(liveBottom = liveBottom + height, settledBottom = settledBottom + height)

/** What the card and the bars around it cover of the map, which runs under all of them. */
internal fun homeMapPadding(insets: SheetInsets, statusBarPx: Int, density: Density): DiscoveryMapPadding = with(density) {
    DiscoveryMapPadding(
        left = insets.start.roundToPx(),
        top = statusBarPx,
        right = insets.end.roundToPx(),
        bottom = insets.settledBottom.roundToPx(),
    )
}

/**
 * Whether the card stands still, and does so for the layer [key]. While it goes from one stage to
 * another it still says where it stood before, so it also has to be where it says it is.
 */
internal fun SheetInsets.isAtRestFor(key: String): Boolean = settledKey == key && liveBottom == settledBottom

/** The open work's own colour, [ink] when only pinned works are shown, none when every work is. */
private fun DiscoveryUiState.outlineColorArgb(ink: Int): Int? {
    if (!scope.isLimited) return null
    val open = scope.openId?.let { id -> data.snapshot?.subjects?.find { it.id == id } } ?: return ink
    return subjectColor(open.color, open.id)
}

/** Whether the live map may be shown: in map mode, with places or an established location. */
private fun DiscoveryUiState.mapAvailable(): Boolean = !listMode && (data.indexAvailable || locationEstablished)
