package cn.anitabi.navigator.ui.basemap

import cn.anitabi.navigator.ui.discovery.map.MapLibreDiscoveryHost
import cn.anitabi.navigator.ui.map.MapLibreRouteHost

/** Builds without the reviewed map module use only the original renderer. */
internal val appRouteMaps = MapLibreRouteHost
internal val appDiscoveryMaps = MapLibreDiscoveryHost
