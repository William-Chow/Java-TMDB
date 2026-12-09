package com.movie.tmdb.app.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import com.movie.tmdb.app.model.Genre
import com.movie.tmdb.app.model.MediaType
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
 * [category] is a cache key: the list, plus the country and language it was fetched for, so a
 * film and a series with the same id never meet in one category.
 */
@Entity(tableName = "cached_movies", primaryKeys = ["category", "id"])
data class CachedMovieEntity(
    val category: String,
    val id: Int,
    val position: Int,
    val page: Int,
    @Embedded val summary: MovieSummary,
    /** When the row was fetched: TMDB's terms allow caching for at most six months. */
    @ColumnInfo(defaultValue = "0") val cachedAt: Long = 0,
    @ColumnInfo(defaultValue = "movie") val mediaType: String = MediaType.MOVIE.path
)

/**
 * A saved film or series: "to watch" while [watchedAt] is null, "watched" after. Version 1 called
 * this table `favorites`; MIGRATION_1_2 renamed it, and MIGRATION_2_3 keyed it on (type, id).
 */
@Entity(tableName = "watchlist", primaryKeys = ["mediaType", "id"])
data class WatchlistEntity(
    val id: Int,
    @ColumnInfo(defaultValue = "movie") val mediaType: String = MediaType.MOVIE.path,
    @Embedded val summary: MovieSummary,
    val addedAt: Long,
    val watchedAt: Long? = null,
    /**
     * Where it streams, as last seen: a JSON array of providers (see StreamingSnapshot), for the
     * badge on the watchlist and to notice when a new service picks the title up. Null until the
     * first check, so that first check never notifies.
     */
    val streaming: String? = null,
    /** The country [streaming] is for; a change of country starts over without notifying. */
    val streamingRegion: String? = null,
    val streamingCheckedAt: Long? = null,
    /**
     * When [summary] was last fetched from TMDB. TMDB's terms cap caching at six months, so the
     * daily job re-fetches rows that get old (which also brings them into the current language).
     */
    val refreshedAt: Long? = null,
    /** Minutes (a series: one episode), for the stats page. */
    val runtime: Int? = null,
    /** TMDB genre ids, comma-separated, for the stats page. */
    val genreIds: String? = null,
    /** The user's own rating in half stars: 1 (½★) to 10 (★★★★★). */
    val myRating: Int? = null,
    val note: String? = null,
    /**
     * A release reminder: [remindKind] (see ReminderKind) while one is armed, and [remindOn]
     * (yyyy-MM-dd) once TMDB has a date for it. A series waiting for its next season to be dated
     * has a kind and no date.
     */
    val remindOn: String? = null,
    val remindKind: String? = null
) {
    val type: MediaType get() = MediaType.from(mediaType)
    val key: String get() = Movie.keyOf(type, id)
    val genres: List<Int> get() = genreIds.orEmpty().split(',').mapNotNull { it.trim().toIntOrNull() }
}

/** One row of [WatchlistDao.observeStates]: enough for the bookmark icons in the grids. */
data class WatchState(val mediaType: String, val id: Int, val watchedAt: Long?)

fun CachedMovieEntity.toMovie() = summary.toMovie(id, MediaType.from(mediaType))

fun WatchlistEntity.toMovie() = summary.toMovie(id, type).copy(
    runtime = runtime,
    genres = genres.map { Genre(id = it) }.ifEmpty { null }
)

fun Movie.toCacheEntity(category: String, position: Int, page: Int, cachedAt: Long = 0) = CachedMovieEntity(
    category = category,
    id = id,
    position = position,
    page = page,
    summary = toSummary(),
    cachedAt = cachedAt,
    mediaType = type.path
)

fun Movie.toWatchlistEntity(addedAt: Long, refreshedAt: Long = addedAt) = WatchlistEntity(
    id = id,
    mediaType = type.path,
    summary = toSummary(),
    addedAt = addedAt,
    refreshedAt = refreshedAt,
    runtime = minutes,
    genreIds = allGenreIds.takeIf { it.isNotEmpty() }?.joinToString(",")
)

fun Movie.toSummary() = MovieSummary(
    title = title,
    originalTitle = originalTitle,
    posterPath = posterPath,
    overview = overview,
    releaseDate = releaseDate,
    voteAverage = voteAverage,
    voteCount = voteCount
)

private fun MovieSummary.toMovie(id: Int, type: MediaType) = Movie(
    id = id,
    title = title,
    originalTitle = originalTitle,
    posterPath = posterPath,
    overview = overview,
    releaseDate = releaseDate,
    voteAverage = voteAverage,
    voteCount = voteCount,
    mediaType = type.path
)
