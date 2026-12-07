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

    /** Page 1 is a full refresh: anything the server dropped must not linger. */
    @Transaction
    suspend fun replaceCategory(category: String, movies: List<CachedMovieEntity>) {
        clearCategory(category)
        insertAll(movies)
    }
}

@Dao
interface WatchlistDao {

    @Query("SELECT * FROM watchlist WHERE watchedAt IS NULL ORDER BY addedAt DESC")
    fun observeToWatch(): Flow<List<WatchlistEntity>>

    @Query("SELECT * FROM watchlist WHERE watchedAt IS NOT NULL ORDER BY watchedAt DESC")
    fun observeWatched(): Flow<List<WatchlistEntity>>

    @Query("SELECT id, watchedAt FROM watchlist")
    fun observeStates(): Flow<List<WatchState>>

    @Query("SELECT * FROM watchlist WHERE id = :id")
    suspend fun get(id: Int): WatchlistEntity?

    @Query("SELECT * FROM watchlist WHERE watchedAt IS NULL ORDER BY addedAt DESC")
    suspend fun toWatch(): List<WatchlistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: WatchlistEntity)

    @Query("DELETE FROM watchlist WHERE id = :id")
    suspend fun remove(id: Int)

    @Query("UPDATE watchlist SET watchedAt = :watchedAt WHERE id = :id")
    suspend fun setWatchedAt(id: Int, watchedAt: Long?)

    @Query(
        "UPDATE watchlist SET streaming = :streaming, streamingRegion = :region, " +
            "streamingCheckedAt = :checkedAt WHERE id = :id"
    )
    suspend fun setStreaming(id: Int, streaming: String?, region: String, checkedAt: Long)
}
