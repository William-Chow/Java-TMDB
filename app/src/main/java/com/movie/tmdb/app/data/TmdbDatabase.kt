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
    version = 2,
    exportSchema = true
)
abstract class TmdbDatabase : RoomDatabase() {

    abstract fun movieDao(): MovieDao

    abstract fun watchlistDao(): WatchlistDao

    companion object {
        fun build(context: Context): TmdbDatabase =
            Room.databaseBuilder(context, TmdbDatabase::class.java, "tmdb.db")
                .addMigrations(MIGRATION_1_2)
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
