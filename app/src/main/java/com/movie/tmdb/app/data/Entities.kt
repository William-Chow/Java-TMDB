package com.movie.tmdb.app.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.movie.tmdb.app.model.Movie

/**
 * The [Movie] fields a list card needs, shared by both tables. Embedded without a prefix, so the
 * columns keep their v1 names; `id` stays on each entity because it is part of that table's key.
 */
data class MovieSummary(
    val title: String?,
    val originalTitle: String?,
    val posterPath: String?,
    val overview: String?,
    val releaseDate: String?,
    val voteAverage: Double?,
    val voteCount: Int
)

/**
 * One page-ordered slice of a TMDB list, kept so the app opens with content while offline.
 * [position] preserves the server's ordering, which neither id nor rating reproduces.
 * [category] is a cache key: the list, plus the country and language it was fetched for.
 */
@Entity(tableName = "cached_movies", primaryKeys = ["category", "id"])
data class CachedMovieEntity(
    val category: String,
    val id: Int,
    val position: Int,
    val page: Int,
    @Embedded val summary: MovieSummary
)

/**
 * A saved movie: "to watch" while [watchedAt] is null, "watched" after. Version 1 called this
 * table `favorites`; MIGRATION_1_2 renames it, so favorites saved before 6.0 become "to watch".
 */
@Entity(tableName = "watchlist")
data class WatchlistEntity(
    @PrimaryKey val id: Int,
    @Embedded val summary: MovieSummary,
    val addedAt: Long,
    val watchedAt: Long? = null,
    /**
     * Where it streams, as last seen: a JSON array of providers (see StreamingSnapshot), for the
     * badge on the watchlist and to notice when a new service picks the film up. Null until the
     * first check, so that first check never notifies.
     */
    val streaming: String? = null,
    /** The country [streaming] is for; a change of country starts over without notifying. */
    val streamingRegion: String? = null,
    val streamingCheckedAt: Long? = null
)

/** One row of [WatchlistDao.observeStates]: enough for the bookmark icons in the grids. */
data class WatchState(val id: Int, val watchedAt: Long?)

fun CachedMovieEntity.toMovie() = summary.toMovie(id)

fun WatchlistEntity.toMovie() = summary.toMovie(id)

fun Movie.toCacheEntity(category: String, position: Int, page: Int) = CachedMovieEntity(
    category = category,
    id = id,
    position = position,
    page = page,
    summary = toSummary()
)

fun Movie.toWatchlistEntity(addedAt: Long) = WatchlistEntity(id = id, summary = toSummary(), addedAt = addedAt)

fun Movie.toSummary() = MovieSummary(
    title = title,
    originalTitle = originalTitle,
    posterPath = posterPath,
    overview = overview,
    releaseDate = releaseDate,
    voteAverage = voteAverage,
    voteCount = voteCount
)

private fun MovieSummary.toMovie(id: Int) = Movie(
    id = id,
    title = title,
    originalTitle = originalTitle,
    posterPath = posterPath,
    overview = overview,
    releaseDate = releaseDate,
    voteAverage = voteAverage,
    voteCount = voteCount
)
