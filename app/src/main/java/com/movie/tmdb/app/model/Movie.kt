package com.movie.tmdb.app.model

import com.google.gson.annotations.SerializedName

data class Movie(
    @SerializedName("adult")
    val adult: Boolean = false,

    @SerializedName("backdrop_path")
    val backdropPath: String? = null,

    @SerializedName("budget")
    val budget: Long? = null,

    @SerializedName("homepage")
    val homepage: String? = null,

    @SerializedName("id")
    val id: Int = 0,

    @SerializedName("imdb_id")
    val imdbId: String? = null,

    @SerializedName("original_language")
    val originalLanguage: String? = null,

    // Series call these name / original_name / first_air_date; one class serves both.
    @SerializedName(value = "original_title", alternate = ["original_name"])
    val originalTitle: String? = null,

    @SerializedName("overview")
    val overview: String? = null,

    @SerializedName("popularity")
    val popularity: Double? = null,

    @SerializedName("poster_path")
    val posterPath: String? = null,

    @SerializedName(value = "release_date", alternate = ["first_air_date"])
    val releaseDate: String? = null,

    @SerializedName("revenue")
    val revenue: Long? = null,

    @SerializedName("runtime")
    val runtime: Int? = null,

    @SerializedName("genres")
    val genres: List<Genre>? = null,

    @SerializedName("status")
    val status: String? = null,

    @SerializedName("tagline")
    val tagline: String? = null,

    @SerializedName(value = "title", alternate = ["name"])
    val title: String? = null,

    @SerializedName("video")
    val video: Boolean? = null,

    @SerializedName("vote_average")
    val voteAverage: Double? = null,

    @SerializedName("vote_count")
    val voteCount: Int = 0,

    /**
     * "movie" or "tv". TMDB sends it only on mixed lists (a person's credits); the repository
     * stamps it on everything else, so [type] is always right once a title leaves it.
     */
    @SerializedName("media_type")
    val mediaType: String? = null,

    /** On list results; the detail request has [genres] instead. */
    @SerializedName("genre_ids")
    val genreIds: List<Int>? = null,

    // Series only.
    @SerializedName("number_of_seasons")
    val numberOfSeasons: Int? = null,

    @SerializedName("episode_run_time")
    val episodeRunTime: List<Int>? = null,

    @SerializedName("next_episode_to_air")
    val nextEpisode: Episode? = null,

    @SerializedName("last_air_date")
    val lastAirDate: String? = null,

    @SerializedName("in_production")
    val inProduction: Boolean? = null,

    @SerializedName("created_by")
    val createdBy: List<CrewMember>? = null,

    // On a person's credits: the part played, or the job done.
    @SerializedName("character")
    val character: String? = null,

    @SerializedName("job")
    val job: String? = null,

    @SerializedName("episode_count")
    val episodeCount: Int? = null,

    // Populated only on the detail request, via append_to_response.
    @SerializedName("credits")
    val credits: Credits? = null,

    @SerializedName("videos")
    val videos: Videos? = null,

    @SerializedName("recommendations")
    val recommendations: Result? = null,

    @SerializedName("similar")
    val similar: Result? = null,

    @SerializedName("watch/providers")
    val watchProviders: WatchProviders? = null,

    @SerializedName("release_dates")
    val releaseDates: ReleaseDates? = null
) {
    val type: MediaType get() = MediaType.from(mediaType)

    val isTv: Boolean get() = type == MediaType.TV

    /** Unique across films and series (their TMDB ids overlap). */
    val key: String get() = keyOf(type, id)

    /** This title, marked as [type]. */
    fun withType(type: MediaType): Movie = if (mediaType == type.path) this else copy(mediaType = type.path)

    /** Minutes: a film's runtime, or a series' typical episode length. */
    val minutes: Int? get() = runtime?.takeIf { it > 0 } ?: episodeRunTime?.firstOrNull { it > 0 }

    /** Genre ids from either the list shape or the detail shape. */
    val allGenreIds: List<Int> get() = genreIds ?: genres.orEmpty().map { it.id }

    /**
     * "More like this": TMDB's recommendations (what people who liked this also liked) read far
     * better than `similar` (shared keywords and genres), which stays as the fallback for films
     * too obscure to have recommendations.
     */
    val related: List<Movie>
        get() = recommendations?.results.orEmpty().ifEmpty { similar?.results.orEmpty() }

    val trailerUrl: String?
        get() = videos?.results
            ?.filter { it.isYouTube && it.type.equals("Trailer", ignoreCase = true) }
            ?.minByOrNull { if (it.official) 0 else 1 }
            ?.watchUrl

    companion object {
        fun keyOf(type: MediaType, id: Int) = "${type.path}:$id"
    }
}
