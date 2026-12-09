package com.movie.tmdb.app.model

import com.google.gson.annotations.SerializedName

/** `release_dates`, appended to a film's detail request: every country's release events. */
data class ReleaseDates(
    @SerializedName("results")
    val results: List<CountryReleases>? = null
)

data class CountryReleases(
    @SerializedName("iso_3166_1")
    val country: String? = null,

    @SerializedName("release_dates")
    val dates: List<ReleaseEvent>? = null
)

data class ReleaseEvent(
    /** 1 premiere, 2 limited cinema, 3 cinema, 4 digital (rent/buy), 5 physical, 6 TV. */
    @SerializedName("type")
    val type: Int = 0,

    /** ISO 8601 with a time ("2027-03-12T00:00:00.000Z"); the day is what counts. */
    @SerializedName("release_date")
    val date: String? = null
)

/** A series' next (or latest) episode. */
data class Episode(
    @SerializedName("air_date")
    val airDate: String? = null,

    @SerializedName("season_number")
    val seasonNumber: Int = 0,

    @SerializedName("episode_number")
    val episodeNumber: Int = 0,

    @SerializedName("name")
    val name: String? = null
)
