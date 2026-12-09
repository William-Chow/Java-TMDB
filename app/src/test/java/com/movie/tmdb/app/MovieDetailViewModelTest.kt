package com.movie.tmdb.app

import com.movie.tmdb.app.data.ConnectivityChecker
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.ui.MovieDetailViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class MovieDetailViewModelTest {

    @get:Rule
    val dispatcherRule = MainDispatcherRule()

    private val api = FakeApi()
    private val movieDao = FakeMovieDao()
    private val watchlistDao = FakeWatchlistDao()
    private val settings = FakeSettings(region = "MY")
    private var online = true
    private var language = "en-US"

    private fun viewModel(): MovieDetailViewModel {
        val repository = MovieRepository(
            api, movieDao, watchlistDao, settings, apiKey = "test-key", now = { 1L }, language = { language }
        )
        return MovieDetailViewModel(repository, ConnectivityChecker { online }, settings)
    }

    @Test
    fun `loads the requested movie`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.detailResponse = { movie(42, "Alien") }

        val vm = viewModel()
        vm.load(42)
        advanceUntilIdle()

        assertEquals("Alien", vm.uiState.value.movie?.title)
        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `a missing movie id reports an error instead of calling the api`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            val vm = viewModel()
            vm.load(0)
            advanceUntilIdle()

            assertTrue(api.detailCalls.isEmpty())
            assertEquals(R.string.error_generic, vm.uiState.value.errorMessage)
        }

    @Test
    fun `offline reports no connection without calling the api`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            online = false

            val vm = viewModel()
            vm.load(42)
            advanceUntilIdle()

            assertTrue(api.detailCalls.isEmpty())
            assertEquals(R.string.error_no_internet, vm.uiState.value.errorMessage)
        }

    @Test
    fun `retry recovers after a network failure`() = runTest(dispatcherRule.dispatcher.scheduler) {
        var fail = true
        api.detailResponse = { if (fail) throw IOException("boom") else movie(42, "Alien") }

        val vm = viewModel()
        vm.load(42)
        advanceUntilIdle()
        assertEquals(R.string.error_network, vm.uiState.value.errorMessage)

        fail = false
        vm.retry()
        advanceUntilIdle()

        assertEquals("Alien", vm.uiState.value.movie?.title)
        assertNull(vm.uiState.value.errorMessage)
    }

    @Test
    fun `watchlist state reflects the store both ways`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.detailResponse = { movie(42, "Alien") }

        val vm = viewModel()
        vm.load(42)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSaved)

        vm.toggleWatchlist()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isSaved)
        assertFalse(vm.uiState.value.isWatched)

        vm.setWatched(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isWatched)

        vm.toggleWatchlist()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSaved)
    }

    @Test
    fun `saving records today's services as the baseline`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.detailResponse = { movie(42, "Alien").copy(watchProviders = providersIn("MY", provider(8, "Netflix"))) }

        val vm = viewModel()
        vm.load(42)
        advanceUntilIdle()
        assertEquals(listOf(8), vm.uiState.value.providers?.streaming?.map { it.id })

        vm.toggleWatchlist()
        advanceUntilIdle()

        val saved = watchlistDao.rows.value.single()
        assertEquals("MY", saved.streamingRegion)
        assertEquals(listOf(8), com.movie.tmdb.app.data.StreamingSnapshot.decode(saved.streaming)?.map { it.id })
    }

    @Test
    fun `only the first save asks for the notification permission`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.detailResponse = { movie(it) }
        val vm = viewModel()
        val events = mutableListOf<com.movie.tmdb.app.ui.DetailEvent>()
        val collector = backgroundScope.launch { vm.events.collect { events += it } }

        vm.load(1)
        advanceUntilIdle()
        vm.toggleWatchlist()
        advanceUntilIdle()
        vm.toggleWatchlist() // removed: no event
        advanceUntilIdle()
        vm.toggleWatchlist()
        advanceUntilIdle()

        assertEquals(
            listOf(
                com.movie.tmdb.app.ui.DetailEvent.Saved(askNotifications = true),
                com.movie.tmdb.app.ui.DetailEvent.Saved(askNotifications = false)
            ),
            events
        )
        collector.cancel()
    }

    @Test
    fun `an untranslated overview falls back to English`() = runTest(dispatcherRule.dispatcher.scheduler) {
        language = "es-AR"
        val alien: suspend (Int, String) -> Movie = { id, lang ->
            movie(id, "Alien").copy(overview = if (lang == "es-AR") "" else "In space no one can hear you scream.")
        }
        api.detailResponseIn = alien
        api.basicResponseIn = alien

        val vm = viewModel()
        vm.load(42)
        advanceUntilIdle()

        assertEquals("In space no one can hear you scream.", vm.uiState.value.movie?.overview)
        // The full page in Spanish, then only the plain English record for its overview.
        assertEquals(listOf(42 to "es-AR"), api.detailCalls)
        assertEquals(listOf(42), api.basicCalls)
    }
}
