package com.movie.tmdb.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.movie.tmdb.app.data.MIGRATION_1_2
import com.movie.tmdb.app.data.TmdbDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 5.0 users' favorites must arrive in 6.0 as "to watch", with nothing lost. */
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

    private companion object {
        const val DB = "migration-test.db"
    }
}
