package cn.anitabi.navigator.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.PhoneHeadingProvider
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMap
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
import cn.anitabi.navigator.ui.discovery.DiscoveryUiState
import cn.anitabi.navigator.ui.discovery.subjectColor
import cn.anitabi.navigator.ui.sheet.SheetInsets

/**
 * The discovery map behind the card. Map padding follows the settled card
 * height only, and camera commands wait until the card of the current layer
 * has settled, so a moving card never moves the camera.
 */
@Composable
internal fun HomeMap(
    ui: HomeUi,
    actions: HomeActions,
    insets: SheetInsets,
    onBearing: (Float) -> Unit,
    mapContent: (@Composable (Modifier) -> Unit)?,
) {
    val d = ui.discovery
    val density = LocalDensity.current
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val shownIds = d.scope.shownIds
    val points = remember(d.mapPoints, shownIds) {
        if (shownIds.isEmpty()) d.mapPoints else d.mapPoints.filter { it.subjectId in shownIds }
    }
    val ownLocation = d.location.takeIf { d.locationShown }
    // A rough position has no direction worth drawing, so the compass is left alone for it.
    val ownLocationApproximate = d.isLocationApproximate
    val mapAvailable = d.mapAvailable()

    val headingProvider = remember(context, view) {
        PhoneHeadingProvider(context) { view.display?.rotation ?: android.view.Surface.ROTATION_0 }
    }
    // The position changes every second; the compass is subscribed once for as long as there is one.
    val located = ownLocation != null
    var heading by remember(located, mapAvailable) { mutableStateOf<Float?>(null) }
    LaunchedEffect(located, ownLocationApproximate, mapAvailable, lifecycleOwner) {
        heading = null
        val origin = ownLocation
        if (origin == null || ownLocationApproximate || !mapAvailable) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (AndroidLocationProvider.hasLocationPermission(context)) {
                try { headingProvider.observe(origin).collect { heading = steadyHeading(heading, it) } } finally { heading = null }
            }
        }
    }

    val padding = DiscoveryMapPadding(
        left = with(density) { insets.start.roundToPx() },
        top = WindowInsets.statusBars.getTop(density),
        bottom = with(density) { insets.settledBottom.roundToPx() },
    )
    val invalidate by rememberUpdatedState(actions.onViewportInvalidated)
    LaunchedEffect(padding) { invalidate(DiscoveryViewportInvalidation.LAYOUT) }

    val c = LocalAppColors.current
    Box(Modifier.fillMaxSize().background(c.surfaceMuted)) {
        when {
            mapAvailable -> {
                val detached by rememberUpdatedState(actions.onMapDetached)
                DisposableEffect(Unit) { onDispose { detached() } }
                val mapModifier = Modifier.fillMaxSize().testTag(TestTags.DISCOVERY_MAP)
                if (mapContent != null) mapContent(mapModifier) else DiscoveryMap(
                    dataVersion = "${d.mapDataVersion}:${shownIds.sorted()}",
                    points = points,
                    selectedIds = ui.selection.selectedPointIds,
                    focusedPointId = (d.panel.current as? cn.anitabi.navigator.ui.discovery.DiscoveryPanel.Point)?.pointId,
                    imagesEnabled = ui.imagesEnabled,
                    darkTheme = ui.darkTheme,
                    padding = padding,
                    cameraCommand = d.cameraCommand.takeIf { insets.settledKey == d.panel.current.key },
                    onVisibleIdsChanged = actions.onVisibleIds,
                    onPointClick = { id -> actions.onPoint(id, true) },
                    onOverlapClick = actions.onOverlap,
                    onCameraChanged = { onBearing(it.bearing); actions.onCameraChanged(it) },
                    onManualMove = actions.onManualMove,
                    onUnavailable = actions.onMapUnavailable,
                    modifier = mapModifier,
                    onCameraCommandApplied = actions.onCameraCommandApplied,
                    viewportToken = d.viewportToken,
                    onViewportInvalidated = actions.onViewportInvalidated,
                    onViewportCalculated = actions.onViewportCalculated,
                    userLocation = ownLocation,
                    userHeading = heading,
                    userLocationApproximate = ownLocationApproximate,
                    // A position that could not be renewed says nothing about how exact it still is.
                    userAccuracyMeters = d.locationAccuracyMeters.takeIf { ownLocation != null && !d.isLocationStale },
                    outlineColorArgb = d.outlineColorArgb(c.ink.toArgb()),
                    onSubjectClick = actions.onSubject,
                )
            }
            d.mapFailed -> MapMessage(insets) {
                Text(HomeCopy.MAP_FAILED, style = MaterialTheme.typography.bodyLarge, color = c.ink)
                OutlineButton(CommonCopy.RETRY, actions.onRetryMap, Modifier.testTag(TestTags.MAP_RETRY))
            }
        }
    }
}

/** The open work's own colour, [ink] when only pinned works are shown, none when every work is. */
private fun DiscoveryUiState.outlineColorArgb(ink: Int): Int? {
    if (!scope.isLimited) return null
    val open = scope.openId?.let { id -> data.snapshot?.subjects?.find { it.id == id } } ?: return ink
    return subjectColor(open.color, open.id)
}

/** Whether the live map may be shown: in map mode, with places or an established location. */
private fun DiscoveryUiState.mapAvailable(): Boolean = !listMode && (data.indexAvailable || locationEstablished)

/** Centers a short message in the part of the map the card does not cover. */
@Composable
private fun MapMessage(insets: SheetInsets, content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().statusBarsPadding().padding(start = insets.start, bottom = insets.settledBottom),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.widthIn(max = 360.dp).padding(horizontal = Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) { content() }
    }
}
