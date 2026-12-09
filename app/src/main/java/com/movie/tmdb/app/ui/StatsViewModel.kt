package com.movie.tmdb.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.Stats
import com.movie.tmdb.app.data.YearStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

data class StatsUiState(
    val years: List<Int> = emptyList(),
    val stats: YearStats? = null,
    /** TMDB's genre names in the user's language; ours stand in while offline. */
    val genreNames: Map<Int, String> = emptyMap(),
    /** Running times and genres of older entries are being looked up. */
    val isFilling: Boolean = false
)

class StatsViewModel(
    private val repository: MovieRepository,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() }
) : ViewModel() {

    private val currentYear = LocalDate.now(zone()).year
    private val year = MutableStateFlow(currentYear)
    private val genreNames = MutableStateFlow<Map<Int, String>>(emptyMap())
    private val filling = MutableStateFlow(false)
    private val filled = mutableSetOf<Int>()

    val uiState: StateFlow<StatsUiState> = combine(
        repository.observeWatched(), year, genreNames, filling
    ) { watched, selected, names, isFilling ->
        StatsUiState(
            years = Stats.years(watched, currentYear, zone()),
            stats = Stats.forYear(watched, selected, zone()),
            genreNames = names,
            isFilling = isFilling
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StatsUiState())

    init {
        viewModelScope.launch {
            try {
                genreNames.value = repository.genreNames()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline: the page uses its own labels for the common genres.
            }
        }
        fill(currentYear)
    }

    fun selectYear(selected: Int) {
        year.value = selected
        fill(selected)
    }

    /** Titles saved from a list or imported lack running times; look them up once per year shown. */
    private fun fill(target: Int) {
        if (!filled.add(target)) return
        viewModelScope.launch {
            filling.value = true
            try {
                val from = LocalDate.of(target, 1, 1).atStartOfDay(zone()).toInstant().toEpochMilli()
                val to = LocalDate.of(target + 1, 1, 1).atStartOfDay(zone()).toInstant().toEpochMilli()
                repository.fillMissingDetails(from, to)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                filled.remove(target) // Try again next time the year is picked.
            } finally {
                filling.value = false
            }
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as TmdbApplication
                StatsViewModel(app.container.repository)
            }
        }
    }
}
