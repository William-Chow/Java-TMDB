package com.movie.tmdb.app

import com.google.gson.Gson
import com.movie.tmdb.app.data.ArmedReminder
import com.movie.tmdb.app.data.ImportRow
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.Release
import com.movie.tmdb.app.data.ReminderKind
import com.movie.tmdb.app.data.Reminders
import com.movie.tmdb.app.data.Stats
import com.movie.tmdb.app.data.toWatchlistEntity
import com.movie.tmdb.app.model.CountryReleases
import com.movie.tmdb.app.model.Episode
import com.movie.tmdb.app.model.FindResult
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.MovieCategory
import com.movie.tmdb.app.model.Person
import com.movie.tmdb.app.model.PersonCredits
import com.movie.tmdb.app.model.ReleaseDates
import com.movie.tmdb.app.model.ReleaseEvent
import com.movie.tmdb.app.ui.PersonViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** 7.0: series next to films, people, release reminders, ratings and stats. */
class SevenZeroTest {

    private val api = FakeApi()
    private val movieDao = FakeMovieDao()
    private val watchlistDao = FakeWatchlistDao()
    private val settings = FakeSettings(region = "MY")

    /** 2027-03-10 12:00 UTC. */
    private var clock = LocalDate.of(2027, 3, 10).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + 12 * HOUR
    private val repository = MovieRepository(
        api, movieDao, watchlistDao, settings, apiKey = "k",
        now = { clock }, language = { "en-US" }, zone = { ZoneOffset.UTC }
    )

    // --- Series ---

    @Test
    fun `a TMDB series reads into the same model as a film`() {
        val json = """
            {"id": 1396, "name": "Breaking Bad", "original_name": "Breaking Bad", "first_air_date": "2008-01-20",
             "last_air_date": "2013-09-29", "number_of_seasons": 5, "episode_run_time": [0, 47],
             "in_production": false, "status": "Ended",
             "created_by": [{"id": 66633, "name": "Vince Gilligan"}],
             "next_episode_to_air": {"air_date": "2027-04-01", "season_number": 6, "episode_number": 1}}
        """.trimIndent()
        val show = Gson().fromJson(json, Movie::class.java).withType(MediaType.TV)

        assertEquals("Breaking Bad", show.title)
        assertEquals("2008-01-20", show.releaseDate)
        assertEquals(47, show.minutes)
        assertEquals("Vince Gilligan", show.createdBy!!.single().name)
        assertEquals("tv:1396", show.key)
        assertEquals(6, show.nextEpisode!!.seasonNumber)
    }

    @Test
    fun `series lists use the tv endpoints and their own cache`() = runTest {
        api.listResponse = { _, p -> page(listOf(movie(1396, "Breaking Bad")), p) }
        val key = repository.cacheKey(MovieCategory.POPULAR, type = MediaType.TV)

        repository.loadCategoryPage(MovieCategory.POPULAR, key, 1, type = MediaType.TV)

        assertTrue(key.startsWith("tv:"))
        assertTrue(key != repository.cacheKey(MovieCategory.POPULAR))
        assertEquals(listOf("tv"), api.listTypes)
        assertEquals("tv", movieDao.all.single().mediaType)
    }

    @Test
    fun `a film and a series with the same id are saved separately`() = runTest {
        repository.toggleWatchlist(movie(1396))
        repository.toggleWatchlist(show(1396))
        repository.setWatched(show(1396), true)

        assertEquals(2, watchlistDao.rows.value.size)
        assertNull(watchlistDao.film(1396)!!.watchedAt)
        assertEquals(mapOf("movie:1396" to false, "tv:1396" to true), repository.observeWatchStates().first())
    }

    @Test
    fun `an IMDb series imports as a series`() = runTest {
        api.findResponse = { FindResult(movieResults = emptyList(), tvResults = listOf(movie(1396, "Breaking Bad"))) }

        val report = repository.importRows(listOf(ImportRow(imdbId = "tt0903747", type = MediaType.TV, rating = 10, watched = true)))

        assertEquals(1, report.added)
        val row = watchlistDao.rows.value.single()
        assertEquals("tv", row.mediaType)
        assertEquals(10, row.myRating)
    }

    // --- Reminders ---

    private fun film(vararg events: Pair<Int, String>, region: String = "MY") = movie(603).copy(
        releaseDate = "2027-01-01",
        releaseDates = ReleaseDates(listOf(CountryReleases(region, events.map { (type, day) -> ReleaseEvent(type, "${day}T00:00:00.000Z") })))
    )

    @Test
    fun `a film's releases come from the user's country, cinema then digital`() {
        val title = film(3 to "2027-03-20", 4 to "2027-05-02", 2 to "2027-03-18")
        assertEquals(
            listOf(Release(ReminderKind.CINEMA, "2027-03-18"), Release(ReminderKind.DIGITAL, "2027-05-02")),
            Reminders.releases(title, "MY")
        )
        // Another country's dates don't count; the film's own date stands in for a country with none.
        assertEquals(listOf(Release(ReminderKind.CINEMA, "2027-01-01")), Reminders.releases(title, "US"))
    }

    @Test
    fun `a reminder waits for the next release, and a running series can wait without a date`() {
        val title = film(3 to "2027-03-01", 4 to "2027-04-15")
        assertEquals(ArmedReminder("digital", "2027-04-15"), Reminders.arm(title, "MY", "2027-03-10"))
        assertNull(Reminders.arm(title, "MY", "2027-05-01"))

        val running = show(1).copy(status = "Returning Series")
        assertEquals(ArmedReminder("season", null), Reminders.arm(running, "MY", "2027-03-10"))
        assertNull(Reminders.arm(show(2).copy(status = "Ended", inProduction = false), "MY", "2027-03-10"))
        val dated = running.copy(nextEpisode = Episode("2027-04-01", seasonNumber = 3, episodeNumber = 1))
        assertEquals(ArmedReminder("season:3", "2027-04-01"), Reminders.arm(dated, "MY", "2027-03-10"))
    }

    @Test
    fun `turning a reminder on saves the title and the daily pass fires it once, then moves on`() = runTest {
        val title = film(3 to "2027-03-12", 4 to "2027-05-02")
        api.basicResponse = { title }

        val armed = repository.setReminder(title, on = true)
        assertEquals(ArmedReminder("cinema", "2027-03-12"), armed)
        assertNotNull(watchlistDao.film(603))

        assertTrue(repository.checkReminders().isEmpty()) // Two days early.

        clock += 2 * DAY
        val fired = repository.checkReminders()
        assertEquals(ReminderKind.CINEMA, fired.single().release.kind)
        // Re-armed for the digital release, so tomorrow's run doesn't fire it again.
        assertEquals("digital" to "2027-05-02", watchlistDao.film(603)!!.let { it.remindKind to it.remindOn })
        clock += DAY
        assertTrue(repository.checkReminders().isEmpty())
        // The digital date is weeks away, so it isn't fetched again until it gets close.
        assertEquals(listOf("release_dates", "release_dates"), api.basicAppends)
    }

    @Test
    fun `a series reminder fires on its premiere and waits for the season after`() = runTest {
        val before = show(1).copy(status = "Returning Series", nextEpisode = Episode("2027-03-11", seasonNumber = 4, episodeNumber = 1))
        val after = before.copy(nextEpisode = Episode("2027-03-18", seasonNumber = 4, episodeNumber = 2))
        api.basicResponse = { before }
        repository.setReminder(before, on = true)

        clock += DAY
        api.basicResponse = { after } // TMDB has moved on to episode 2 by the time the check runs.
        val fired = repository.checkReminders()

        assertEquals(Release(ReminderKind.SEASON, "2027-03-11", 4), fired.single().release)
        val row = watchlistDao.rows.value.single()
        assertEquals("season" to null, row.remindKind to row.remindOn)
    }

    @Test
    fun `a reminder turned off is cleared`() = runTest {
        val title = film(3 to "2027-03-12")
        repository.setReminder(title, on = true)
        repository.setReminder(title, on = false)
        assertNull(watchlistDao.film(603)!!.remindKind)
        assertTrue(repository.checkReminders().isEmpty())
    }

    // --- Ratings and stats ---

    @Test
    fun `a review saves stars, note and date, and saves the title if needed`() = runTest {
        repository.saveReview(movie(5), rating = 9, note = "  Great  ", watchedAt = 42L)
        val row = watchlistDao.film(5)!!
        assertEquals(9, row.myRating)
        assertEquals("Great", row.note)
        assertEquals(42L, row.watchedAt)

        repository.saveReview(movie(5), rating = 99, note = " ", watchedAt = 43L)
        assertEquals(10, watchlistDao.film(5)!!.myRating)
        assertNull(watchlistDao.film(5)!!.note)
    }

    @Test
    fun `a year's stats count films, series, hours, months, genres and ratings`() {
        fun at(month: Int, day: Int, year: Int = 2026) =
            LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val watched = listOf(
            movie(1).copy(runtime = 120, genreIds = listOf(18, 80)).toWatchlistEntity(0).copy(watchedAt = at(1, 5), myRating = 10),
            movie(2).copy(runtime = 90, genreIds = listOf(18)).toWatchlistEntity(0).copy(watchedAt = at(1, 20), myRating = 6),
            movie(3).toWatchlistEntity(0).copy(watchedAt = at(7, 1)),
            show(4).copy(genreIds = listOf(18)).toWatchlistEntity(0).copy(watchedAt = at(12, 31)),
            movie(5).copy(runtime = 100).toWatchlistEntity(0).copy(watchedAt = at(1, 1, 2025))
        )

        val stats = Stats.forYear(watched, 2026, ZoneOffset.UTC)

        assertEquals(3, stats.films)
        assertEquals(1, stats.series)
        assertEquals(210, stats.filmMinutes)
        assertEquals(1, stats.filmsWithoutRuntime)
        assertEquals(listOf(2, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1), stats.byMonth)
        assertEquals(listOf(18 to 3, 80 to 1), stats.topGenres)
        assertEquals(8.0, stats.averageRating!!, 0.001)
        assertEquals(1, stats.favourites.first().id)
        assertEquals(listOf(2027, 2026, 2025), Stats.years(watched, 2027, ZoneOffset.UTC))
    }

    @Test
    fun `missing running times are filled in once for the stats`() = runTest {
        watchlistDao.upsert(movie(1).toWatchlistEntity(0).copy(watchedAt = clock))
        watchlistDao.upsert(show(2).copy(genreIds = listOf(18)).toWatchlistEntity(0).copy(watchedAt = clock))
        api.basicResponse = { id -> movie(id).copy(runtime = 111, genreIds = listOf(35)) }

        assertEquals(1, repository.fillMissingDetails(0, clock + 1))

        assertEquals(111, watchlistDao.film(1)!!.runtime)
        assertEquals(listOf(1), api.basicCalls) // The series has genres and needs no runtime.
        assertEquals(0, repository.fillMissingDetails(0, clock + 1))
    }

    // --- People ---

    @Test
    fun `someone's credits skip talk shows and cameos as themselves, merge roles and lead with their best known`() {
        val person = Person(
            id = 1,
            credits = PersonCredits(
                cast = listOf(
                    movie(10, "Old").copy(mediaType = "movie", releaseDate = "2001-01-01", character = "Hero", voteCount = 5000),
                    movie(11, "Talk").copy(mediaType = "tv", genreIds = listOf(10767), character = "Guest"),
                    movie(12, "New").copy(mediaType = "movie", releaseDate = "2025-01-01", character = "Lead", voteCount = 300),
                    movie(13, "Next").copy(mediaType = "movie", character = "Villain"),
                    movie(15, "Doc").copy(mediaType = "movie", releaseDate = "2020-01-01", character = "Himself (voice)", voteCount = 9)
                ),
                crew = listOf(
                    movie(12, "New").copy(mediaType = "movie", releaseDate = "2025-01-01", job = "Director"),
                    movie(14, "Catering").copy(mediaType = "movie", releaseDate = "2010-01-01", job = "Caterer")
                )
            )
        )

        val credits = PersonViewModel.creditsOf(person)

        assertEquals(listOf(10, 12, 13), credits.map { it.movie.id })
        assertEquals(listOf("Lead", "Director"), credits[1].roles)
        assertFalse(credits.any { it.movie.id == 11 || it.movie.id == 14 || it.movie.id == 15 })
    }

    @Test
    fun `a biography nobody translated falls back to English`() = runTest {
        val repo = MovieRepository(api, movieDao, watchlistDao, settings, apiKey = "k", now = { clock }, language = { "ms-MY" })
        api.personResponse = { id, lang -> Person(id = id, biography = if (lang == "en-US") "Born in Leeds." else "") }

        assertEquals("Born in Leeds.", repo.person(7).biography)
        assertEquals(listOf(7 to "ms-MY", 7 to "en-US"), api.personCalls)
    }

    private companion object {
        const val HOUR = 60L * 60 * 1000
        const val DAY = 24 * HOUR
    }
}
