package cn.anitabi.navigator.ui.navigation

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.anitabi.navigator.core.model.ExternalMapApp
import cn.anitabi.navigator.core.model.TourLeg
import cn.anitabi.navigator.navigation.amapRideUrl
import cn.anitabi.navigator.navigation.openInExternalMap
import cn.anitabi.navigator.ui.copy.ExternalMapCopy
import cn.anitabi.navigator.ui.copy.NavigationCopy
import cn.anitabi.navigator.ui.design.Notice
import cn.anitabi.navigator.ui.design.OutlineButton
import cn.anitabi.navigator.ui.design.Space

/** The way to see in how many minutes the [bus] comes. The trip here goes on meanwhile. */
@Composable
internal fun BusArrivals(bus: TourLeg) {
    val context = LocalContext.current
    var hasFailed by remember(bus) { mutableStateOf(false) }
    OutlineButton(
        NavigationCopy.BUS_ARRIVALS,
        onClick = { hasFailed = !openInExternalMap(context, ExternalMapApp.AMAP, amapRideUrl(bus, context.packageName)) },
        modifier = Modifier.fillMaxWidth().padding(top = Space.s),
    )
    if (hasFailed) Notice(ExternalMapCopy.failed(ExternalMapApp.AMAP), warning = true)
}
