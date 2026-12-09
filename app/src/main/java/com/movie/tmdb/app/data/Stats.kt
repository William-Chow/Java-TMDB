package com.movie.tmdb.app.data

import com.movie.tmdb.app.model.MediaType
import java.time.Instant
import java.time.ZoneId

/** One year of watching, for the stats page and its shareable card. */
data class YearStats(
    val year: Int,
    val films: Int,
    val series: Int,
    /** Sum of the films' runtimes; [filmsWithoutRuntime] were left out. */
    val filmMinutes: Int,
    val filmsWithoutRuntime: Int,
    /** Titles finished in each month, January first. */
    val byMonth: List<Int>,
    /** TMDB genre id → titles, most watched first. */
    val topGenres: List<Pair<Int, Int>>,
    /** Average of the user's ratings, in half stars (1–10); null with nothing rated. */
    val averageRating: Double?,
    val rated: Int,
    /** Best rated first, then most recent. */
    val favourites: List<WatchlistEntity>
) {
    val total: Int get() = films + series
}

object Stats {

    /** Years with anything watched, newest first, always including [currentYear]. */
    fun years(watched: List<WatchlistEntity>, currentYear: Int, zone: ZoneId = ZoneId.systemDefault()): List<Int> =
        (watched.mapNotNull { it.watchedAt?.let { at -> yearOf(at, zone) } } + currentYear).distinct().sortedDescending()

    fun forYear(watched: List<WatchlistEntity>, year: Int, zone: ZoneId = ZoneId.systemDefault()): YearStats {
        val inYear = watched.filter { it.watchedAt?.let { at -> yearOf(at, zone) } == year }
        val films = inYear.filter { it.type == MediaType.MOVIE }
        val byMonth = MutableList(MONTHS) { 0 }
        inYear.forEach { entry ->
            val month = Instant.ofEpochMilli(entry.watchedAt!!).atZone(zone).monthValue
            byMonth[month - 1]++
        }
        val genres = inYear.flatMap { it.genres.distinct() }
            .groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
        val ratings = inYear.mapNotNull { it.myRating }
        return YearStats(
            year = year,
            films = films.size,
            series = inYear.size - films.size,
            filmMinutes = films.sumOf { it.runtime ?: 0 },
            filmsWithoutRuntime = films.count { it.runtime == null || it.runtime == 0 },
            byMonth = byMonth,
            topGenres = genres.take(TOP_GENRES),
            averageRating = ratings.takeIf { it.isNotEmpty() }?.average(),
            rated = ratings.size,
            favourites = inYear.sortedWith(
                compareByDescending<WatchlistEntity> { it.myRating ?: 0 }.thenByDescending { it.watchedAt }
            ).take(FAVOURITES)
        )
    }

    fun yearOf(millis: Long, zone: ZoneId = ZoneId.systemDefault()): Int = Instant.ofEpochMilli(millis).atZone(zone).year

    private const val MONTHS = 12
    private const val TOP_GENRES = 5
    private const val FAVOURITES = 10
}
