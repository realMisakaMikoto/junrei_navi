package cn.anitabi.navigator.ui.basemap

import androidx.compose.runtime.Composable
import cn.anitabi.navigator.ui.discovery.map.MapLibreDiscoveryHost
import cn.anitabi.navigator.ui.map.MapLibreRouteHost

/** Builds without the reviewed map module use only the original renderer. */
internal val appRouteMaps = MapLibreRouteHost
internal val appDiscoveryMaps = MapLibreDiscoveryHost

@Composable
internal fun AppMapWindow(content: @Composable () -> Unit) = content()
