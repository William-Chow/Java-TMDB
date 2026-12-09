package com.movie.tmdb.app

import com.movie.tmdb.app.data.ImportRow
import com.movie.tmdb.app.data.MovieRepository
import com.movie.tmdb.app.data.toCacheEntity
import com.movie.tmdb.app.data.toWatchlistEntity
import com.movie.tmdb.app.model.FindResult
import com.movie.tmdb.app.model.Movie
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response
import java.io.IOException

class ImportAndRefreshTest {

    private val api = FakeApi()
    private val movieDao = FakeMovieDao()
    private val watchlistDao = FakeWatchlistDao()
    private var clock = 1_000_000L
    private val repository = MovieRepository(
        api, movieDao, watchlistDao, FakeSettings(region = "MY"), apiKey = "k", now = { clock }, language = { "en-US" }
    )

    private fun notFound(): HttpException = HttpException(Response.error<Any>(404, "".toResponseBody()))

    @Test
    fun `rows are matched by TMDB id, IMDb id and title with year`() = runTest {
        api.basicResponse = { id -> Movie(id = id, title = "By id $id") }
        api.findResponse = { imdb -> FindResult(listOf(Movie(id = 680, title = "Pulp Fiction ($imdb)"))) }
        api.searchYearResponse = { q, year -> page(listOf(Movie(id = 500, title = "$q $year", releaseDate = "$year-01-01"))) }

        val report = repository.importRows(
            listOf(
                ImportRow(tmdbId = 438631, date = 10L),
                ImportRow(imdbId = "tt0110912", watched = true, date = 20L),
                ImportRow(title = "Heat", year = 1995)
            )
        )

        assertEquals(3, report.added)
        assertTrue(report.unmatched.isEmpty())
        val rows = watchlistDao.rows.value.associateBy { it.id }
        assertEquals(10L, rows.getValue(438631).addedAt)
        assertNull(rows.getValue(438631).watchedAt)
        assertEquals(20L, rows.getValue(680).watchedAt)
        assertEquals("Heat 1995", rows.getValue(500).summary.title)
        // No streaming baseline yet: the first daily check records one without notifying.
        assertTrue(rows.values.all { it.streaming == null })
        assertTrue(rows.values.all { it.refreshedAt == clock })
        assertEquals(listOf<Int?>(1995), api.searchYears)
    }

    @Test
    fun `a year that is off by one still matches`() = runTest {
        api.searchYearResponse = { _, _ -> page(emptyList()) }
        api.searchResponse = { _, _ ->
            page(listOf(Movie(id = 1, title = "Other", releaseDate = "1980-01-01"), Movie(id = 2, title = "Right", releaseDate = "2023-05-01")))
        }

        val report = repository.importRows(listOf(ImportRow(title = "Past Lives", year = 2022)))

        assertEquals(1, report.added)
        assertEquals(listOf(2), watchlistDao.rows.value.map { it.id })
    }

    @Test
    fun `unknown films are listed, saved ones keep their state, watched moves a to-watch film`() = runTest {
        watchlistDao.upsert(Movie(id = 1, title = "Saved").toWatchlistEntity(addedAt = 5L))
        watchlistDao.upsert(Movie(id = 2, title = "Seen").toWatchlistEntity(addedAt = 5L).copy(watchedAt = 6L))
        api.basicResponse = { id -> if (id == 404) throw notFound() else Movie(id = id, title = "Film $id") }

        val report = repository.importRows(
            listOf(
                ImportRow(tmdbId = 1, watched = true, date = 7L),
                ImportRow(tmdbId = 2, watched = false),
                ImportRow(tmdbId = 404, title = "Gone", year = 2001)
            )
        )

        assertEquals(0, report.added)
        assertEquals(1, report.markedWatched)
        assertEquals(1, report.alreadySaved)
        assertEquals(listOf("Gone (2001)"), report.unmatched)
        assertEquals(7L, watchlistDao.rows.value.first { it.id == 1 }.watchedAt)
        assertEquals(6L, watchlistDao.rows.value.first { it.id == 2 }.watchedAt)
    }

    @Test
    fun `a dropped connection keeps what was matched and says so`() = runTest {
        api.basicResponse = { id -> if (id > 4) throw IOException("offline") else Movie(id = id, title = "Film $id") }

        val report = repository.importRows((1..8).map { ImportRow(tmdbId = it) })

        assertTrue(report.interrupted)
        assertEquals(4, report.added)
        assertEquals((1..4).toSet(), watchlistDao.rows.value.map { it.id }.toSet())
    }

    @Test
    fun `importing reports progress chunk by chunk`() = runTest {
        api.basicResponse = { id -> Movie(id = id) }
        val progress = mutableListOf<Pair<Int, Int>>()

        repository.importRows((1..6).map { ImportRow(tmdbId = it) }) { done, total -> progress += done to total }

        assertEquals(listOf(4 to 6, 6 to 6), progress)
    }

    @Test
    fun `saved films older than five months are fetched again, fresh ones are left alone`() = runTest {
        val day = 24L * 60 * 60 * 1000
        clock = 400 * day
        watchlistDao.upsert(Movie(id = 1, title = "Old title").toWatchlistEntity(addedAt = 10 * day))
        watchlistDao.upsert(Movie(id = 2, title = "Fresh").toWatchlistEntity(addedAt = 300 * day))
        watchlistDao.upsert(Movie(id = 3, title = "Gone").toWatchlistEntity(addedAt = 20 * day))
        api.basicResponse = { id -> if (id == 3) throw notFound() else Movie(id = id, title = "New title", posterPath = "/p.jpg") }

        repository.refreshStaleData()

        val rows = watchlistDao.rows.value.associateBy { it.id }
        assertEquals("New title", rows.getValue(1).summary.title)
        assertEquals("/p.jpg", rows.getValue(1).summary.posterPath)
        assertEquals(clock, rows.getValue(1).refreshedAt)
        assertEquals("Fresh", rows.getValue(2).summary.title)
        // TMDB no longer has it: the row stays, and isn't asked about again tomorrow.
        assertEquals("Gone", rows.getValue(3).summary.title)
        assertEquals(clock, rows.getValue(3).refreshedAt)
        assertEquals(listOf(1, 3), api.basicCalls.sorted())
    }

    @Test
    fun `list pages older than a month are dropped`() = runTest {
        val day = 24L * 60 * 60 * 1000
        clock = 100 * day
        movieDao.insertAll(
            listOf(
                Movie(id = 1).toCacheEntity("popular|en-US", 0, 1, cachedAt = 50 * day),
                Movie(id = 2).toCacheEntity("popular|en-US", 1, 1, cachedAt = 90 * day)
            )
        )

        repository.refreshStaleData()

        assertEquals(listOf(2), movieDao.all.map { it.id })
    }

    @Test
    fun `opening a saved film refreshes its stored info`() = runTest {
        watchlistDao.upsert(Movie(id = 7, title = "Old").toWatchlistEntity(addedAt = 1L).copy(watchedAt = 2L))
        api.detailResponse = { Movie(id = it, title = "New", overview = "Now translated") }

        repository.movieDetail(7)

        val row = watchlistDao.rows.value.single()
        assertEquals("New", row.summary.title)
        assertEquals(clock, row.refreshedAt)
        assertEquals(2L, row.watchedAt)
    }

    @Test
    fun `export lists to watch first`() = runTest {
        watchlistDao.upsert(Movie(id = 1, title = "Seen").toWatchlistEntity(addedAt = 1L).copy(watchedAt = 3L))
        watchlistDao.upsert(Movie(id = 2, title = "Next").toWatchlistEntity(addedAt = 2L))

        val lines = repository.exportCsv().trim().lines()

        assertEquals(3, lines.size)
        assertTrue(lines[1].startsWith("2,movie,Next,"))
        assertTrue(lines[2].startsWith("1,movie,Seen,"))
    }
}
