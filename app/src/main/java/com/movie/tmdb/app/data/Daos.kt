package com.movie.tmdb.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface MovieDao {

    @Query("SELECT * FROM cached_movies WHERE category = :category ORDER BY position")
    fun observeCategory(category: String): Flow<List<CachedMovieEntity>>

    @Query("SELECT COUNT(*) FROM cached_movies WHERE category = :category")
    suspend fun countFor(category: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(movies: List<CachedMovieEntity>)

    @Query("DELETE FROM cached_movies WHERE category = :category")
    suspend fun clearCategory(category: String)

    /** Drops rows fetched before [cutoff]; returns how many went. */
    @Query("DELETE FROM cached_movies WHERE cachedAt < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long): Int

    /** Page 1 is a full refresh: anything the server dropped must not linger. */
    @Transaction
    suspend fun replaceCategory(category: String, movies: List<CachedMovieEntity>) {
        clearCategory(category)
        insertAll(movies)
    }
}

/** Rows are keyed on (mediaType, id): a film and a series can share a TMDB id. */
@Dao
interface WatchlistDao {

    @Query("SELECT * FROM watchlist WHERE watchedAt IS NULL ORDER BY addedAt DESC")
    fun observeToWatch(): Flow<List<WatchlistEntity>>

    @Query("SELECT * FROM watchlist WHERE watchedAt IS NOT NULL ORDER BY watchedAt DESC")
    fun observeWatched(): Flow<List<WatchlistEntity>>

    @Query("SELECT mediaType, id, watchedAt FROM watchlist")
    fun observeStates(): Flow<List<WatchState>>

    @Query("SELECT * FROM watchlist WHERE mediaType = :type AND id = :id")
    fun observe(type: String, id: Int): Flow<WatchlistEntity?>

    @Query("SELECT * FROM watchlist WHERE mediaType = :type AND id = :id")
    suspend fun get(type: String, id: Int): WatchlistEntity?

    @Query("SELECT * FROM watchlist WHERE watchedAt IS NULL ORDER BY addedAt DESC")
    suspend fun toWatch(): List<WatchlistEntity>

    /** Everything, to watch first, for the CSV export. */
    @Query("SELECT * FROM watchlist ORDER BY watchedAt IS NOT NULL, addedAt DESC")
    suspend fun all(): List<WatchlistEntity>

    @Query("SELECT COUNT(*) FROM watchlist WHERE watchedAt IS NOT NULL")
    suspend fun watchedCount(): Int

    /** Rows whose info was fetched before [cutoff], oldest first. */
    @Query(
        "SELECT * FROM watchlist WHERE COALESCE(refreshedAt, addedAt) < :cutoff " +
            "ORDER BY COALESCE(refreshedAt, addedAt) LIMIT :limit"
    )
    suspend fun staleSince(cutoff: Long, limit: Int): List<WatchlistEntity>

    /** Armed release reminders, the soonest first (undated ones last). */
    @Query("SELECT * FROM watchlist WHERE remindKind IS NOT NULL ORDER BY remindOn IS NULL, remindOn LIMIT :limit")
    suspend fun reminders(limit: Int): List<WatchlistEntity>

    /** Watched rows missing what the stats page needs. */
    @Query(
        "SELECT * FROM watchlist WHERE watchedAt BETWEEN :from AND :to " +
            "AND ((runtime IS NULL AND mediaType = 'movie') OR genreIds IS NULL) LIMIT :limit"
    )
    suspend fun watchedMissingDetails(from: Long, to: Long, limit: Int): List<WatchlistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchlistEntity)

    @Query("DELETE FROM watchlist WHERE mediaType = :type AND id = :id")
    suspend fun remove(type: String, id: Int)

    @Query("UPDATE watchlist SET watchedAt = :watchedAt WHERE mediaType = :type AND id = :id")
    suspend fun setWatchedAt(type: String, id: Int, watchedAt: Long?)

    @Query(
        "UPDATE watchlist SET streaming = :streaming, streamingRegion = :region, " +
            "streamingCheckedAt = :checkedAt WHERE mediaType = :type AND id = :id"
    )
    suspend fun setStreaming(type: String, id: Int, streaming: String?, region: String, checkedAt: Long)

    /** Fresh info from TMDB; [runtime] and [genreIds] only overwrite when TMDB sent them. */
    @Query(
        "UPDATE watchlist SET title = :title, originalTitle = :originalTitle, posterPath = :posterPath, " +
            "overview = :overview, releaseDate = :releaseDate, voteAverage = :voteAverage, " +
            "voteCount = :voteCount, refreshedAt = :refreshedAt, runtime = COALESCE(:runtime, runtime), " +
            "genreIds = COALESCE(:genreIds, genreIds) WHERE mediaType = :type AND id = :id"
    )
    suspend fun setSummary(
        type: String,
        id: Int,
        title: String?,
        originalTitle: String?,
        posterPath: String?,
        overview: String?,
        releaseDate: String?,
        voteAverage: Double?,
        voteCount: Int,
        refreshedAt: Long,
        runtime: Int?,
        genreIds: String?
    )

    /** Marks a row as just refreshed without changing it (TMDB no longer serves the title). */
    @Query("UPDATE watchlist SET refreshedAt = :refreshedAt WHERE mediaType = :type AND id = :id")
    suspend fun setRefreshedAt(type: String, id: Int, refreshedAt: Long)

    @Query(
        "UPDATE watchlist SET myRating = :rating, note = :note, watchedAt = :watchedAt " +
            "WHERE mediaType = :type AND id = :id"
    )
    suspend fun setReview(type: String, id: Int, rating: Int?, note: String?, watchedAt: Long)

    @Query("UPDATE watchlist SET remindKind = :kind, remindOn = :on WHERE mediaType = :type AND id = :id")
    suspend fun setReminder(type: String, id: Int, kind: String?, on: String?)
}
