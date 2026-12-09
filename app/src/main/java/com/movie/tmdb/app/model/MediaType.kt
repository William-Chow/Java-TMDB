package com.movie.tmdb.app.model

/** TMDB keeps films and series apart: separate endpoints, and ids that can collide. */
enum class MediaType(val path: String) {
    MOVIE("movie"),
    TV("tv");

    companion object {
        /** TMDB's `media_type` (or our stored column); anything unknown is a film, as before 7.0. */
        fun from(value: String?): MediaType = if (value == TV.path) TV else MOVIE
    }
}
