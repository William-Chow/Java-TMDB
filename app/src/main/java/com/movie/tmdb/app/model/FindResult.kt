package com.movie.tmdb.app.model

import com.google.gson.annotations.SerializedName

/** `find/{external_id}?external_source=imdb_id`: the TMDB film or series for an IMDb id, if any. */
data class FindResult(
    @SerializedName("movie_results")
    val movieResults: List<Movie>? = null,

    @SerializedName("tv_results")
    val tvResults: List<Movie>? = null
)
