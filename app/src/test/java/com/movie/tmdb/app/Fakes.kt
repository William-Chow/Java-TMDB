package com.movie.tmdb.app

import com.movie.tmdb.app.data.CachedMovieEntity
import com.movie.tmdb.app.data.MovieDao
import com.movie.tmdb.app.data.SettingsStore
import com.movie.tmdb.app.data.WatchState
import com.movie.tmdb.app.data.WatchlistDao
import com.movie.tmdb.app.data.WatchlistEntity
import com.movie.tmdb.app.model.FindResult
import com.movie.tmdb.app.model.GenreList
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.Person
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

/** A series, as TMDB's tv endpoints return it once Layar has stamped the type. */
fun show(id: Int, title: String = "Show $id") = Movie(id = id, title = title, mediaType = "tv")

fun page(movies: List<Movie>, page: Int = 1, totalPages: Int = 1) =
    Result(page = page, totalPages = totalPages, results = movies)

class FakeApi : APIInterface {

    val listCalls = mutableListOf<Pair<String, Int>>()
    /** "movie" or "tv" for each list call, in order. */
    val listTypes = mutableListOf<String>()
    /** The `region` sent with each list call, in order (null for lists that take none). */
    val listRegions = mutableListOf<String?>()
    val discoverCalls = mutableListOf<Triple<String, String, Int>>()
    val discoverTypes = mutableListOf<String>()
    /** The `with_genres` sent with each discover call, in order. */
    val discoverGenres = mutableListOf<String?>()
    val searchCalls = mutableListOf<Pair<String, Int>>()
    val searchTypes = mutableListOf<String>()
    /** The year sent with each search (`primary_release_year` or `first_air_date_year`), in order. */
    val searchYears = mutableListOf<Int?>()
    /** Plain title fetches (no cast or trailers): refreshes, imports, reminders. */
    val basicCalls = mutableListOf<Int>()
    /** `append_to_response` of each plain title fetch, in order. */
    val basicAppends = mutableListOf<String?>()
    val findCalls = mutableListOf<String>()
    /** Full detail-page fetches: id and language. */
    val detailCalls = mutableListOf<Pair<Int, String>>()
    /** "movie" or "tv" for each title fetch of either kind, in order. */
    val titleTypes = mutableListOf<String>()
    val providerCalls = mutableListOf<Int>()
    val personCalls = mutableListOf<Pair<Int, String>>()

    var listResponse: suspend (String, Int) -> Result = { _, p -> page(emptyList(), p) }
    var discoverResponse: suspend (String, Int) -> Result = { _, p -> page(emptyList(), p) }
    var searchResponse: suspend (String, Int) -> Result = { _, p -> page(emptyList(), p) }
    /** Title search with a year; by default the year is ignored. */
    var searchYearResponse: suspend (String, Int?) -> Result = { q, _ -> searchResponse(q, 1) }
    var basicResponse: suspend (Int) -> Movie = { detailResponse(it) }
    var basicResponseIn: suspend (Int, String) -> Movie = { id, _ -> basicResponse(id) }
    var findResponse: suspend (String) -> FindResult = { FindResult() }
    var detailResponse: suspend (Int) -> Movie = { movie(it) }
    var detailResponseIn: suspend (Int, String) -> Movie = { id, _ -> detailResponse(id) }
    var providersResponse: suspend (Int) -> WatchProviders = { WatchProviders() }
    var regionProviders: List<Provider> = emptyList()
    var personResponse: suspend (Int, String) -> Person = { id, _ -> Person(id = id, name = "Person $id") }
    var genreResponse: suspend (String) -> GenreList = { GenreList() }

    override suspend fun getList(type: String, list: String, apiKey: String, page: Int, language: String, region: String?): Result {
        listCalls += list to page
        listTypes += type
        listRegions += region
        return listResponse(list, page)
    }

    override suspend fun discoverOnServices(
        type: String,
        apiKey: String,
        page: Int,
        language: String,
        region: String,
        providers: String,
        genres: String?
    ): Result {
        discoverCalls += Triple(region, providers, page)
        discoverTypes += type
        discoverGenres += genres
        return discoverResponse(providers, page)
    }

    override suspend fun getTitle(
        type: String,
        id: Int,
        apiKey: String,
        language: String,
        append: String?,
        videoLanguages: String?
    ): Movie {
        titleTypes += type
        return if (append?.contains("credits") == true) {
            detailCalls += id to language
            detailResponseIn(id, language)
        } else {
            basicCalls += id
            basicAppends += append
            basicResponseIn(id, language)
        }
    }

    override suspend fun findByImdbId(imdbId: String, apiKey: String, language: String): FindResult {
        findCalls += imdbId
        return findResponse(imdbId)
    }

    override suspend fun getWatchProviders(type: String, id: Int, apiKey: String): WatchProviders {
        providerCalls += id
        return providersResponse(id)
    }

    override suspend fun getProvidersIn(apiKey: String, region: String, language: String): ProviderList =
        ProviderList(regionProviders)

    override suspend fun search(
        type: String,
        apiKey: String,
        query: String,
        page: Int,
        language: String,
        year: Int?,
        firstAirYear: Int?
    ): Result {
        searchCalls += query to page
        searchTypes += type
        val anyYear = year ?: firstAirYear
        searchYears += anyYear
        return if (anyYear == null) searchResponse(query, page) else searchYearResponse(query, anyYear)
    }

    override suspend fun getPerson(id: Int, apiKey: String, language: String, append: String?): Person {
        personCalls += id to language
        return personResponse(id, language)
    }

    override suspend fun getGenres(type: String, apiKey: String, language: String): GenreList = genreResponse(type)
}

class FakeSettings(region: String = "MY", services: Set<Int> = emptySet()) : SettingsStore {
    override val region = MutableStateFlow(region)
    override val serviceIds = MutableStateFlow(services)
    override val alertsEnabled = MutableStateFlow(true)
    override var notificationPermissionAsked = false
    override var reviewAsked = false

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

    override suspend fun deleteOlderThan(cutoff: Long): Int {
        val before = rows.value.size
        rows.update { current -> current.filterNot { it.cachedAt < cutoff } }
        return before - rows.value.size
    }

    val all: List<CachedMovieEntity> get() = rows.value
}

class FakeWatchlistDao : WatchlistDao {

    val rows = MutableStateFlow<List<WatchlistEntity>>(emptyList())

    private fun WatchlistEntity.isRow(type: String, id: Int) = mediaType == type && this.id == id

    private fun update(type: String, id: Int, change: (WatchlistEntity) -> WatchlistEntity) {
        rows.update { current -> current.map { if (it.isRow(type, id)) change(it) else it } }
    }

    /** The row for a film, for tests that only deal in films. */
    fun film(id: Int): WatchlistEntity? = rows.value.firstOrNull { it.isRow("movie", id) }

    override fun observeToWatch(): Flow<List<WatchlistEntity>> =
        rows.map { all -> all.filter { it.watchedAt == null }.sortedByDescending { it.addedAt } }

    override fun observeWatched(): Flow<List<WatchlistEntity>> =
        rows.map { all -> all.filter { it.watchedAt != null }.sortedByDescending { it.watchedAt } }

    override fun observeStates(): Flow<List<WatchState>> =
        rows.map { all -> all.map { WatchState(it.mediaType, it.id, it.watchedAt) } }

    override fun observe(type: String, id: Int): Flow<WatchlistEntity?> =
        rows.map { all -> all.firstOrNull { it.isRow(type, id) } }

    /** Answers from a snapshot, then suspends like a real query, so check-then-act races can surface. */
    override suspend fun get(type: String, id: Int): WatchlistEntity? {
        val answer = rows.value.firstOrNull { it.isRow(type, id) }
        yield()
        return answer
    }

    override suspend fun toWatch(): List<WatchlistEntity> = rows.value.filter { it.watchedAt == null }

    override suspend fun all(): List<WatchlistEntity> =
        rows.value.sortedWith(compareBy<WatchlistEntity> { it.watchedAt != null }.thenByDescending { it.addedAt })

    override suspend fun watchedCount(): Int = rows.value.count { it.watchedAt != null }

    override suspend fun staleSince(cutoff: Long, limit: Int): List<WatchlistEntity> =
        rows.value.filter { (it.refreshedAt ?: it.addedAt) < cutoff }
            .sortedBy { it.refreshedAt ?: it.addedAt }
            .take(limit)

    override suspend fun reminders(limit: Int): List<WatchlistEntity> =
        rows.value.filter { it.remindKind != null }
            .sortedWith(compareBy<WatchlistEntity> { it.remindOn == null }.thenBy { it.remindOn })
            .take(limit)

    override suspend fun watchedMissingDetails(from: Long, to: Long, limit: Int): List<WatchlistEntity> =
        rows.value.filter { row ->
            val at = row.watchedAt
            at != null && at in from..to && ((row.runtime == null && row.mediaType == "movie") || row.genreIds == null)
        }.take(limit)

    override suspend fun setSummary(
        type: String,
        id: Int,
        title: String?,
        originalTitle: String?,
        posterPath: String?,
        overview: String?,
        releaseDate: String?,
        voteAverage: Double?,
        voteCount: Int,
        refreshedAt: Long,
        runtime: Int?,
        genreIds: String?
    ) = update(type, id) {
        it.copy(
            summary = it.summary.copy(
                title = title,
                originalTitle = originalTitle,
                posterPath = posterPath,
                overview = overview,
                releaseDate = releaseDate,
                voteAverage = voteAverage,
                voteCount = voteCount
            ),
            refreshedAt = refreshedAt,
            runtime = runtime ?: it.runtime,
            genreIds = genreIds ?: it.genreIds
        )
    }

    override suspend fun setRefreshedAt(type: String, id: Int, refreshedAt: Long) =
        update(type, id) { it.copy(refreshedAt = refreshedAt) }

    override suspend fun upsert(entry: WatchlistEntity) {
        rows.update { current -> current.filterNot { it.isRow(entry.mediaType, entry.id) } + entry }
    }

    override suspend fun remove(type: String, id: Int) {
        rows.update { current -> current.filterNot { it.isRow(type, id) } }
    }

    override suspend fun setWatchedAt(type: String, id: Int, watchedAt: Long?) =
        update(type, id) { it.copy(watchedAt = watchedAt) }

    override suspend fun setStreaming(type: String, id: Int, streaming: String?, region: String, checkedAt: Long) =
        update(type, id) { it.copy(streaming = streaming, streamingRegion = region, streamingCheckedAt = checkedAt) }

    override suspend fun setReview(type: String, id: Int, rating: Int?, note: String?, watchedAt: Long) =
        update(type, id) { it.copy(myRating = rating, note = note, watchedAt = watchedAt) }

    override suspend fun setReminder(type: String, id: Int, kind: String?, on: String?) =
        update(type, id) { it.copy(remindKind = kind, remindOn = on) }
}
