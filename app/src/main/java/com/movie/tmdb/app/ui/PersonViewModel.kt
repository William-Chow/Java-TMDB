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
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.Person
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One title in someone's career, with what they did on it ("as Ripley", "Director"). */
data class PersonCredit(val movie: Movie, val roles: List<String>)

data class PersonUiState(
    val person: Person? = null,
    val credits: List<PersonCredit> = emptyList(),
    val isLoading: Boolean = false,
    /** Films only, series only, or (null) both. */
    val filter: MediaType? = null,
    val watchStates: Map<String, Boolean> = emptyMap(),
    @param:StringRes val errorMessage: Int? = null
) {
    val hasBothTypes: Boolean get() = credits.map { it.movie.type }.distinct().size > 1
    val shown: List<PersonCredit>
        get() = if (filter == null || !hasBothTypes) credits else credits.filter { it.movie.type == filter }
}

class PersonViewModel(
    private val repository: MovieRepository,
    private val connectivity: ConnectivityChecker
) : ViewModel() {

    private val _uiState = MutableStateFlow(PersonUiState())
    val uiState = _uiState.asStateFlow()

    private var personId = 0
    private var job: Job? = null

    init {
        viewModelScope.launch {
            repository.observeWatchStates().collect { states -> _uiState.update { it.copy(watchStates = states) } }
        }
    }

    fun load(id: Int) {
        if (personId == id && (job?.isActive == true || _uiState.value.person != null)) return
        personId = id
        retry()
    }

    fun retry() {
        val id = personId
        job?.cancel()
        job = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            if (!connectivity.isOnline()) {
                _uiState.update { it.copy(isLoading = false, errorMessage = R.string.error_no_internet) }
                return@launch
            }
            try {
                val person = repository.person(id)
                _uiState.update { it.copy(person = person, credits = creditsOf(person), isLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is java.io.IOException) R.string.error_network else R.string.error_generic
                _uiState.update { it.copy(isLoading = false, errorMessage = message) }
            }
        }
    }

    fun setFilter(type: MediaType?) = _uiState.update { it.copy(filter = type) }

    fun toggleWatchlist(movie: Movie) {
        viewModelScope.launch { repository.toggleWatchlist(movie) }
    }

    companion object {
        /** Talk shows, news and reality TV: guest spots that would bury the real work. */
        private val APPEARANCE_GENRES = setOf(10767, 10763, 10764)

        /** "Self", "Himself (voice)"…: documentaries and award shows, not their work. */
        private val SELF = Regex("""^(self|himself|herself|themselves)\b""", RegexOption.IGNORE_CASE)

        /** Crew jobs worth listing: the ones people look someone up for. */
        private val CREW_JOBS = setOf("Director", "Screenplay", "Writer", "Creator", "Novel", "Story", "Original Music Composer")

        /**
         * Everything they acted in or made, each title once with all its roles, best known first
         * (most TMDB votes), so someone's page opens on what they're famous for.
         */
        fun creditsOf(person: Person): List<PersonCredit> {
            val cast = person.credits?.cast.orEmpty()
                .filter { credit -> credit.allGenreIds.none { it in APPEARANCE_GENRES } }
                .filterNot { credit -> credit.character?.trim()?.let(SELF::containsMatchIn) == true }
                .map { it.withType(it.type) to it.character?.takeIf { c -> c.isNotBlank() } }
            val crew = person.credits?.crew.orEmpty()
                .filter { it.job in CREW_JOBS }
                .map { it.withType(it.type) to it.job }
            val byKey = LinkedHashMap<String, Pair<Movie, MutableList<String>>>()
            for ((movie, role) in cast + crew) {
                if (movie.id == 0) continue
                val entry = byKey.getOrPut(movie.key) { movie to mutableListOf() }
                if (role != null && role !in entry.second) entry.second += role
            }
            return byKey.values
                .map { (movie, roles) -> PersonCredit(movie, roles) }
                .sortedWith(
                    compareByDescending<PersonCredit> { it.movie.voteCount }
                        .thenByDescending { it.movie.releaseDate.orEmpty() }
                )
        }

        val Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as TmdbApplication
                PersonViewModel(app.container.repository, app.container.connectivity)
            }
        }
    }
}
