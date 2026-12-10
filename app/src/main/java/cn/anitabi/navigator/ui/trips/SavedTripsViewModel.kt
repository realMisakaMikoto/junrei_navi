package cn.anitabi.navigator.ui.trips

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import cn.anitabi.navigator.data.repository.SavedTour
import cn.anitabi.navigator.data.repository.TourRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SavedTripsState(
    val trips: List<SavedTour> = emptyList(),
    val loading: Boolean = false,
    val failed: Boolean = false,
    val loaded: Boolean = false,
)

/** Saved trips for the "我的行程" card layer. Reads only; it never writes a trip. */
class SavedTripsViewModel(private val load: suspend () -> List<SavedTour>) : ViewModel() {
    private val mutableState = MutableStateFlow(SavedTripsState())
    val state: StateFlow<SavedTripsState> = mutableState.asStateFlow()
    private var job: Job? = null

    /** Reloads; a newer call replaces an older one so results never arrive out of order. */
    fun refresh() {
        job?.cancel()
        mutableState.update { it.copy(loading = true, failed = false) }
        job = viewModelScope.launch {
            try {
                val trips = load()
                mutableState.update { SavedTripsState(trips = trips, loaded = true) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(loading = false, failed = true, loaded = true) }
            }
        }
    }

    class Factory(private val repository: TourRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = SavedTripsViewModel(repository::getSavedTours) as T
    }
}
