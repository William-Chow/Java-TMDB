package com.movie.tmdb.app.model

import com.google.gson.annotations.SerializedName

/**
 * `movie/{id}/watch/providers` (also appended to the detail request). The data comes from
 * JustWatch through TMDB, and TMDB's docs require crediting JustWatch wherever it is shown.
 */
data class WatchProviders(
    /** Keyed by ISO 3166-1 country code. */
    @SerializedName("results")
    val results: Map<String, RegionProviders>? = null
)

data class RegionProviders(
    /** TMDB's own "where to watch" page for this movie and country, with the real deep links. */
    @SerializedName("link")
    val link: String? = null,

    @SerializedName("flatrate")
    val flatrate: List<Provider>? = null,

    @SerializedName("free")
    val free: List<Provider>? = null,

    @SerializedName("ads")
    val ads: List<Provider>? = null,

    @SerializedName("rent")
    val rent: List<Provider>? = null,

    @SerializedName("buy")
    val buy: List<Provider>? = null
) {
    /** Watchable without paying per film: subscription, free or with ads. */
    val streaming: List<Provider>
        get() = (flatrate.orEmpty() + free.orEmpty() + ads.orEmpty())
            .distinctBy { it.id }
            .sortedBy { it.displayPriority }
}

data class Provider(
    @SerializedName("provider_id")
    val id: Int = 0,

    @SerializedName("provider_name")
    val name: String? = null,

    @SerializedName("logo_path")
    val logoPath: String? = null,

    @SerializedName("display_priority")
    val displayPriority: Int = Int.MAX_VALUE
)

/** `watch/providers/movie?watch_region=XX`: every service TMDB knows in that country. */
data class ProviderList(
    @SerializedName("results")
    val results: List<Provider>? = null
)
