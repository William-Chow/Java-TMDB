package com.movie.tmdb.app.model

import androidx.annotation.StringRes
import com.movie.tmdb.app.R

/**
 * The browse tabs. Most are TMDB list endpoints under `movie/`; [ON_MY_SERVICES] is a discover
 * query for what the user's own streaming services carry in their country.
 */
enum class MovieCategory(
    val path: String,
    @param:StringRes val labelRes: Int,
    /** Lists whose content depends on the country: TMDB takes a `region` for these. */
    val regional: Boolean = false
) {
    ON_MY_SERVICES("services", R.string.category_my_services, regional = true),
    POPULAR("popular", R.string.category_popular),
    NOW_PLAYING("now_playing", R.string.category_now_playing, regional = true),
    UPCOMING("upcoming", R.string.category_upcoming, regional = true),
    TOP_RATED("top_rated", R.string.category_top_rated)
}
