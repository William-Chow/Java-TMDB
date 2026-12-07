package com.movie.tmdb.app.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.movie.tmdb.app.R
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.data.ConnectivityChecker
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.SettingsStore
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.RegionProviders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MovieDetailUiState(
    val movie: Movie? = null,
    val isLoading: Boolean = false,
    val isSaved: Boolean = false,
    val isWatched: Boolean = false,
    val region: String = "",
    val myServices: Set<Int> = emptySet(),
    @param:StringRes val errorMessage: Int? = null
) {
    /** Where to watch in the user's country; null when TMDB has nothing for it. */
    val providers: RegionProviders? get() = movie?.watchProviders?.results?.get(region)
}

sealed interface DetailEvent {
    /** Saved to "to watch". [askNotifications]: first save on Android 13+, ask for the permission. */
    data class Saved(val askNotifications: Boolean) : DetailEvent
}

class MovieDetailViewModel(
    private val repository: MovieRepository,
    private val connectivity: ConnectivityChecker,
    private val settings: SettingsStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(MovieDetailUiState())
    val uiState = _uiState.asStateFlow()

    private val _events = Channel<DetailEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var movieId = 0
    private var job: Job? = null
    private var stateJob: Job? = null

    /** Safe to call on every recomposition; only the first call for a given id fetches. */
    fun load(movieId: Int) {
        if (this.movieId == movieId && (job?.isActive == true || _uiState.value.movie != null)) return
        this.movieId = movieId

        stateJob?.cancel()
        stateJob = viewModelScope.launch {
            combine(repository.observeWatchStates(), settings.region, settings.serviceIds) { states, region, services ->
                Triple(states[movieId], region, services)
            }.collect { (watched, region, services) ->
                _uiState.update {
                    it.copy(
                        isSaved = watched != null,
                        isWatched = watched == true,
                        region = region,
                        myServices = services
                    )
                }
            }
        }

        retry()
    }

    fun retry() {
        val id = movieId
        if (id == 0) {
            _uiState.update { it.copy(isLoading = false, errorMessage = R.string.error_generic) }
            return
        }

        job?.cancel()
        job = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }

            if (!connectivity.isOnline()) {
                _uiState.update { it.copy(isLoading = false, errorMessage = R.string.error_no_internet) }
                return@launch
            }

            try {
                val movie = repository.movieDetail(id)
                _uiState.update { it.copy(movie = movie, isLoading = false, errorMessage = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message =
                    if (e is java.io.IOException) R.string.error_network else R.string.error_generic
                _uiState.update { it.copy(isLoading = false, errorMessage = message) }
            }
        }
    }

    fun toggleWatchlist() {
        val state = _uiState.value
        val movie = state.movie ?: return
        viewModelScope.launch {
            // Today's services are the baseline, so only a later change notifies.
            val saved = repository.toggleWatchlist(movie, state.providers?.streaming.orEmpty())
            if (saved) {
                val ask = !settings.notificationPermissionAsked
                if (ask) settings.notificationPermissionAsked = true
                _events.trySend(DetailEvent.Saved(askNotifications = ask))
            }
        }
    }

    fun setWatched(watched: Boolean) {
        val movie = _uiState.value.movie ?: return
        viewModelScope.launch { repository.setWatched(movie, watched) }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as TmdbApplication
                MovieDetailViewModel(app.container.repository, app.container.connectivity, app.container.settings)
            }
        }
    }
}
