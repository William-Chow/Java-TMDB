package com.movie.tmdb.app.ui

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.movie.tmdb.app.R
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.data.ConnectivityChecker
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.SettingsStore
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.MovieCategory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MovieListUiState(
    /** Films or series: every tab, the search and the genres follow it. */
    val mediaType: MediaType = MediaType.MOVIE,
    val tab: MovieCategory = MovieCategory.POPULAR,
    val query: String = "",
    val movies: List<Movie> = emptyList(),
    /**
     * The tab [movies] were loaded for. [tab] changes on the tap, but the new tab's rows land a
     * little later; until then this still names the old tab, so the grid can tell them apart.
     */
    val moviesTab: MovieCategory = tab,
    /** Like [moviesTab], for the films/series switch. */
    val moviesType: MediaType = mediaType,
    /** Saved titles: [Movie.key] → watched? */
    val watchStates: Map<String, Boolean> = emptyMap(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    /** The last next-page request failed; the grid offers a retry in place of the spinner. */
    val loadMoreFailed: Boolean = false,
    /** Set only when the list is empty and reloading is the way out. */
    @param:StringRes val fatalError: Int? = null,
    val canLoadMore: Boolean = false,
    val isSearchResult: Boolean = false,
    /** "On my services" before any service was picked: the screen offers the picker instead. */
    val needsServices: Boolean = false,
    /** The genre "On my services" is narrowed to (a TMDB genre id), or null for all. */
    val genreId: Int? = null
)

/** What the list is currently showing; derived from the selected tab and the search box. */
private sealed interface Mode {
    /** [cacheKey] carries the country, language, services and genre, so changing one reloads. */
    data class Category(
        val category: MovieCategory,
        val cacheKey: String,
        val genreId: Int? = null,
        val type: MediaType = MediaType.MOVIE
    ) : Mode
    data class Search(val query: String, val type: MediaType = MediaType.MOVIE) : Mode
    data object NeedsServices : Mode
}

/** Which list is picked: films or series, and the tab. */
private data class Browse(val type: MediaType, val tab: MovieCategory)

@OptIn(FlowPreview::class)
class MovieListViewModel(
    private val repository: MovieRepository,
    private val connectivity: ConnectivityChecker,
    private val settings: SettingsStore,
    /** Keeps the tab, search and genre when Android kills the app in the background. */
    private val savedState: SavedStateHandle
) : ViewModel() {

    private val initialType = MediaType.from(savedState.get<String>(KEY_TYPE))

    /** Someone who told us their services wants those first; everyone else starts on Popular. */
    private val initialTab =
        savedState.get<String>(KEY_TAB)?.let { name -> MovieCategory.entries.firstOrNull { it.name == name } }
            ?.counterpartFor(initialType)
            ?: if (settings.serviceIds.value.isEmpty()) MovieCategory.POPULAR else MovieCategory.ON_MY_SERVICES

    private val initialQuery = savedState.get<String>(KEY_QUERY).orEmpty()
    private val initialGenre = savedState.get<Int>(KEY_GENRE)

    private val _uiState = MutableStateFlow(
        MovieListUiState(
            mediaType = initialType,
            moviesType = initialType,
            tab = initialTab,
            moviesTab = initialTab,
            query = initialQuery,
            genreId = initialGenre
        )
    )
    val uiState = _uiState.asStateFlow()

    /** Failures that happen while results are already on screen; surfaced as a snackbar. */
    private val _messages = Channel<Int>(Channel.BUFFERED)
    val messages = _messages.receiveAsFlow()

    private val tabs = MutableStateFlow(Browse(initialType, initialTab))
    private val queries = MutableStateFlow(initialQuery)
    private val genres = MutableStateFlow(initialGenre)

    private var mode: Mode = Mode.NeedsServices
    private var page = 1
    private var totalPages = 1
    private var observeJob: Job? = null
    private var firstPageJob: Job? = null
    private var loadMoreJob: Job? = null
    /** The grid asked for more while a first page was loading; served once that page lands. */
    private var loadMorePending = false

    init {
        viewModelScope.launch {
            repository.observeWatchStates().collect { states ->
                _uiState.update { it.copy(watchStates = states) }
            }
        }

        viewModelScope.launch {
            val searchTerms = queries
                .map { it.trim() }
                .map { if (it.length < MIN_QUERY_LENGTH) "" else it }
                // Falling back to the browsing list is instant; only real searches wait.
                .debounce { if (it.isEmpty()) 0L else SEARCH_DEBOUNCE_MS }
                .distinctUntilChanged()

            combine(tabs, searchTerms, settings.region, settings.serviceIds, genres) { (type, tab), term, _, services, genre ->
                when {
                    term.isNotEmpty() -> Mode.Search(term, type)
                    tab == MovieCategory.ON_MY_SERVICES && services.isEmpty() -> Mode.NeedsServices
                    tab == MovieCategory.ON_MY_SERVICES ->
                        Mode.Category(tab, repository.cacheKey(tab, genre, type), genre, type)
                    else -> Mode.Category(tab, repository.cacheKey(tab, type = type), type = type)
                }
            }
                .distinctUntilChanged()
                .collect(::switchTo)
        }
    }

    fun onQueryChange(query: String) {
        _uiState.update { it.copy(query = query) }
        queries.value = query
        savedState[KEY_QUERY] = query
    }

    fun onTabSelected(tab: MovieCategory) {
        _uiState.update { it.copy(tab = tab) }
        tabs.update { it.copy(tab = tab) }
        savedState[KEY_TAB] = tab.name
    }

    /** Switches between films and series, landing on the matching tab; genres start over. */
    fun onMediaTypeSelected(type: MediaType) {
        if (type == _uiState.value.mediaType) return
        val tab = _uiState.value.tab.counterpartFor(type)
        _uiState.update { it.copy(mediaType = type, tab = tab, genreId = null) }
        genres.value = null
        tabs.value = Browse(type, tab)
        savedState[KEY_TYPE] = type.path
        savedState[KEY_TAB] = tab.name
        savedState[KEY_GENRE] = null
    }

    /** Narrows "On my services" to one genre; null shows every genre again. */
    fun onGenreSelected(genreId: Int?) {
        _uiState.update { it.copy(genreId = genreId) }
        genres.value = genreId
        savedState[KEY_GENRE] = genreId
    }

    fun retry() = switchTo(mode)

    fun refresh() {
        when (val current = mode) {
            Mode.NeedsServices -> Unit
            is Mode.Category -> startFirstPage(current, refreshing = true)
            is Mode.Search -> startFirstPage(current, refreshing = true)
        }
    }

    fun toggleWatchlist(movie: Movie) {
        viewModelScope.launch { repository.toggleWatchlist(movie) }
    }

    fun loadNextPage() {
        // A first page in flight resets paging when it lands, so a page fetched now would be
        // discarded or leave a gap behind page 1. Remember the request and serve it afterwards.
        if (firstPageJob?.isActive == true) {
            loadMorePending = true
            return
        }
        val state = _uiState.value
        if (state.isLoading || state.isLoadingMore || !state.canLoadMore) return
        if (loadMoreJob?.isActive == true) return

        startNextPage()
    }

    private fun startNextPage() {
        val current = mode
        val next = page + 1
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true, loadMoreFailed = false) }
            try {
                val more = when (current) {
                    is Mode.Category -> {
                        // Written through to Room; the cache Flow delivers the new rows.
                        totalPages = repository.loadCategoryPage(
                            current.category, current.cacheKey, next, current.genreId, current.type
                        )
                        emptyList()
                    }

                    is Mode.Search -> {
                        val result = repository.search(current.query, next, current.type)
                        totalPages = result.totalPages
                        result.results.orEmpty()
                    }

                    Mode.NeedsServices -> emptyList()
                }
                if (current != mode) return@launch
                page = next
                _uiState.update {
                    it.copy(
                        movies = if (more.isEmpty()) it.movies else (it.movies + more).distinctBy(Movie::key),
                        isLoadingMore = false,
                        canLoadMore = next < totalPages
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current != mode) return@launch
                _uiState.update { it.copy(isLoadingMore = false, loadMoreFailed = true) }
                _messages.trySend(e.toMessageRes())
            }
        }
    }

    private fun switchTo(next: Mode) {
        mode = next
        observeJob?.cancel()
        firstPageJob?.cancel()
        cancelLoadMore()
        loadMorePending = false
        page = 1
        totalPages = 1

        _uiState.update {
            it.copy(
                fatalError = null,
                canLoadMore = false,
                isSearchResult = next is Mode.Search,
                needsServices = next is Mode.NeedsServices
            )
        }

        when (next) {
            Mode.NeedsServices -> _uiState.update {
                it.copy(
                    movies = emptyList(),
                    moviesTab = MovieCategory.ON_MY_SERVICES,
                    moviesType = it.mediaType,
                    isLoading = false,
                    isRefreshing = false
                )
            }

            is Mode.Category -> {
                // Room is the source of truth here, so cached rows paint before the network answers.
                observeJob = viewModelScope.launch {
                    repository.observeCategory(next.cacheKey).collect { cached ->
                        _uiState.update { it.copy(movies = cached, moviesTab = next.category, moviesType = next.type) }
                    }
                }
                startFirstPage(next, refreshing = false)
            }

            is Mode.Search -> {
                _uiState.update { it.copy(movies = emptyList(), moviesTab = it.tab, moviesType = next.type) }
                startFirstPage(next, refreshing = false)
            }
        }
    }

    private fun startFirstPage(target: Mode, refreshing: Boolean) {
        firstPageJob?.cancel()
        cancelLoadMore()
        firstPageJob = viewModelScope.launch { loadFirstPage(target, refreshing) }
    }

    /** A cancelled next-page job rethrows before its own cleanup runs, so its flags are reset here. */
    private fun cancelLoadMore() {
        loadMoreJob?.cancel()
        _uiState.update { it.copy(isLoadingMore = false, loadMoreFailed = false) }
    }

    /**
     * Cancelling [firstPageJob] cancels the in-flight HTTP call, so a slow response for
     * "ab" can no longer overwrite the results already rendered for "abc".
     */
    private suspend fun loadFirstPage(target: Mode, refreshing: Boolean) {
        val hasContentAlready = when (target) {
            is Mode.Category -> repository.cachedCount(target.cacheKey) > 0
            // switchTo clears results before a new search, so anything here is being refreshed.
            is Mode.Search -> _uiState.value.movies.isNotEmpty()
            Mode.NeedsServices -> false
        }
        _uiState.update {
            it.copy(
                isLoading = !refreshing && !hasContentAlready,
                isRefreshing = refreshing,
                fatalError = null
            )
        }

        if (!connectivity.isOnline()) {
            finishFirstPage(target, hasContentAlready, R.string.error_no_internet)
            return
        }

        try {
            when (target) {
                is Mode.Category -> {
                    totalPages = repository.loadCategoryPage(target.category, target.cacheKey, 1, target.genreId, target.type)
                    if (target != mode) return
                    _uiState.update {
                        it.copy(isLoading = false, isRefreshing = false, fatalError = null, canLoadMore = 1 < totalPages)
                    }
                }

                is Mode.Search -> {
                    val result = repository.search(target.query, 1, target.type)
                    if (target != mode) return
                    totalPages = result.totalPages
                    _uiState.update {
                        it.copy(
                            movies = result.results.orEmpty().distinctBy(Movie::key),
                            isLoading = false,
                            isRefreshing = false,
                            fatalError = null,
                            canLoadMore = 1 < totalPages
                        )
                    }
                }

                Mode.NeedsServices -> Unit
            }
            page = 1
            if (loadMorePending) {
                loadMorePending = false
                if (_uiState.value.canLoadMore) startNextPage()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (target != mode) return
            finishFirstPage(target, hasContentAlready, e.toMessageRes())
        }
    }

    /** With cached rows on screen a failure is a snackbar; with nothing to show it takes over the screen. */
    private fun finishFirstPage(target: Mode, hasContentAlready: Boolean, @StringRes message: Int) {
        if (target != mode) return
        loadMorePending = false
        if (hasContentAlready) {
            _uiState.update { it.copy(isLoading = false, isRefreshing = false) }
            _messages.trySend(message)
        } else {
            _uiState.update {
                it.copy(
                    movies = if (target is Mode.Search) emptyList() else it.movies,
                    isLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    fatalError = message,
                    canLoadMore = false
                )
            }
        }
    }

    @StringRes
    private fun Throwable.toMessageRes(): Int =
        if (this is java.io.IOException) R.string.error_network else R.string.error_generic

    companion object {
        const val MIN_QUERY_LENGTH = 2
        const val SEARCH_DEBOUNCE_MS = 300L

        private const val KEY_TAB = "tab"
        private const val KEY_QUERY = "query"
        private const val KEY_GENRE = "genre"
        private const val KEY_TYPE = "type"

        val Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as TmdbApplication
                MovieListViewModel(
                    app.container.repository,
                    app.container.connectivity,
                    app.container.settings,
                    createSavedStateHandle()
                )
            }
        }
    }
}
