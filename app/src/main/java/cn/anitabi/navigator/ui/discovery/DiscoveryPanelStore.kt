package cn.anitabi.navigator.ui.discovery

import androidx.lifecycle.SavedStateHandle

private const val PANELS = "panels"
private const val PANELS_FROM_MAP = "panelsFromMap"
private const val OVERLAP_IDS = "overlapIds"
private const val PRESENTATION_KEYS = "presentationKeys"
private const val PRESENTATIONS = "presentations"
private const val USER_MOVED_MAP = "userMovedMap"

/** Every presentation is kept as its stage, its first visible row and how far that row is scrolled. */
private const val VALUES_PER_PRESENTATION = 3

/** Keeps the open cards of [state] for when Android ends the app in the background. */
internal fun SavedStateHandle.savePanels(state: DiscoveryUiState) {
    val panel = state.panel
    this[PANELS] = ArrayList(panel.stack.map { it.key })
    this[PANELS_FROM_MAP] = ArrayList(panel.fromMap)
    this[OVERLAP_IDS] = ArrayList(state.overlapIds)
    this[PRESENTATION_KEYS] = ArrayList(panel.presentations.keys)
    this[PRESENTATIONS] = panel.presentations.values
        .flatMap { listOf(it.detent.ordinal, it.firstVisibleItem, it.scrollOffset) }.toIntArray()
}

/**
 * Whether the user has taken the map somewhere since the app was started. It is kept with the
 * cards: an open work would show nothing of its places on a map that has gone to the own position.
 */
internal var SavedStateHandle.userMovedMap: Boolean
    get() = get<Boolean>(USER_MOVED_MAP) == true
    set(moved) { this[USER_MOVED_MAP] = moved }

/** The places of the list at one spot, as they were kept. */
internal fun SavedStateHandle.restoredOverlapIds(): List<String> = get<ArrayList<String>>(OVERLAP_IDS).orEmpty()

/** The open cards as they were kept. The list at one spot is left out when its places are not known. */
internal fun SavedStateHandle.restoredPanels(): DiscoveryPanelState {
    val hasOverlap = restoredOverlapIds().isNotEmpty()
    val stack = get<ArrayList<String>>(PANELS)?.mapNotNull(DiscoveryPanel::fromKey).orEmpty()
        .filter { it != DiscoveryPanel.Overlap || hasOverlap }
        .ifEmpty { listOf(DiscoveryPanel.Overview) }
    val open = stack.mapTo(HashSet()) { it.key }
    return DiscoveryPanelState(
        stack = stack,
        presentations = restoredPresentations(),
        fromMap = get<ArrayList<String>>(PANELS_FROM_MAP).orEmpty().filterTo(HashSet()) { it in open },
    )
}

private fun SavedStateHandle.restoredPresentations(): Map<String, PanelPresentation> {
    val keys = get<ArrayList<String>>(PRESENTATION_KEYS).orEmpty()
    val values = get<IntArray>(PRESENTATIONS) ?: intArrayOf()
    return keys.mapIndexedNotNull { index, key ->
        val offset = index * VALUES_PER_PRESENTATION
        if (offset + VALUES_PER_PRESENTATION > values.size) null else key to PanelPresentation(
            PanelDetent.entries.getOrElse(values[offset]) { PanelDetent.COLLAPSED }, values[offset + 1], values[offset + 2],
        )
    }.toMap()
}
