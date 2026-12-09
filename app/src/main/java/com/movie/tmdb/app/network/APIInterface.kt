package com.movie.tmdb.app.network

import com.movie.tmdb.app.model.FindResult
import com.movie.tmdb.app.model.GenreList
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.Person
import com.movie.tmdb.app.model.ProviderList
import com.movie.tmdb.app.model.Result
import com.movie.tmdb.app.model.WatchProviders
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * [language] is an ISO 639-1 code with an optional country (es-AR, pt-BR), so titles and
 * overviews come back in the user's language where TMDB has a translation. `type` is a
 * [com.movie.tmdb.app.model.MediaType] path: "movie" or "tv".
 */
interface APIInterface {

    /** [list] is a [com.movie.tmdb.app.model.MovieCategory] path: popular, top_rated, on_the_air… */
    @GET("{type}/{list}")
    suspend fun getList(
        @Path("type") type: String,
        @Path("list") list: String,
        @Query("api_key") apiKey: String,
        @Query("page") page: Int,
        @Query("language") language: String,
        /** Only for now_playing and upcoming: cinema releases in this country. */
        @Query("region") region: String? = null
    ): Result

    /** Titles the user's own services stream in [region], most popular first. */
    @GET("discover/{type}?sort_by=popularity.desc&with_watch_monetization_types=flatrate%7Cfree%7Cads")
    suspend fun discoverOnServices(
        @Path("type") type: String,
        @Query("api_key") apiKey: String,
        @Query("page") page: Int,
        @Query("language") language: String,
        @Query("watch_region") region: String,
        /** Provider ids joined with "|", which TMDB reads as "any of". */
        @Query("with_watch_providers") providers: String,
        /** One TMDB genre id, or null for every genre. */
        @Query("with_genres") genres: String?
    ): Result

    /**
     * A film or series. The detail screen appends cast, trailers, recommendations, where to
     * watch (and for films the release dates) to this one request; refreshes append nothing.
     */
    @GET("{type}/{id}")
    suspend fun getTitle(
        @Path("type") type: String,
        @Path("id") id: Int,
        @Query("api_key") apiKey: String,
        @Query("language") language: String,
        @Query("append_to_response", encoded = true) append: String? = null,
        /** Trailers are often only in English, so English and untagged videos are included too. */
        @Query("include_video_language") videoLanguages: String? = null
    ): Movie

    /** An IMDb id ("tt0111161") → the TMDB film or series, for importing IMDb lists. */
    @GET("find/{external_id}?external_source=imdb_id")
    suspend fun findByImdbId(
        @Path("external_id") imdbId: String,
        @Query("api_key") apiKey: String,
        @Query("language") language: String
    ): FindResult

    @GET("{type}/{id}/watch/providers")
    suspend fun getWatchProviders(
        @Path("type") type: String,
        @Path("id") id: Int,
        @Query("api_key") apiKey: String
    ): WatchProviders

    @GET("watch/providers/movie")
    suspend fun getProvidersIn(
        @Query("api_key") apiKey: String,
        @Query("watch_region") region: String,
        @Query("language") language: String
    ): ProviderList

    @GET("search/{type}")
    suspend fun search(
        @Path("type") type: String,
        @Query("api_key") apiKey: String,
        @Query("query") query: String,
        @Query("page") page: Int,
        @Query("language") language: String,
        /** Narrows a film search to one release year; used to match imported lists. */
        @Query("primary_release_year") year: Int? = null,
        /** The same for series. */
        @Query("first_air_date_year") firstAirYear: Int? = null
    ): Result

    /** Someone's page: their details plus every film and series they acted in or worked on. */
    @GET("person/{id}")
    suspend fun getPerson(
        @Path("id") id: Int,
        @Query("api_key") apiKey: String,
        @Query("language") language: String,
        @Query("append_to_response") append: String? = "combined_credits"
    ): Person

    @GET("genre/{type}/list")
    suspend fun getGenres(
        @Path("type") type: String,
        @Query("api_key") apiKey: String,
        @Query("language") language: String
    ): GenreList
}
