package com.movie.tmdb.app

import com.movie.tmdb.app.data.CachedMovieEntity
import com.movie.tmdb.app.data.MovieDao
import com.movie.tmdb.app.data.SettingsStore
import com.movie.tmdb.app.data.WatchState
import com.movie.tmdb.app.data.WatchlistDao
import com.movie.tmdb.app.data.WatchlistEntity
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.Provider
import com.movie.tmdb.app.model.ProviderList
import com.movie.tmdb.app.model.RegionProviders
import com.movie.tmdb.app.model.Result
import com.movie.tmdb.app.model.WatchProviders
import com.movie.tmdb.app.network.APIInterface
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.yield

fun movie(id: Int, title: String = "Movie $id") = Movie(id = id, title = title)

fun page(movies: List<Movie>, page: Int = 1, totalPages: Int = 1) =
    Result(page = page, totalPages = totalPages, results = movies)

class FakeApi : APIInterface {

    val listCalls = mutableListOf<Pair<String, Int>>()
    /** The `region` sent with each list call, in order (null for lists that take none). */
    val listRegions = mutableListOf<String?>()
    val discoverCalls = mutableListOf<Triple<String, String, Int>>()
    val searchCalls = mutableListOf<Pair<String, Int>>()
    val detailCalls = mutableListOf<Pair<Int, String>>()
    val providerCalls = mutableListOf<Int>()

    var listResponse: suspend (String, Int) -> Result = { _, p -> page(emptyList(), p) }
    var discoverResponse: suspend (String, Int) -> Result = { _, p -> page(emptyList(), p) }
    var searchResponse: suspend (String, Int) -> Result = { _, p -> page(emptyList(), p) }
    var detailResponse: suspend (Int) -> Movie = { movie(it) }
    var detailResponseIn: suspend (Int, String) -> Movie = { id, _ -> detailResponse(id) }
    var providersResponse: suspend (Int) -> WatchProviders = { WatchProviders() }
    var regionProviders: List<Provider> = emptyList()

    override suspend fun getMovieList(list: String, apiKey: String, page: Int, language: String, region: String?): Result {
        listCalls += list to page
        listRegions += region
        return listResponse(list, page)
    }

    override suspend fun discoverOnServices(
        apiKey: String,
        page: Int,
        language: String,
        region: String,
        providers: String
    ): Result {
        discoverCalls += Triple(region, providers, page)
        return discoverResponse(providers, page)
    }

    override suspend fun getSearch(apiKey: String, query: String, page: Int, language: String): Result {
        searchCalls += query to page
        return searchResponse(query, page)
    }

    override suspend fun getMovie(movieId: Int, apiKey: String, language: String, videoLanguages: String): Movie {
        detailCalls += movieId to language
        return detailResponseIn(movieId, language)
    }

    override suspend fun getWatchProviders(movieId: Int, apiKey: String): WatchProviders {
        providerCalls += movieId
        return providersResponse(movieId)
    }

    override suspend fun getProvidersIn(apiKey: String, region: String, language: String): ProviderList =
        ProviderList(regionProviders)
}

class FakeSettings(region: String = "MY", services: Set<Int> = emptySet()) : SettingsStore {
    override val region = MutableStateFlow(region)
    override val serviceIds = MutableStateFlow(services)
    override val alertsEnabled = MutableStateFlow(true)
    override var notificationPermissionAsked = false

    override fun setRegion(region: String) {
        this.region.value = region
        serviceIds.value = emptySet()
    }

    override fun setServiceIds(ids: Set<Int>) {
        serviceIds.value = ids
    }

    override fun setAlertsEnabled(enabled: Boolean) {
        alertsEnabled.value = enabled
    }
}

/** Streaming providers for one country, as TMDB nests them. */
fun providersIn(region: String, vararg flatrate: Provider) =
    WatchProviders(mapOf(region to RegionProviders(flatrate = flatrate.toList())))

fun provider(id: Int, name: String = "Service $id") = Provider(id = id, name = name, displayPriority = id)

class FakeMovieDao : MovieDao {

    private val rows = MutableStateFlow<List<CachedMovieEntity>>(emptyList())

    override fun observeCategory(category: String): Flow<List<CachedMovieEntity>> =
        rows.map { all -> all.filter { it.category == category }.sortedBy { it.position } }

    override suspend fun countFor(category: String): Int = rows.value.count { it.category == category }

    override suspend fun insertAll(movies: List<CachedMovieEntity>) {
        rows.update { current ->
            val byKey = current.associateBy { it.category to it.id }.toMutableMap()
            movies.forEach { byKey[it.category to it.id] = it }
            byKey.values.toList()
        }
    }

    override suspend fun clearCategory(category: String) {
        rows.update { current -> current.filterNot { it.category == category } }
    }
}

class FakeWatchlistDao : WatchlistDao {

    val rows = MutableStateFlow<List<WatchlistEntity>>(emptyList())

    override fun observeToWatch(): Flow<List<WatchlistEntity>> =
        rows.map { all -> all.filter { it.watchedAt == null }.sortedByDescending { it.addedAt } }

    override fun observeWatched(): Flow<List<WatchlistEntity>> =
        rows.map { all -> all.filter { it.watchedAt != null }.sortedByDescending { it.watchedAt } }

    override fun observeStates(): Flow<List<WatchState>> = rows.map { all -> all.map { WatchState(it.id, it.watchedAt) } }

    /** Answers from a snapshot, then suspends like a real query, so check-then-act races can surface. */
    override suspend fun get(id: Int): WatchlistEntity? {
        val answer = rows.value.firstOrNull { it.id == id }
        yield()
        return answer
    }

    override suspend fun toWatch(): List<WatchlistEntity> = rows.value.filter { it.watchedAt == null }

    override suspend fun upsert(entry: WatchlistEntity) {
        rows.update { current -> current.filterNot { it.id == entry.id } + entry }
    }

    override suspend fun remove(id: Int) {
        rows.update { current -> current.filterNot { it.id == id } }
    }

    override suspend fun setWatchedAt(id: Int, watchedAt: Long?) {
        rows.update { current -> current.map { if (it.id == id) it.copy(watchedAt = watchedAt) else it } }
    }

    override suspend fun setStreaming(id: Int, streaming: String?, region: String, checkedAt: Long) {
        rows.update { current ->
            current.map {
                if (it.id == id) it.copy(streaming = streaming, streamingRegion = region, streamingCheckedAt = checkedAt)
                else it
            }
        }
    }
}
