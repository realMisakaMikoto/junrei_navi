package cn.anitabi.navigator.ui.trips

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.data.repository.SavedTrips
import cn.anitabi.navigator.data.repository.TourRepository
import cn.anitabi.navigator.data.repository.TripRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SavedTripsState(
    val trips: List<TripRecord> = emptyList(),
    /** Records that are kept but cannot be shown. */
    val unreadable: Int = 0,
    val loading: Boolean = false,
    val failed: Boolean = false,
    val loaded: Boolean = false,
)

/**
 * Saved trips for the "我的行程" card layer. Reads only; it never writes a trip. [changes] emits
 * once at first and then whenever a trip was written.
 */
class SavedTripsViewModel(
    private val load: suspend () -> SavedTrips,
    private val changes: Flow<Any> = flowOf(Unit),
) : ViewModel() {
    private val mutableState = MutableStateFlow(SavedTripsState())
    val state: StateFlow<SavedTripsState> = mutableState.asStateFlow()
    private var job: Job? = null

    /** Keeps the list in step with the stored trips for as long as the caller shows it. */
    suspend fun follow() = changes.collect { refresh() }

    /** Reloads; a newer call replaces an older one so results never arrive out of order. */
    fun refresh() {
        job?.cancel()
        mutableState.update { it.copy(loading = true, failed = false) }
        job = viewModelScope.launch {
            try {
                val saved = load()
                mutableState.update { SavedTripsState(trips = saved.records, unreadable = saved.unreadable, loaded = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, failed = true, loaded = true) }
            }
        }
    }

    class Factory(private val repository: TourRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            SavedTripsViewModel(repository::getSavedTrips, repository.persistedChanges) as T
    }
}
