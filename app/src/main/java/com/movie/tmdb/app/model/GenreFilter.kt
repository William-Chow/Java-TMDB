package com.movie.tmdb.app.model

import androidx.annotation.StringRes
import com.movie.tmdb.app.R

/**
 * The genres "On my services" can be narrowed to, with labels of our own so the chips work
 * offline and read naturally in every language the app speaks. Films and series use different
 * TMDB genre ids (series fold action into "Action & Adventure", sci-fi into "Sci-Fi & Fantasy"
 * and have no horror or romance), so each entry carries both, null where one side has none.
 */
enum class GenreFilter(val movieId: Int?, val tvId: Int?, @param:StringRes val labelRes: Int) {
    ACTION(28, 10759, R.string.genre_action),
    COMEDY(35, 35, R.string.genre_comedy),
    DRAMA(18, 18, R.string.genre_drama),
    CRIME(80, 80, R.string.genre_crime),
    THRILLER(53, null, R.string.genre_thriller),
    MYSTERY(9648, 9648, R.string.genre_mystery),
    HORROR(27, null, R.string.genre_horror),
    ROMANCE(10749, null, R.string.genre_romance),
    SCIENCE_FICTION(878, 10765, R.string.genre_science_fiction),
    ANIMATION(16, 16, R.string.genre_animation),
    FAMILY(10751, 10751, R.string.genre_family),
    KIDS(null, 10762, R.string.genre_kids),
    REALITY(null, 10764, R.string.genre_reality),
    DOCUMENTARY(99, 99, R.string.genre_documentary);

    fun idFor(type: MediaType): Int? = if (type == MediaType.TV) tvId else movieId

    companion object {
        fun forType(type: MediaType): List<GenreFilter> = entries.filter { it.idFor(type) != null }

        /** Our label for a TMDB genre id, when it is one of ours. */
        fun labelFor(genreId: Int): Int? = entries.firstOrNull { it.movieId == genreId || it.tvId == genreId }?.labelRes
    }
}
