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
import com.movie.tmdb.app.model.Provider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The services TMDB lists for the user's country, loaded when the picker opens. */
data class ServicesState(
    val region: String = "",
    val providers: List<Provider> = emptyList(),
    val isLoading: Boolean = false,
    @param:StringRes val error: Int? = null
)

class SettingsViewModel(
    private val repository: MovieRepository,
    private val connectivity: ConnectivityChecker,
    val settings: SettingsStore
) : ViewModel() {

    private val _services = MutableStateFlow(ServicesState())
    val services: StateFlow<ServicesState> = _services.asStateFlow()

    private var loadJob: Job? = null

    fun loadServices() {
        val region = settings.region.value
        val current = _services.value
        if (current.region == region && (current.providers.isNotEmpty() || loadJob?.isActive == true)) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _services.value = ServicesState(region = region, isLoading = true)
            if (!connectivity.isOnline()) {
                _services.update { it.copy(isLoading = false, error = R.string.error_no_internet) }
                return@launch
            }
            try {
                val providers = repository.providersInRegion()
                _services.update { it.copy(providers = providers, isLoading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is java.io.IOException) R.string.error_network else R.string.error_generic
                _services.update { it.copy(isLoading = false, error = message) }
            }
        }
    }

    fun retryServices() {
        _services.value = ServicesState()
        loadServices()
    }

    fun setRegion(region: String) = settings.setRegion(region)

    fun setServices(ids: Set<Int>) = settings.setServiceIds(ids)

    fun setAlertsEnabled(enabled: Boolean) = settings.setAlertsEnabled(enabled)

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as TmdbApplication
                SettingsViewModel(app.container.repository, app.container.connectivity, app.container.settings)
            }
        }
    }
}
