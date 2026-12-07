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
import com.movie.tmdb.app.model.Movie
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.random.Random

/** A saved film plus where it streams, as of the last check (null: not checked yet). */
data class WatchlistItem(
    val movie: Movie,
    val streaming: List<StreamingProvider>?,
    /** The subset of [streaming] the user subscribes to. */
    val onMyServices: List<StreamingProvider>
)

data class WatchlistUiState(
    val toWatch: List<WatchlistItem> = emptyList(),
    val watched: List<WatchlistItem> = emptyList(),
    val hasServices: Boolean = false,
    val loaded: Boolean = false
)

class WatchlistViewModel(
    private val repository: MovieRepository,
    settings: SettingsStore,
    private val random: Random = Random.Default
) : ViewModel() {

    val uiState: StateFlow<WatchlistUiState> = combine(
        repository.observeToWatch(),
        repository.observeWatched(),
        settings.region,
        settings.serviceIds
    ) { toWatch, watched, region, services ->
        WatchlistUiState(
            toWatch = toWatch.map { it.toItem(region, services) },
            watched = watched.map { it.toItem(region, services) },
            hasServices = services.isNotEmpty(),
            loaded = true
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WatchlistUiState())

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
        viewModelScope.launch { repository.setWatched(movie, watched) }
    }

    fun remove(movie: Movie) {
        viewModelScope.launch { repository.removeFromWatchlist(movie.id) }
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
        streaming = streaming,
        onMyServices = streaming.orEmpty().filter { it.id in services }
    )
}
