package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition

interface DiscoveryCameraStore {
    fun lastCamera(): DiscoveryCameraPosition?
    fun saveCamera(camera: DiscoveryCameraPosition)
    /** Works the user opened, most recent first. Local only; never sent anywhere. */
    fun recentSubjects(): List<Long> = emptyList()
    fun saveRecentSubjects(ids: List<Long>) = Unit
}
