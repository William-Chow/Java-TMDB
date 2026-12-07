package com.movie.tmdb.app.network

import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.ProviderList
import com.movie.tmdb.app.model.Result
import com.movie.tmdb.app.model.WatchProviders
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * [language] is an ISO 639-1 code with an optional country (es-AR, pt-BR), so titles and
 * overviews come back in the user's language where TMDB has a translation.
 */
interface APIInterface {

    /** [list] is a [com.movie.tmdb.app.model.MovieCategory] path: popular, top_rated, ... */
    @GET("movie/{list}")
    suspend fun getMovieList(
        @Path("list") list: String,
        @Query("api_key") apiKey: String,
        @Query("page") page: Int,
        @Query("language") language: String,
        /** Only for now_playing and upcoming: cinema releases in this country. */
        @Query("region") region: String? = null
    ): Result

    /** Films the user's own services stream in [region], most popular first. */
    @GET("discover/movie?sort_by=popularity.desc&with_watch_monetization_types=flatrate%7Cfree%7Cads")
    suspend fun discoverOnServices(
        @Query("api_key") apiKey: String,
        @Query("page") page: Int,
        @Query("language") language: String,
        @Query("watch_region") region: String,
        /** Provider ids joined with "|", which TMDB reads as "any of". */
        @Query("with_watch_providers") providers: String
    ): Result

    // Cast, trailers, recommendations and where to watch ride along on the one detail request.
    // Trailers are often only in English, so English and untagged videos are included too.
    @GET("movie/{movie_id}?append_to_response=credits,videos,similar,watch/providers")
    suspend fun getMovie(
        @Path("movie_id") movieId: Int,
        @Query("api_key") apiKey: String,
        @Query("language") language: String,
        @Query("include_video_language") videoLanguages: String
    ): Movie

    @GET("movie/{movie_id}/watch/providers")
    suspend fun getWatchProviders(
        @Path("movie_id") movieId: Int,
        @Query("api_key") apiKey: String
    ): WatchProviders

    @GET("watch/providers/movie")
    suspend fun getProvidersIn(
        @Query("api_key") apiKey: String,
        @Query("watch_region") region: String,
        @Query("language") language: String
    ): ProviderList

    @GET("search/movie")
    suspend fun getSearch(
        @Query("api_key") apiKey: String,
        @Query("query") query: String,
        @Query("page") page: Int,
        @Query("language") language: String
    ): Result
}
