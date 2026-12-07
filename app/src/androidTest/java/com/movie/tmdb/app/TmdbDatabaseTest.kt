package com.movie.tmdb.app

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.movie.tmdb.app.data.TmdbDatabase
import com.movie.tmdb.app.data.toCacheEntity
import com.movie.tmdb.app.data.toWatchlistEntity
import com.movie.tmdb.app.model.Movie
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TmdbDatabaseTest {

    private lateinit var database: TmdbDatabase

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, TmdbDatabase::class.java).build()
    }

    @After
    fun tearDown() = database.close()

    private fun cached(id: Int, position: Int, category: String = "popular") =
        Movie(id = id, title = "Movie $id").toCacheEntity(category, position, page = 1)

    @Test
    fun cachedMoviesComeBackInServerOrder() = runBlocking {
        val dao = database.movieDao()
        dao.insertAll(listOf(cached(id = 7, position = 1), cached(id = 3, position = 0)))

        assertEquals(listOf(3, 7), dao.observeCategory("popular").first().map { it.id })
    }

    @Test
    fun replacingAPageDropsRowsTheServerNoLongerReturns() = runBlocking {
        val dao = database.movieDao()
        dao.insertAll(listOf(cached(id = 1, position = 0), cached(id = 2, position = 1)))

        dao.replaceCategory("popular", listOf(cached(id = 2, position = 0)))

        assertEquals(listOf(2), dao.observeCategory("popular").first().map { it.id })
        assertEquals(1, dao.countFor("popular"))
    }

    @Test
    fun categoriesAreIsolatedFromEachOther() = runBlocking {
        val dao = database.movieDao()
        dao.insertAll(listOf(cached(id = 1, position = 0), cached(id = 1, position = 0, category = "top_rated")))

        dao.clearCategory("popular")

        assertEquals(0, dao.countFor("popular"))
        assertEquals(1, dao.countFor("top_rated"))
    }

    @Test
    fun watchlistSplitsToWatchAndWatchedNewestFirst() = runBlocking {
        val dao = database.watchlistDao()
        dao.upsert(saved(id = 1, addedAt = 100))
        dao.upsert(saved(id = 2, addedAt = 200))
        dao.upsert(saved(id = 3, addedAt = 300))

        dao.setWatchedAt(3, 400)

        assertEquals(listOf(2, 1), dao.observeToWatch().first().map { it.id })
        assertEquals(listOf(3), dao.observeWatched().first().map { it.id })
        assertEquals(listOf(2, 1), dao.toWatch().map { it.id })

        dao.remove(1)
        assertNull(dao.get(1))
        assertEquals(setOf(2 to false, 3 to true), dao.observeStates().first().map { it.id to (it.watchedAt != null) }.toSet())
    }

    @Test
    fun streamingSnapshotIsStoredPerFilm() = runBlocking {
        val dao = database.watchlistDao()
        dao.upsert(saved(id = 1, addedAt = 100))

        dao.setStreaming(1, "[]", "MY", 500)

        val row = dao.get(1)!!
        assertEquals("[]", row.streaming)
        assertEquals("MY", row.streamingRegion)
        assertEquals(500L, row.streamingCheckedAt)
        assertFalse(row.watchedAt != null)
        assertTrue(dao.observeToWatch().first().isNotEmpty())
    }

    private fun saved(id: Int, addedAt: Long) =
        Movie(id = id, title = "Movie $id").toWatchlistEntity(addedAt)
}
