package com.movie.tmdb.app.data

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.movie.tmdb.app.model.Provider

/** A streaming service as stored in [WatchlistEntity.streaming]. */
data class StreamingProvider(
    @SerializedName("id") val id: Int = 0,
    @SerializedName("name") val name: String? = null,
    @SerializedName("logo") val logoPath: String? = null
)

object StreamingSnapshot {

    private val gson = Gson()

    fun of(providers: List<Provider>): List<StreamingProvider> =
        providers.map { StreamingProvider(it.id, it.name, it.logoPath) }

    fun encode(providers: List<StreamingProvider>): String = gson.toJson(providers.toTypedArray())

    /** Null for "never checked" and for anything unreadable, which both mean "start over". */
    fun decode(json: String?): List<StreamingProvider>? {
        if (json == null) return null
        return runCatching { gson.fromJson(json, Array<StreamingProvider>::class.java)?.toList() }.getOrNull()
    }
}

object StreamingAlerts {

    /**
     * Services that picked the film up since the last check. The first check ([before] null)
     * only records a baseline: a film that was already streaming when it was saved is not news.
     * With [myServices] chosen, only those count; with none chosen, any service does.
     */
    fun newlyStreaming(
        before: List<StreamingProvider>?,
        now: List<StreamingProvider>,
        myServices: Set<Int>
    ): List<StreamingProvider> {
        if (before == null) return emptyList()
        val known = before.mapTo(HashSet()) { it.id }
        return now.filter { it.id !in known && (myServices.isEmpty() || it.id in myServices) }
    }
}
