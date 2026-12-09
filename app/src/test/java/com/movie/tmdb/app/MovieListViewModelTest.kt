package com.movie.tmdb.app

import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.ConnectivityChecker
import com.movie.tmdb.app.data.toCacheEntity
import androidx.lifecycle.SavedStateHandle
import com.movie.tmdb.app.model.GenreFilter
import com.movie.tmdb.app.model.MovieCategory
import com.movie.tmdb.app.ui.MovieListViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class MovieListViewModelTest {

    @get:Rule
    val dispatcherRule = MainDispatcherRule()

    private val api = FakeApi()
    private val movieDao = FakeMovieDao()
    private val watchlistDao = FakeWatchlistDao()
    private val settings = FakeSettings()
    private var online = true

    private fun viewModel(savedState: SavedStateHandle = SavedStateHandle()): MovieListViewModel {
        val repository = MovieRepository(
            api, movieDao, watchlistDao, settings, apiKey = "test-key", now = { 1L }, language = { "en-US" }
        )
        return MovieListViewModel(repository, ConnectivityChecker { online }, settings, savedState)
    }

    private val popular = (1..20).map(::movie)

    @Test
    fun `popular list loads on start and is cached`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p, totalPages = 3) }

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(popular.map { it.id }, vm.uiState.value.movies.map { it.id })
        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.fatalError)
        assertTrue(vm.uiState.value.canLoadMore)
        assertEquals(20, movieDao.countFor("popular|en-US"))
    }

    @Test
    fun `rapid typing collapses into a single search`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p) }
        api.searchResponse = { q, p -> page(listOf(movie(99, q)), p) }

        val vm = viewModel()
        advanceUntilIdle()

        vm.onQueryChange("ba")
        advanceTimeBy(100)
        vm.onQueryChange("bat")
        advanceTimeBy(100)
        vm.onQueryChange("batman")
        advanceUntilIdle()

        assertEquals(listOf("batman" to 1), api.searchCalls)
    }

    /** The regression this whole rework was about: a slow earlier query must not win. */
    @Test
    fun `slow response for an earlier query cannot overwrite a newer one`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            api.listResponse = { _, p -> page(popular, p) }
            api.searchResponse = { query, p ->
                if (query == "ab") {
                    delay(500)
                    page(listOf(movie(999, "stale")), p)
                } else {
                    page(listOf(movie(111, "fresh")), p)
                }
            }

            val vm = viewModel()
            advanceUntilIdle()

            vm.onQueryChange("ab")
            advanceTimeBy(301) // debounce elapses, the slow "ab" request is now in flight
            vm.onQueryChange("abc")
            advanceUntilIdle()

            assertEquals(listOf("ab" to 1, "abc" to 1), api.searchCalls)
            assertEquals(listOf(111), vm.uiState.value.movies.map { it.id })
        }

    @Test
    fun `queries shorter than the minimum fall back to the browsing list`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            api.listResponse = { _, p -> page(popular, p) }

            val vm = viewModel()
            advanceUntilIdle()

            vm.onQueryChange("b")
            advanceUntilIdle()

            assertTrue(api.searchCalls.isEmpty())
            assertEquals(popular.map { it.id }, vm.uiState.value.movies.map { it.id })
        }

    @Test
    fun `next page appends and stops at the last page`() = runTest(dispatcherRule.dispatcher.scheduler) {
        val second = (21..40).map(::movie)
        api.listResponse = { _, p -> page(if (p == 1) popular else second, p, totalPages = 2) }

        val vm = viewModel()
        advanceUntilIdle()

        vm.loadNextPage()
        advanceUntilIdle()

        assertEquals((1..40).toList(), vm.uiState.value.movies.map { it.id })
        assertFalse(vm.uiState.value.canLoadMore)

        vm.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf("popular" to 1, "popular" to 2), api.listCalls)
    }

    @Test
    fun `offline with nothing cached takes over the screen`() = runTest(dispatcherRule.dispatcher.scheduler) {
        online = false

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(R.string.error_no_internet, vm.uiState.value.fatalError)
        assertTrue(vm.uiState.value.movies.isEmpty())
    }

    @Test
    fun `offline with a cache shows the cache and only warns`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p) }

        // Populate the cache while online, then drop the connection and reload.
        val warm = viewModel()
        advanceUntilIdle()
        assertEquals(20, warm.uiState.value.movies.size)

        online = false
        val messages = mutableListOf<Int>()
        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.messages.collect { messages += it }
            }
        advanceUntilIdle()

        assertNull(vm.uiState.value.fatalError)
        assertEquals(popular.map { it.id }, vm.uiState.value.movies.map { it.id })
        assertEquals(listOf(R.string.error_no_internet), messages)
    }

    @Test
    fun `a failed next page keeps the results and reports a message`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            api.listResponse = { _, p ->
                if (p == 1) page(popular, p, totalPages = 3) else throw IOException("boom")
            }

            val vm = viewModel()
            advanceUntilIdle()
            val messages = mutableListOf<Int>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.messages.collect { messages += it }
            }

            vm.loadNextPage()
            advanceUntilIdle()

            assertEquals(20, vm.uiState.value.movies.size)
            assertFalse(vm.uiState.value.isLoadingMore)
            assertTrue(vm.uiState.value.loadMoreFailed)
            assertEquals(listOf(R.string.error_network), messages)
        }

    @Test
    fun `a failed next page can be retried`() = runTest(dispatcherRule.dispatcher.scheduler) {
        var failNextPage = true
        api.listResponse = { _, p ->
            if (p == 2 && failNextPage) throw IOException("boom")
            page(moviesOnPage(p), p, totalPages = 3)
        }

        val vm = viewModel()
        advanceUntilIdle()
        vm.loadNextPage()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.loadMoreFailed)

        failNextPage = false
        vm.loadNextPage()
        advanceUntilIdle()

        assertFalse(vm.uiState.value.loadMoreFailed)
        assertEquals((1..40).toList(), vm.uiState.value.movies.map { it.id })
    }

    @Test
    fun `switching category fetches that endpoint`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { list, p -> page(listOf(movie(1, list)), p) }

        val vm = viewModel()
        advanceUntilIdle()

        vm.onTabSelected(MovieCategory.TOP_RATED)
        advanceUntilIdle()

        assertEquals(listOf("popular" to 1, "top_rated" to 1), api.listCalls)
        assertEquals("top_rated", vm.uiState.value.movies.single().title)
    }

    /** The state's tab drives the tab-row indicator; it used to never leave POPULAR. */
    @Test
    fun `selecting a tab is reflected in the state`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p) }

        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(MovieCategory.POPULAR, vm.uiState.value.tab)

        vm.onTabSelected(MovieCategory.UPCOMING)
        advanceUntilIdle()
        assertEquals(MovieCategory.UPCOMING, vm.uiState.value.tab)

    }

    /** The grid is keyed on moviesTab; keyed on tab, a fresh grid could lay out the old tab's rows. */
    @Test
    fun `moviesTab moves with the new tab's rows, not with the tap`() = runTest(dispatcherRule.dispatcher.scheduler) {
        val topRated = (101..120).map(::movie)
        api.listResponse = { list, p -> page(if (list == "top_rated") topRated else popular, p) }

        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(MovieCategory.POPULAR, vm.uiState.value.moviesTab)

        vm.onTabSelected(MovieCategory.TOP_RATED)
        // The tab row moves at once, but the rows on screen are still Popular's.
        assertEquals(MovieCategory.TOP_RATED, vm.uiState.value.tab)
        assertEquals(MovieCategory.POPULAR, vm.uiState.value.moviesTab)
        assertEquals(popular.map { it.id }, vm.uiState.value.movies.map { it.id })

        advanceUntilIdle()
        assertEquals(MovieCategory.TOP_RATED, vm.uiState.value.moviesTab)
        assertEquals(topRated.map { it.id }, vm.uiState.value.movies.map { it.id })
    }

    @Test
    fun `toggling the bookmark saves then removes the movie`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p) }

        val vm = viewModel()
        advanceUntilIdle()

        vm.toggleWatchlist(popular.first())
        advanceUntilIdle()
        assertEquals(mapOf("movie:1" to false), vm.uiState.value.watchStates)

        vm.toggleWatchlist(popular.first())
        advanceUntilIdle()
        assertTrue(vm.uiState.value.watchStates.isEmpty())
    }

    @Test
    fun `a refresh that interrupts the next page clears its spinner`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            api.listResponse = { _, p ->
                if (p == 2) delay(1_000)
                page(moviesOnPage(p), p, totalPages = 3)
            }

            val vm = viewModel()
            advanceUntilIdle()
            vm.loadNextPage()
            advanceTimeBy(100)
            assertTrue(vm.uiState.value.isLoadingMore)

            vm.refresh()
            advanceUntilIdle()
            assertFalse(vm.uiState.value.isLoadingMore)

            vm.loadNextPage()
            advanceUntilIdle()
            assertEquals((1..40).toList(), vm.uiState.value.movies.map { it.id })
        }

    @Test
    fun `a next page asked for mid-refresh waits for it instead of skipping pages`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            api.listResponse = { _, p ->
                when (p) {
                    1 -> delay(100)
                    3 -> delay(500)
                }
                page(moviesOnPage(p), p, totalPages = 3)
            }

            val vm = viewModel()
            advanceUntilIdle()
            vm.loadNextPage()
            advanceUntilIdle()

            vm.refresh()
            advanceTimeBy(10) // the refreshed page 1 is still in flight
            vm.loadNextPage()
            advanceUntilIdle()

            assertEquals((1..40).toList(), vm.uiState.value.movies.map { it.id })
            assertEquals(listOf(1, 2, 1, 2), api.listCalls.map { it.second })
        }

    @Test
    fun `a next page asked for before the first page lands is loaded after it`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            api.listResponse = { _, p ->
                if (p == 1) delay(100)
                page(moviesOnPage(p), p, totalPages = 3)
            }
            // A warm cache puts rows on screen while page 1 is still loading.
            movieDao.insertAll(moviesOnPage(1).mapIndexed { i, m -> m.toCacheEntity("popular|en-US", i, 1) })

            val vm = viewModel()
            advanceTimeBy(10)
            assertEquals(20, vm.uiState.value.movies.size)
            vm.loadNextPage()
            advanceUntilIdle()

            assertEquals((1..40).toList(), vm.uiState.value.movies.map { it.id })
        }

    @Test
    fun `a failed refresh of search results keeps them on screen`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            api.listResponse = { _, p -> page(popular, p) }
            api.searchResponse = { q, p -> page(listOf(movie(99, q)), p) }

            val vm = viewModel()
            advanceUntilIdle()
            vm.onQueryChange("batman")
            advanceUntilIdle()
            val messages = mutableListOf<Int>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                vm.messages.collect { messages += it }
            }

            online = false
            vm.refresh()
            advanceUntilIdle()

            assertNull(vm.uiState.value.fatalError)
            assertFalse(vm.uiState.value.isRefreshing)
            assertEquals(listOf(99), vm.uiState.value.movies.map { it.id })
            assertEquals(listOf(R.string.error_no_internet), messages)
        }

    @Test
    fun `two quick taps on the bookmark cancel out`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p) }

        val vm = viewModel()
        advanceUntilIdle()

        vm.toggleWatchlist(popular.first())
        vm.toggleWatchlist(popular.first())
        advanceUntilIdle()

        assertTrue(vm.uiState.value.watchStates.isEmpty())
    }

    @Test
    fun `on my services asks for services until some are picked`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p) }
        api.discoverResponse = { _, p -> page(listOf(movie(500, "Streaming")), p) }

        val vm = viewModel()
        advanceUntilIdle()
        vm.onTabSelected(MovieCategory.ON_MY_SERVICES)
        advanceUntilIdle()

        assertTrue(vm.uiState.value.needsServices)
        assertTrue(api.discoverCalls.isEmpty())

        settings.setServiceIds(setOf(8, 119))
        advanceUntilIdle()

        assertFalse(vm.uiState.value.needsServices)
        assertEquals(listOf(Triple("MY", "8|119", 1)), api.discoverCalls)
        assertEquals(listOf(500), vm.uiState.value.movies.map { it.id })
    }

    @Test
    fun `users with services start on that tab`() = runTest(dispatcherRule.dispatcher.scheduler) {
        settings.setServiceIds(setOf(8))
        api.discoverResponse = { _, p -> page(listOf(movie(500)), p) }

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(MovieCategory.ON_MY_SERVICES, vm.uiState.value.tab)
        assertTrue(api.listCalls.isEmpty())
        assertEquals(listOf(500), vm.uiState.value.movies.map { it.id })
    }

    @Test
    fun `cinema lists follow the country and reload when it changes`() = runTest(dispatcherRule.dispatcher.scheduler) {
        api.listResponse = { _, p -> page(popular, p) }

        val vm = viewModel()
        advanceUntilIdle()
        vm.onTabSelected(MovieCategory.NOW_PLAYING)
        advanceUntilIdle()
        settings.setRegion("AR")
        advanceUntilIdle()

        assertEquals(listOf("popular" to 1, "now_playing" to 1, "now_playing" to 1), api.listCalls)
        // Popular is the same everywhere; cinema releases are per country.
        assertEquals(listOf(null, "MY", "AR"), api.listRegions)
    }

    @Test
    fun `a genre narrows on my services and is cached apart`() = runTest(dispatcherRule.dispatcher.scheduler) {
        settings.setServiceIds(setOf(8))
        api.discoverResponse = { _, p -> page(listOf(movie(500)), p) }

        val vm = viewModel()
        advanceUntilIdle()
        vm.onGenreSelected(GenreFilter.COMEDY.movieId)
        advanceUntilIdle()
        vm.onGenreSelected(null)
        advanceUntilIdle()

        assertEquals(listOf(null, "35", null), api.discoverGenres)
        assertEquals(1, movieDao.countFor("services|MY|en-US|8"))
        assertEquals(1, movieDao.countFor("services|MY|en-US|8|g35"))
        assertNull(vm.uiState.value.genreId)
    }

    @Test
    fun `tab, search and genre come back after the process is killed`() = runTest(dispatcherRule.dispatcher.scheduler) {
        settings.setServiceIds(setOf(8))
        api.searchResponse = { q, p -> page(listOf(movie(99, q)), p) }
        val saved = SavedStateHandle()

        val first = viewModel(saved)
        first.onGenreSelected(GenreFilter.HORROR.movieId)
        first.onTabSelected(MovieCategory.TOP_RATED)
        first.onQueryChange("alien")
        advanceUntilIdle()

        val restored = viewModel(saved)
        advanceUntilIdle()

        assertEquals(MovieCategory.TOP_RATED, restored.uiState.value.tab)
        assertEquals("alien", restored.uiState.value.query)
        assertEquals(GenreFilter.HORROR.movieId, restored.uiState.value.genreId)
        assertTrue(restored.uiState.value.isSearchResult)
    }

    private fun moviesOnPage(p: Int) = ((p - 1) * 20 + 1..p * 20).map(::movie)
}
