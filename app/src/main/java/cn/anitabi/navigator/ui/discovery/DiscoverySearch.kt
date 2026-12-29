package cn.anitabi.navigator.ui.discovery

import cn.anitabi.navigator.core.model.GeoPoint
import cn.anitabi.navigator.data.discovery.DiscoveryLoadPhase
import cn.anitabi.navigator.data.discovery.DiscoveryLoadTrace
import cn.anitabi.navigator.data.discovery.DiscoverySnapshot
import cn.anitabi.navigator.data.discovery.measure
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Finds the works, places and cities for what is typed into the search field.
 *
 * Folding the names of some fifty thousand places takes a moment, so it is done away from the main
 * thread and only once someone searches; the start of the app does not wait for it.
 */
@OptIn(FlowPreview::class)
internal class DiscoverySearch(
    scope: CoroutineScope,
    private val snapshots: Flow<DiscoverySnapshot?>,
    private val trace: DiscoveryLoadTrace = DiscoveryLoadTrace(),
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val areas: Flow<PointAreas?> = kotlinx.coroutines.flow.flowOf(null),
    /** The middle of the map, where the places among equal matches are looked for first. */
    private val near: () -> GeoPoint? = { null },
) {
    /** [near] belongs to the text: opening a result moves the map, but must not sort the list behind it again. */
    private data class Question(val text: String = "", val near: GeoPoint? = null)

    private val question = MutableStateFlow(Question())
    private val wanted = MutableStateFlow(false)
    private val available = MutableStateFlow<DiscoverySearchIndex?>(null)
    val pickIndex = available.asStateFlow()
    private val mutableResults = MutableStateFlow(DiscoverySearchResults())

    /** They name the text they belong to, because they always arrive a moment after it was typed. */
    val results: StateFlow<DiscoverySearchResults> = mutableResults.asStateFlow()

    init {
        scope.launch {
            combine(question.debounce { if (it.text.isEmpty()) 0L else TYPING_PAUSE_MILLIS }, indexes()) { typed, index -> typed to index }
                .collectLatest { (typed, index) -> answer(typed, index) }
        }
    }

    /** Gets the names ready, for the moment between opening the search and the first letter. */
    fun prepare() { wanted.value = true }

    fun updateQuery(text: String) {
        val typed = text.trim()
        if (typed == question.value.text) return
        if (typed.isNotEmpty()) prepare()
        question.value = Question(typed, near())
    }

    private suspend fun answer(question: Question, index: DiscoverySearchIndex?) {
        if (question.text.isEmpty() || index == null) {
            mutableResults.value = DiscoverySearchResults()
            return
        }
        val found = withContext(dispatcher) {
            index.search(question.text, near = question.near) { coroutineContext.ensureActive() }
        }
        // Letters on their way to a character rarely find anything. Someone still typing keeps the
        // list of a moment ago instead of being told again and again that there is nothing.
        if (found.isEmpty) delay(NOTHING_FOUND_MILLIS)
        mutableResults.value = found
    }

    /** Null until a snapshot is there and someone searches. A newer text never stops the folding. */
    private fun indexes(): Flow<DiscoverySearchIndex?> = flow {
        emit(null)
        wanted.first { it }
        snapshots.distinctUntilChanged { old, new -> old === new }
            .combine(areas.distinctUntilChanged()) { snapshot, locations -> snapshot to locations }
            .collect { (snapshot, locations) ->
                available.value = snapshot?.let { build(it, available.value, locations) }
                emit(available.value)
            }
    }

    private suspend fun build(snapshot: DiscoverySnapshot, previous: DiscoverySearchIndex?, locations: PointAreas?): DiscoverySearchIndex =
        withContext(dispatcher) {
            trace.measure(DiscoveryLoadPhase.SEARCH_INDEX_BUILD, snapshot.points.size.toLong()) {
                DiscoverySearchIndex(snapshot, previous, locations) { coroutineContext.ensureActive() }
            }
        }

    private companion object {
        /** Long enough to skip the letters of a fast typist, short enough not to be noticed. */
        const val TYPING_PAUSE_MILLIS = 120L
        const val NOTHING_FOUND_MILLIS = 500L
    }
}
