package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.ui.discovery.map.DiscoveryCameraPosition

interface DiscoveryCameraStore {
    fun lastCamera(): DiscoveryCameraPosition?
    fun saveCamera(camera: DiscoveryCameraPosition)
    /** Works the user opened, most recent first. Local only; never sent anywhere. */
    fun recentSubjects(): List<Long> = emptyList()
    fun saveRecentSubjects(ids: List<Long>) = Unit
    /** Works kept on the map until the user lets go of them, in the order they were chosen. */
    fun pinnedSubjects(): List<Long> = emptyList()
    fun savePinnedSubjects(ids: List<Long>) = Unit
    /** Whether opening a work brings its series along, which asks Bangumi about the work. */
    fun autoSeries(): Boolean = true
    fun saveAutoSeries(enabled: Boolean) = Unit
}
