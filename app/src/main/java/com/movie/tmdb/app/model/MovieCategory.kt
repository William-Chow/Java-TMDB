package com.movie.tmdb.app.model

import androidx.annotation.StringRes
import com.movie.tmdb.app.R

/**
 * The browse tabs. Most are TMDB list endpoints under `movie/` or `tv/`; [ON_MY_SERVICES] is a
 * discover query for what the user's own streaming services carry in their country.
 */
enum class MovieCategory(
    val path: String,
    @param:StringRes val labelRes: Int,
    /** Lists whose content depends on the country: TMDB takes a `region` for these. */
    val regional: Boolean = false,
    /** Which of films and series have this list. */
    val types: Set<MediaType> = setOf(MediaType.MOVIE, MediaType.TV)
) {
    ON_MY_SERVICES("services", R.string.category_my_services, regional = true),
    POPULAR("popular", R.string.category_popular),
    NOW_PLAYING("now_playing", R.string.category_now_playing, regional = true, types = setOf(MediaType.MOVIE)),
    UPCOMING("upcoming", R.string.category_upcoming, regional = true, types = setOf(MediaType.MOVIE)),
    ON_THE_AIR("on_the_air", R.string.category_on_the_air, types = setOf(MediaType.TV)),
    TOP_RATED("top_rated", R.string.category_top_rated);

    /** The tab to land on after switching between films and series. */
    fun counterpartFor(type: MediaType): MovieCategory = when {
        type in types -> this
        this == ON_THE_AIR -> NOW_PLAYING
        else -> ON_THE_AIR
    }

    companion object {
        fun forType(type: MediaType): List<MovieCategory> = entries.filter { type in it.types }
    }
}
