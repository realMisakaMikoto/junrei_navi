package cn.anitabi.navigator.ui.discovery

enum class PanelDetent { COLLAPSED, HALF, EXPANDED }

data class PanelPresentation(
    val detent: PanelDetent = PanelDetent.COLLAPSED,
    val firstVisibleItem: Int = 0,
    val scrollOffset: Int = 0,
)

sealed class DiscoveryPanel(val key: String) {
    data object Overview : DiscoveryPanel("overview")
    data class Subject(val subjectId: Long) : DiscoveryPanel("subject:$subjectId")
    data class Point(val pointId: String) : DiscoveryPanel("point:$pointId")
    data object Overlap : DiscoveryPanel("overlap")
    /** Search field and its grouped results. */
    data object Search : DiscoveryPanel("search")
    /** Spots the user wants to visit (the selection). */
    data object Trip : DiscoveryPanel("trip")
    /** Ongoing, draft and saved trips. */
    data object Trips : DiscoveryPanel("trips")
    /** The works the user keeps on the map, and others to keep. */
    data object Shown : DiscoveryPanel("shown")
    /** A Bangumi work without spots on the map; its spots are listed only. */
    data class RemoteWork(val subjectId: Long) : DiscoveryPanel("remote:$subjectId")

    companion object {
        fun fromKey(key: String): DiscoveryPanel? = when {
            key == "overview" -> Overview
            key == "overlap" -> Overlap
            key == "search" -> Search
            key == "trip" -> Trip
            key == "trips" -> Trips
            key == "shown" -> Shown
            key.startsWith("remote:") -> key.removePrefix("remote:").toLongOrNull()?.let(::RemoteWork)
            key.startsWith("subject:") -> key.removePrefix("subject:").toLongOrNull()?.let(::Subject)
            key.startsWith("point:") -> key.removePrefix("point:").takeIf(String::isNotBlank)?.let(::Point)
            else -> null
        }
    }
}

/** A single active panel with a return stack and per-content presentation. */
data class DiscoveryPanelState(
    val stack: List<DiscoveryPanel> = listOf(DiscoveryPanel.Overview),
    val presentations: Map<String, PanelPresentation> = emptyMap(),
    /** Keys of the cards in [stack] that a tap on the map opened. */
    val fromMap: Set<String> = emptySet(),
) {
    val current: DiscoveryPanel get() = stack.last()
    val presentation: PanelPresentation get() = presentations[current.key] ?: PanelPresentation(detent = defaultDetent(current))
    val canGoBack: Boolean get() = stack.size > 1

    /**
     * Opens [panel]. A card that was tucked away under the map comes up again: whoever opens it wants
     * to see more than its title. Going [back] finds every card as it was left. The home card is where
     * everything starts, so opening it leaves all the others behind.
     */
    fun open(panel: DiscoveryPanel): DiscoveryPanelState = when {
        panel == DiscoveryPanel.Overview -> withStack(listOf(panel))
        panel == current -> this
        panel in stack -> withStack(stack.take(stack.indexOf(panel) + 1))
        else -> withStack(stack + panel)
    }.broughtUp()

    /** Opens the home card on top of the card that led to it, so that going [back] finds that card again. */
    fun openHomeOnTop(): DiscoveryPanelState =
        (if (current == DiscoveryPanel.Overview) this else withStack(stack + DiscoveryPanel.Overview)).broughtUp()

    /**
     * Opens what was tapped on the map. It takes the place of the card the last tap opened, so that
     * someone who goes from dot to dot is still one step away from where they began.
     */
    fun openFromMap(panel: DiscoveryPanel): DiscoveryPanelState {
        if (panel in stack) return open(panel)
        val below = if (current.key in fromMap) stack.dropLast(1) else stack
        return withStack(below + panel, fromMap + panel.key).broughtUp()
    }

    fun back(): DiscoveryPanelState = if (canGoBack) withStack(stack.dropLast(1)) else this

    private fun withStack(next: List<DiscoveryPanel>, marked: Set<String> = fromMap): DiscoveryPanelState =
        copy(stack = next, fromMap = marked.filterTo(HashSet()) { key -> next.any { it.key == key } })

    private fun broughtUp(): DiscoveryPanelState =
        if (presentation.detent == PanelDetent.COLLAPSED) remember(presentation.copy(detent = defaultDetent(current))) else this

    /** [panel] opens at its own stage and at its top again, as if for the first time. */
    fun forget(panel: DiscoveryPanel): DiscoveryPanelState = copy(presentations = presentations - panel.key)

    /** A card at full height comes down to half, where the map shows enough to look at; any other stays. */
    fun makingRoomForMap(): DiscoveryPanelState =
        if (presentation.detent == PanelDetent.EXPANDED) remember(presentation.copy(detent = PanelDetent.HALF)) else this

    fun remember(presentation: PanelPresentation): DiscoveryPanelState = remember(current.key, presentation)

    // A departing composable can publish its final scroll after the next panel opens.
    fun remember(key: String, presentation: PanelPresentation): DiscoveryPanelState = copy(
        presentations = presentations + (key to presentation.copy(
            firstVisibleItem = presentation.firstVisibleItem.coerceAtLeast(0),
            scrollOffset = presentation.scrollOffset.coerceAtLeast(0),
        )),
    )
}

/** The home card opens at the middle stage; search opens tall so results fit above the keyboard. */
fun defaultDetent(panel: DiscoveryPanel): PanelDetent = when (panel) {
    DiscoveryPanel.Search -> PanelDetent.EXPANDED
    else -> PanelDetent.HALF
}
