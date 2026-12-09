package com.movie.tmdb.app.model

import com.google.gson.annotations.SerializedName

/** `person/{id}?append_to_response=combined_credits`. */
data class Person(
    @SerializedName("id")
    val id: Int = 0,

    @SerializedName("name")
    val name: String? = null,

    @SerializedName("biography")
    val biography: String? = null,

    @SerializedName("birthday")
    val birthday: String? = null,

    @SerializedName("deathday")
    val deathday: String? = null,

    @SerializedName("place_of_birth")
    val placeOfBirth: String? = null,

    @SerializedName("profile_path")
    val profilePath: String? = null,

    /** "Acting", "Directing", "Writing"…: decides which credits lead. */
    @SerializedName("known_for_department")
    val knownFor: String? = null,

    @SerializedName("combined_credits")
    val credits: PersonCredits? = null
)

/** Both films and series; each entry carries `media_type`. */
data class PersonCredits(
    @SerializedName("cast")
    val cast: List<Movie>? = null,

    @SerializedName("crew")
    val crew: List<Movie>? = null
)

/** `genre/{movie|tv}/list`: genre names in the user's language, for the stats page. */
data class GenreList(
    @SerializedName("genres")
    val genres: List<Genre>? = null
)
