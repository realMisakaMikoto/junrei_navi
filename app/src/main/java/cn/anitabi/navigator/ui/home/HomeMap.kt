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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cn.anitabi.navigator.core.model.MapProvider
import cn.anitabi.navigator.navigation.AndroidLocationProvider
import cn.anitabi.navigator.navigation.PhoneHeadingProvider
import cn.anitabi.navigator.ui.TestTags
import cn.anitabi.navigator.ui.copy.CommonCopy
import cn.anitabi.navigator.ui.copy.HomeCopy
import cn.anitabi.navigator.ui.design.InkButton
import cn.anitabi.navigator.ui.design.LocalAppColors
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space
import cn.anitabi.navigator.ui.design.TextAction
import cn.anitabi.navigator.ui.discovery.DiscoveryViewportInvalidation
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMap
import cn.anitabi.navigator.ui.discovery.map.DiscoveryMapPadding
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
    val points = remember(d.mapPoints, d.filters, d.provider) {
        d.mapPoints.filter { it.provider == d.provider && (d.filters.isEmpty() || it.subjectId in d.filters) }
    }
    val ownLocation = d.location.takeIf { d.locationProvider == d.provider }
    val establishedLocationMap = d.establishedLocationProvider == d.provider
    val regionReady = d.provider in d.providerChoices || establishedLocationMap
    val hasContent = d.data.indexAvailable || establishedLocationMap
    // No AMap SDK call happens before consent: the placeholder below is plain Compose.
    val needsConsent = d.provider == MapProvider.AMAP && !ui.privacyReady
    val mapAvailable = !d.listMode && regionReady && !needsConsent && hasContent

    val headingProvider = remember(context, view) {
        PhoneHeadingProvider(context) { view.display?.rotation ?: android.view.Surface.ROTATION_0 }
    }
    var heading by remember(ownLocation, mapAvailable) { mutableStateOf<Float?>(null) }
    LaunchedEffect(ownLocation, mapAvailable, d.provider, lifecycleOwner) {
        heading = null
        if (ownLocation == null || !mapAvailable) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (AndroidLocationProvider.hasLocationPermission(context)) {
                try { headingProvider.observe(ownLocation).collect { heading = steadyHeading(heading, it) } } finally { heading = null }
            }
        }
    }
    val unavailable by rememberUpdatedState(actions.onMapUnavailable)
    LaunchedEffect(d.data.indexAvailable, regionReady, d.provider, d.mapFailed) {
        if (d.data.indexAvailable && !regionReady && !d.mapFailed) unavailable()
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
                    dataVersion = "${d.mapDataVersion}:${d.filters.sorted()}",
                    points = points,
                    provider = d.provider,
                    privacyReady = ui.privacyReady,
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
                    userLocationProvider = d.locationProvider,
                    userHeading = heading,
                    onSubjectClick = actions.onMapWork,
                )
            }
            needsConsent && hasContent -> MapMessage(insets) {
                AmapConsentPlaceholder(actions.onAmapConsent, actions.onAmapPolicy)
            }
            d.mapFailed -> MapMessage(insets) {
                Text(HomeCopy.MAP_FAILED, style = MaterialTheme.typography.bodyLarge, color = c.ink)
                OutlineButton(CommonCopy.RETRY, actions.onRetryMap, Modifier.testTag(TestTags.MAP_RETRY))
            }
        }
    }
}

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

/** Shown where the AMap view would be until the user agrees to AMap's privacy policy. */
@Composable
internal fun AmapConsentPlaceholder(onAgree: () -> Unit, onPolicy: () -> Unit) {
    val c = LocalAppColors.current
    Text(HomeCopy.AMAP_CONSENT, style = MaterialTheme.typography.bodyLarge, color = c.ink, textAlign = TextAlign.Center)
    InkButton(HomeCopy.AMAP_AGREE, onAgree, Modifier.testTag(TestTags.AMAP_CONSENT))
    TextAction(HomeCopy.AMAP_POLICY, onPolicy)
}
