package com.movie.tmdb.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.SettingsStore
import com.movie.tmdb.app.data.StreamingProvider
import com.movie.tmdb.app.data.StreamingSnapshot
import com.movie.tmdb.app.data.WatchlistEntity
import com.movie.tmdb.app.data.toMovie
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.random.Random

/** A saved title plus where it streams, as of the last check (null: not checked yet). */
data class WatchlistItem(
    val movie: Movie,
    /** The user's stars (half stars, 1–10), for watched titles. */
    val rating: Int? = null,
    /** A release reminder is on: for this day (yyyy-MM-dd), or undated for a next season. */
    val reminder: Boolean = false,
    val reminderOn: String? = null,
    val streaming: List<StreamingProvider>?,
    /** The subset of [streaming] the user subscribes to. */
    val onMyServices: List<StreamingProvider>,
    /** When [streaming] was checked; the badge says so once it is more than a day old. */
    val checkedAt: Long? = null
)

data class WatchlistUiState(
    val toWatch: List<WatchlistItem> = emptyList(),
    val watched: List<WatchlistItem> = emptyList(),
    val hasServices: Boolean = false,
    val loaded: Boolean = false,
    /** Films only, series only, or (null) both. */
    val filter: MediaType? = null,
    /** The list holds both films and series, so the filter is worth showing. */
    val hasBothTypes: Boolean = false
)

class WatchlistViewModel(
    private val repository: MovieRepository,
    settings: SettingsStore,
    private val random: Random = Random.Default
) : ViewModel() {

    private val filter = MutableStateFlow<MediaType?>(null)

    /** A title just marked watched: the screen offers the rating sheet for it. */
    private val _reviewRequests = Channel<Movie>(Channel.BUFFERED)
    val reviewRequests = _reviewRequests.receiveAsFlow()

    val uiState: StateFlow<WatchlistUiState> = combine(
        repository.observeToWatch(),
        repository.observeWatched(),
        settings.region,
        settings.serviceIds,
        filter
    ) { toWatch, watched, region, services, only ->
        val types = (toWatch + watched).mapTo(HashSet()) { it.type }
        val shown = if (types.size > 1) only else null
        WatchlistUiState(
            toWatch = toWatch.filter { shown == null || it.type == shown }.map { it.toItem(region, services) },
            watched = watched.filter { shown == null || it.type == shown }.map { it.toItem(region, services) },
            hasServices = services.isNotEmpty(),
            loaded = true,
            filter = shown,
            hasBothTypes = types.size > 1
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WatchlistUiState())

    fun setFilter(type: MediaType?) {
        filter.value = type
    }

    /**
     * "Pick one for me": a random film from "to watch", from those on the user's services when
     * there are any, else from everything streaming, else from the whole list.
     */
    fun pick(): Movie? {
        val items = uiState.value.toWatch
        val pool = items.filter { it.onMyServices.isNotEmpty() }.ifEmpty {
            items.filter { !it.streaming.isNullOrEmpty() }
        }.ifEmpty { items }
        return pool.takeIf { it.isNotEmpty() }?.let { it[random.nextInt(it.size)].movie }
    }

    fun setWatched(movie: Movie, watched: Boolean) {
        viewModelScope.launch {
            repository.setWatched(movie, watched)
            if (watched) _reviewRequests.trySend(movie)
        }
    }

    fun saveReview(movie: Movie, rating: Int?, note: String?, watchedAt: Long) {
        viewModelScope.launch { repository.saveReview(movie, rating, note, watchedAt) }
    }

    fun remove(movie: Movie) {
        viewModelScope.launch { repository.removeFromWatchlist(movie) }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as TmdbApplication
                WatchlistViewModel(app.container.repository, app.container.settings)
            }
        }
    }
}

private fun WatchlistEntity.toItem(region: String, services: Set<Int>): WatchlistItem {
    // A snapshot taken for another country says nothing about this one.
    val streaming = StreamingSnapshot.decode(streaming).takeIf { streamingRegion == region }
    return WatchlistItem(
        movie = toMovie(),
        rating = myRating,
        reminder = remindKind != null,
        reminderOn = remindOn,
        streaming = streaming,
        onMyServices = streaming.orEmpty().filter { it.id in services },
        checkedAt = streamingCheckedAt.takeIf { streaming != null }
    )
}
