package com.movie.tmdb.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.movie.tmdb.app.data.MIGRATION_1_2
import com.movie.tmdb.app.data.MIGRATION_2_3
import com.movie.tmdb.app.data.TmdbDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 5.0 users' favorites must arrive in 6.0 as "to watch", and 6.0 watchlists in 6.1, with
 * nothing lost on the way.
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        TmdbDatabase::class.java
    )

    @Test
    fun favoritesBecomeTheWatchlist() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO favorites (id, addedAt, title, originalTitle, posterPath, overview, releaseDate, " +
                    "voteAverage, voteCount) VALUES (42, 1000, 'Alien', 'Alien', '/a.jpg', 'Space.', '1979-05-25', 8.2, 15000)"
            )
            db.execSQL(
                "INSERT INTO cached_movies (category, id, position, page, title, originalTitle, posterPath, overview, " +
                    "releaseDate, voteAverage, voteCount) VALUES ('popular', 1, 0, 1, 'x', 'x', null, null, null, null, 0)"
            )
        }

        // Also validates the migrated schema against the v2 entities.
        val db = helper.runMigrationsAndValidate(DB, 2, true, MIGRATION_1_2)

        db.query("SELECT id, title, addedAt, watchedAt, streaming FROM watchlist").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(42, c.getInt(0))
            assertEquals("Alien", c.getString(1))
            assertEquals(1000L, c.getLong(2))
            assertTrue(c.isNull(3)) // to watch
            assertTrue(c.isNull(4)) // never checked: the first daily check won't notify
            assertEquals(1, c.count)
        }
        db.query("SELECT COUNT(*) FROM cached_movies").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
        }
    }

    @Test
    fun sixZeroWatchlistReachesSevenZero() {
        helper.createDatabase(DB, 2).use { db ->
            db.execSQL(
                "INSERT INTO watchlist (id, addedAt, watchedAt, streaming, streamingRegion, streamingCheckedAt, title, " +
                    "originalTitle, posterPath, overview, releaseDate, voteAverage, voteCount) VALUES " +
                    "(7, 2000, 3000, '[]', 'MY', 2500, 'Heat', 'Heat', '/h.jpg', 'L.A.', '1995-12-15', 7.9, 7000)"
            )
            db.execSQL(
                "INSERT INTO cached_movies (category, id, position, page, title, originalTitle, posterPath, overview, " +
                    "releaseDate, voteAverage, voteCount) VALUES ('popular|en-US', 1, 0, 1, 'x', 'x', null, null, null, null, 0)"
            )
        }

        // Validates against the v3 schema: re-keyed on (mediaType, id), with the new columns.
        val db = helper.runMigrationsAndValidate(DB, 3, true, MIGRATION_2_3)

        db.query(
            "SELECT id, title, addedAt, watchedAt, streamingRegion, refreshedAt, mediaType, myRating, remindKind, " +
                "streaming, posterPath FROM watchlist"
        ).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(7, c.getInt(0))
            assertEquals("Heat", c.getString(1))
            assertEquals(2000L, c.getLong(2))
            assertEquals(3000L, c.getLong(3))
            assertEquals("MY", c.getString(4))
            // Its info was fetched when it was added.
            assertEquals(2000L, c.getLong(5))
            assertEquals("movie", c.getString(6))
            assertTrue(c.isNull(7))
            assertTrue(c.isNull(8))
            assertEquals("[]", c.getString(9))
            assertEquals("/h.jpg", c.getString(10))
            assertEquals(1, c.count)
        }
        // Undated list pages can't be aged, so they are dropped.
        db.query("SELECT COUNT(*) FROM cached_movies").use { c ->
            c.moveToFirst()
            assertEquals(0, c.getInt(0))
        }
    }

    @Test
    fun fiveZeroFavoritesReachSevenZero() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO favorites (id, addedAt, title, originalTitle, posterPath, overview, releaseDate, " +
                    "voteAverage, voteCount) VALUES (42, 1000, 'Alien', 'Alien', '/a.jpg', 'Space.', '1979-05-25', 8.2, 15000)"
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 3, true, MIGRATION_1_2, MIGRATION_2_3)

        db.query("SELECT id, watchedAt, refreshedAt, mediaType FROM watchlist").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(42, c.getInt(0))
            assertTrue(c.isNull(1))
            assertEquals(1000L, c.getLong(2))
            assertEquals("movie", c.getString(3))
        }
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
