package com.movie.tmdb.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * There is deliberately no destructive fallback: the watchlist is user data, so every version
 * bump needs a Migration (or an AutoMigration here) built against the schemas exported to
 * app/schemas. cached_movies is only a cache, so a migration that changes it may simply empty it.
 */
@Database(
    entities = [CachedMovieEntity::class, WatchlistEntity::class],
    version = 3,
    exportSchema = true
)
abstract class TmdbDatabase : RoomDatabase() {

    abstract fun movieDao(): MovieDao

    abstract fun watchlistDao(): WatchlistDao

    companion object {
        fun build(context: Context): TmdbDatabase =
            Room.databaseBuilder(context, TmdbDatabase::class.java, "tmdb.db")
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}

/**
 * 5.0 → 6.0: favorites become the "to watch" part of the watchlist, with room for the watched
 * date and the last where-to-watch snapshot. Cache keys now carry country and language, so the
 * old rows could never be read again; they are dropped rather than left to rot.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `favorites` RENAME TO `watchlist`")
        db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `watchedAt` INTEGER")
        db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `streaming` TEXT")
        db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `streamingRegion` TEXT")
        db.execSQL("ALTER TABLE `watchlist` ADD COLUMN `streamingCheckedAt` INTEGER")
        db.execSQL("DELETE FROM `cached_movies`")
    }
}

/**
 * 6.0 → 7.0 (6.1 never shipped, so its changes are folded in here):
 * - TMDB's terms cap caching at six months, so both tables learn when their rows were fetched.
 *   List-cache rows have no such date and are dropped; saved films count as fetched when added.
 * - Series join films, so both tables gain `mediaType`, and the watchlist is re-keyed on
 *   (mediaType, id), which SQLite can only do by copying into a new table.
 * - The watchlist gains runtime and genres (stats), the user's rating and note, and reminders.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE `cached_movies`")
        db.execSQL(CREATE_CACHED_MOVIES)
        db.execSQL(CREATE_WATCHLIST.replace("`watchlist`", "`watchlist_new`"))
        db.execSQL(
            "INSERT INTO `watchlist_new` (`id`, `mediaType`, `addedAt`, `watchedAt`, `streaming`, " +
                "`streamingRegion`, `streamingCheckedAt`, `refreshedAt`, `title`, `originalTitle`, `posterPath`, " +
                "`overview`, `releaseDate`, `voteAverage`, `voteCount`) " +
                "SELECT `id`, 'movie', `addedAt`, `watchedAt`, `streaming`, `streamingRegion`, `streamingCheckedAt`, " +
                "`addedAt`, `title`, `originalTitle`, `posterPath`, `overview`, `releaseDate`, `voteAverage`, " +
                "`voteCount` FROM `watchlist`"
        )
        db.execSQL("DROP TABLE `watchlist`")
        db.execSQL("ALTER TABLE `watchlist_new` RENAME TO `watchlist`")
    }
}

// Room's own CREATE statements for version 3 (app/schemas/.../3.json); the migration test
// validates the result against them.
private const val CREATE_CACHED_MOVIES = "CREATE TABLE IF NOT EXISTS `cached_movies` (`category` TEXT NOT NULL, `id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `page` INTEGER NOT NULL, `cachedAt` INTEGER NOT NULL DEFAULT 0, `mediaType` TEXT NOT NULL DEFAULT 'movie', `title` TEXT, `originalTitle` TEXT, `posterPath` TEXT, `overview` TEXT, `releaseDate` TEXT, `voteAverage` REAL, `voteCount` INTEGER NOT NULL, PRIMARY KEY(`category`, `id`))"
private const val CREATE_WATCHLIST = "CREATE TABLE IF NOT EXISTS `watchlist` (`id` INTEGER NOT NULL, `mediaType` TEXT NOT NULL DEFAULT 'movie', `addedAt` INTEGER NOT NULL, `watchedAt` INTEGER, `streaming` TEXT, `streamingRegion` TEXT, `streamingCheckedAt` INTEGER, `refreshedAt` INTEGER, `runtime` INTEGER, `genreIds` TEXT, `myRating` INTEGER, `note` TEXT, `remindOn` TEXT, `remindKind` TEXT, `title` TEXT, `originalTitle` TEXT, `posterPath` TEXT, `overview` TEXT, `releaseDate` TEXT, `voteAverage` REAL, `voteCount` INTEGER NOT NULL, PRIMARY KEY(`mediaType`, `id`))"
