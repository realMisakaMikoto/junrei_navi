package cn.anitabi.navigator.ui.home

import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.ui.discovery.DiscoveryPanel
import cn.anitabi.navigator.ui.search.RemoteWork

/**
 * The work of an open list-only card that has no places to show, once the map knows the work itself.
 * On a first start a work can be found on Bangumi and opened before the places of the map are there.
 */
internal fun workNowOnMap(
    panel: DiscoveryPanel,
    remoteWorks: Map<Long, RemoteWork>,
    snapshot: DiscoverySnapshot?,
): Long? {
    val subjectId = (panel as? DiscoveryPanel.RemoteWork)?.subjectId ?: return null
    val work = remoteWorks[subjectId] ?: return null
    val hasPlaces = !work.data?.points.isNullOrEmpty()
    return subjectId.takeIf { !hasPlaces && snapshot?.subjects?.any { it.id == subjectId } == true }
}
