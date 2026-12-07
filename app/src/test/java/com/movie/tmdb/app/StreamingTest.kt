package com.movie.tmdb.app

import com.google.gson.Gson
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.StreamingAlerts
import com.movie.tmdb.app.data.StreamingProvider
import com.movie.tmdb.app.data.StreamingSnapshot
import com.movie.tmdb.app.data.TmdbLanguage
import com.movie.tmdb.app.data.toWatchlistEntity
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.RegionProviders
import com.movie.tmdb.app.model.WatchProviders
import com.movie.tmdb.app.ui.WatchlistViewModel
import kotlinx.coroutines.launch
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import kotlin.random.Random

class StreamingTest {

    @get:Rule
    val dispatcherRule = MainDispatcherRule()

    private val api = FakeApi()
    private val watchlistDao = FakeWatchlistDao()
    private val settings = FakeSettings(region = "MY")
    private val repository = MovieRepository(
        api, FakeMovieDao(), watchlistDao, settings, apiKey = "k", now = { 5L }, language = { "en-US" }
    )

    private fun sp(id: Int) = StreamingProvider(id, "Service $id", null)

    @Test
    fun `the first check only records a baseline`() {
        assertTrue(StreamingAlerts.newlyStreaming(before = null, now = listOf(sp(8)), myServices = emptySet()).isEmpty())
    }

    @Test
    fun `a service that appears is news, one that stays is not`() {
        val added = StreamingAlerts.newlyStreaming(before = listOf(sp(8)), now = listOf(sp(8), sp(119)), myServices = emptySet())
        assertEquals(listOf(119), added.map { it.id })
    }

    @Test
    fun `with services picked, only those count`() {
        val added = StreamingAlerts.newlyStreaming(before = emptyList(), now = listOf(sp(8), sp(119)), myServices = setOf(119))
        assertEquals(listOf(119), added.map { it.id })
    }

    @Test
    fun `snapshots round-trip and garbage reads as never checked`() {
        val providers = listOf(sp(8), sp(337))
        assertEquals(providers, StreamingSnapshot.decode(StreamingSnapshot.encode(providers)))
        assertEquals(emptyList<StreamingProvider>(), StreamingSnapshot.decode(StreamingSnapshot.encode(emptyList())))
        assertNull(StreamingSnapshot.decode(null))
        assertNull(StreamingSnapshot.decode("not json"))
    }

    @Test
    fun `daily check alerts once a saved film starts streaming`() = runTest(dispatcherRule.dispatcher.scheduler) {
        watchlistDao.upsert(Movie(id = 1, title = "Dune").toWatchlistEntity(addedAt = 1L))
        api.providersResponse = { providersIn("MY") }

        assertTrue(repository.checkStreaming().isEmpty()) // baseline: nothing streams yet

        api.providersResponse = { providersIn("MY", provider(8, "Netflix")) }
        val alerts = repository.checkStreaming()
        assertEquals(1, alerts.size)
        assertEquals("Dune", alerts.single().title)
        assertEquals(listOf("Netflix"), alerts.single().providers.map { it.name })

        assertTrue(repository.checkStreaming().isEmpty()) // still on Netflix: not news again
    }

    @Test
    fun `a change of country starts a new baseline instead of alerting`() = runTest(dispatcherRule.dispatcher.scheduler) {
        watchlistDao.upsert(Movie(id = 1, title = "Dune").toWatchlistEntity(addedAt = 1L))
        api.providersResponse = { WatchProviders(mapOf("MY" to RegionProviders(), "AR" to RegionProviders(flatrate = listOf(provider(8))))) }
        repository.checkStreaming()

        settings.setRegion("AR")
        assertTrue(repository.checkStreaming().isEmpty())
        assertEquals("AR", watchlistDao.rows.value.single().streamingRegion)
    }

    @Test
    fun `a film TMDB no longer serves is skipped and a dropped connection keeps earlier alerts`() =
        runTest(dispatcherRule.dispatcher.scheduler) {
            val baseline = StreamingSnapshot.encode(emptyList())
            for (id in 1..3) {
                watchlistDao.upsert(
                    Movie(id = id, title = "Film $id").toWatchlistEntity(id.toLong())
                        .copy(streaming = baseline, streamingRegion = "MY")
                )
            }
            api.providersResponse = { id ->
                when (id) {
                    1 -> throw retrofit2.HttpException(
                        retrofit2.Response.error<Any>(404, "".toResponseBody(null))
                    )
                    2 -> providersIn("MY", provider(8, "Netflix"))
                    else -> throw java.io.IOException("offline")
                }
            }
            val alerts = repository.checkStreaming()
            assertEquals(listOf(2), alerts.map { it.movieId })
        }

    @Test
    fun `watched films are not checked`() = runTest(dispatcherRule.dispatcher.scheduler) {
        watchlistDao.upsert(Movie(id = 1).toWatchlistEntity(addedAt = 1L).copy(watchedAt = 2L))
        repository.checkStreaming()
        assertTrue(api.providerCalls.isEmpty())
    }

    @Test
    fun `pick prefers films on the user's own services`() = runTest(dispatcherRule.dispatcher.scheduler) {
        settings.setServiceIds(setOf(8))
        watchlistDao.upsert(Movie(id = 1).toWatchlistEntity(1L))
        watchlistDao.upsert(
            Movie(id = 2).toWatchlistEntity(2L).copy(
                streaming = StreamingSnapshot.encode(listOf(sp(8))),
                streamingRegion = "MY"
            )
        )
        watchlistDao.upsert(
            Movie(id = 3).toWatchlistEntity(3L).copy(
                streaming = StreamingSnapshot.encode(listOf(sp(9))),
                streamingRegion = "MY"
            )
        )
        val vm = WatchlistViewModel(repository, settings, Random(0))
        val collector = backgroundScope.launch { vm.uiState.collect { } }
        advanceUntilIdle()

        repeat(10) { assertEquals(2, vm.pick()?.id) }
        assertEquals(listOf(8), vm.uiState.value.toWatch.first { it.movie.id == 2 }.onMyServices.map { it.id })
        collector.cancel()
    }

    @Test
    fun `tmdb language codes from Android locales`() {
        assertEquals("es-AR", TmdbLanguage.of(Locale("es", "AR")))
        assertEquals("id-ID", TmdbLanguage.of(Locale("in", "ID")))
        assertEquals("es", TmdbLanguage.of(Locale.forLanguageTag("es-419")))
        assertEquals("en", TmdbLanguage.of(Locale.ENGLISH))
        assertEquals("es,en,null", TmdbLanguage.videoLanguages("es-AR"))
        assertEquals("en,null", TmdbLanguage.videoLanguages("en-US"))
    }

    @Test
    fun `watch providers parse from the appended detail payload`() {
        val json = """
            {"id": 7, "watch/providers": {"results": {"MY": {
              "link": "https://www.themoviedb.org/movie/7/watch?locale=MY",
              "flatrate": [{"provider_id": 8, "provider_name": "Netflix", "logo_path": "/n.jpg", "display_priority": 2}],
              "ads": [{"provider_id": 300, "provider_name": "Free TV", "display_priority": 9}],
              "rent": [{"provider_id": 2, "provider_name": "Apple TV", "display_priority": 1}]
            }}}}
        """.trimIndent()
        val movie = Gson().fromJson(json, Movie::class.java)
        val my = movie.watchProviders!!.results!!["MY"]!!

        assertEquals(listOf(8, 300), my.streaming.map { it.id })
        assertEquals("Apple TV", my.rent!!.single().name)
        assertEquals("https://www.themoviedb.org/movie/7/watch?locale=MY", my.link)
    }
}
