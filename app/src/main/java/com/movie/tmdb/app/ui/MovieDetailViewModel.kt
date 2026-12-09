package com.movie.tmdb.app.ui

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.movie.tmdb.app.R
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.data.ArmedReminder
import com.movie.tmdb.app.data.ConnectivityChecker
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.Release
import com.movie.tmdb.app.data.Reminders
import com.movie.tmdb.app.data.SettingsStore
import com.movie.tmdb.app.data.WatchlistEntity
import com.movie.tmdb.app.model.MediaType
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
    /** The saved row, if the title is on the watchlist: rating, note, reminder. */
    val entry: WatchlistEntity? = null,
    val region: String = "",
    val myServices: Set<Int> = emptySet(),
    val today: String = "",
    @param:StringRes val errorMessage: Int? = null
) {
    val isSaved: Boolean get() = entry != null
    val isWatched: Boolean get() = entry?.watchedAt != null

    /** Where to watch in the user's country; null when TMDB has nothing for it. */
    val providers: RegionProviders? get() = movie?.watchProviders?.results?.get(region)

    /** Releases still to come in the user's country: cinema, rent/buy, a new season. */
    val upcoming: List<Release>
        get() = movie?.let { Reminders.releases(it, region).filter { r -> r.date >= today } }.orEmpty()

    /** The reminder that's on, if any. */
    val reminder: ArmedReminder? get() = entry?.remindKind?.let { ArmedReminder(it, entry.remindOn) }

    /** "Remind me" has something to wait for. */
    val canRemind: Boolean
        get() = movie?.let { Reminders.arm(it, region, today) != null } == true
}

sealed interface DetailEvent {
    /** Saved to "to watch". [askNotifications]: first save on Android 13+, ask for the permission. */
    data class Saved(val askNotifications: Boolean) : DetailEvent

    /** A reminder was set: for [date], or (null) for a series' next season whenever it's dated. */
    data class ReminderSet(val date: String?, val askNotifications: Boolean) : DetailEvent

    /** Just marked watched: offer the rating sheet. */
    data object AskReview : DetailEvent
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

    private var type = MediaType.MOVIE
    private var movieId = 0
    private var job: Job? = null
    private var stateJob: Job? = null

    /** Safe to call on every recomposition; only the first call for a given title fetches. */
    fun load(type: MediaType, movieId: Int) {
        if (this.type == type && this.movieId == movieId && (job?.isActive == true || _uiState.value.movie != null)) return
        this.type = type
        this.movieId = movieId

        stateJob?.cancel()
        stateJob = viewModelScope.launch {
            combine(repository.observeEntry(type, movieId), settings.region, settings.serviceIds) { entry, region, services ->
                Triple(entry, region, services)
            }.collect { (entry, region, services) ->
                _uiState.update {
                    it.copy(entry = entry, region = region, myServices = services, today = repository.today())
                }
            }
        }

        retry()
    }

    /** Kept for films-only callers. */
    fun load(movieId: Int) = load(MediaType.MOVIE, movieId)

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
                val movie = repository.titleDetail(type, id)
                _uiState.update { it.copy(movie = movie, isLoading = false, errorMessage = null, today = repository.today()) }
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
            if (saved) _events.trySend(DetailEvent.Saved(askNotifications = firstAsk()))
        }
    }

    fun setWatched(watched: Boolean) {
        val movie = _uiState.value.movie ?: return
        viewModelScope.launch {
            repository.setWatched(movie, watched)
            if (watched) _events.trySend(DetailEvent.AskReview)
        }
    }

    fun saveReview(rating: Int?, note: String?, watchedAt: Long) {
        val movie = _uiState.value.movie ?: return
        viewModelScope.launch { repository.saveReview(movie, rating, note, watchedAt) }
    }

    fun toggleReminder() {
        val state = _uiState.value
        val movie = state.movie ?: return
        viewModelScope.launch {
            if (state.reminder != null) {
                repository.setReminder(movie, on = false)
            } else {
                val armed = repository.setReminder(movie, on = true, streaming = state.providers?.streaming.orEmpty())
                if (armed != null) _events.trySend(DetailEvent.ReminderSet(armed.date, askNotifications = firstAsk()))
            }
        }
    }

    /** The notification permission is asked once, at the first save or reminder. */
    private fun firstAsk(): Boolean {
        val ask = !settings.notificationPermissionAsked
        if (ask) settings.notificationPermissionAsked = true
        return ask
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
