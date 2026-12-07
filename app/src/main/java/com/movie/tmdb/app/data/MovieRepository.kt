package com.movie.tmdb.app.data

import com.movie.tmdb.app.BuildConfig
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.MovieCategory
import com.movie.tmdb.app.model.Provider
import com.movie.tmdb.app.model.Result
import com.movie.tmdb.app.network.APIInterface
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.io.IOException

/** A watchlist film that a service started streaming since the last check. */
data class StreamingAlert(val movieId: Int, val title: String, val providers: List<StreamingProvider>)

/**
 * Browse lists are served from Room and refreshed from the network, so they survive going
 * offline. Search results are transient and never cached. The watchlist lives only in Room.
 */
class MovieRepository(
    private val api: APIInterface,
    private val movieDao: MovieDao,
    private val watchlistDao: WatchlistDao,
    private val settings: SettingsStore,
    /** Supplied by `tmdb.apiKey` in the git-ignored local.properties. */
    private val apiKey: String = BuildConfig.TMDB_API_KEY,
    private val now: () -> Long = System::currentTimeMillis,
    private val language: () -> String = { TmdbLanguage.current() }
) {

    /** One repository per app (see AppContainer), so this covers every screen's toggles. */
    private val watchlistLock = Mutex()

    /**
     * Rows are cached per list, country (where it matters), language and, for "on my services",
     * the services picked, so switching any of them never shows another combination's rows.
     */
    fun cacheKey(category: MovieCategory): String = buildString {
        append(category.path)
        if (category.regional) append('|').append(settings.region.value)
        append('|').append(language())
        if (category == MovieCategory.ON_MY_SERVICES) {
            append('|').append(settings.serviceIds.value.sorted().joinToString(","))
        }
    }

    fun observeCategory(cacheKey: String): Flow<List<Movie>> =
        movieDao.observeCategory(cacheKey).map { entities -> entities.map(CachedMovieEntity::toMovie) }

    suspend fun cachedCount(cacheKey: String): Int = movieDao.countFor(cacheKey)

    /** Fetches one page, writes it through to the cache, and returns the total page count. */
    suspend fun loadCategoryPage(category: MovieCategory, cacheKey: String, page: Int): Int {
        val region = settings.region.value
        val result = when (category) {
            MovieCategory.ON_MY_SERVICES -> api.discoverOnServices(
                apiKey = apiKey,
                page = page,
                language = language(),
                region = region,
                providers = settings.serviceIds.value.sorted().joinToString("|")
            )

            else -> api.getMovieList(
                list = category.path,
                apiKey = apiKey,
                page = page,
                language = language(),
                region = region.takeIf { category.regional }
            )
        }
        val entities = result.results.orEmpty().mapIndexed { index, movie ->
            movie.toCacheEntity(cacheKey, (page - 1) * PAGE_SIZE + index, page)
        }
        if (page == 1) {
            movieDao.replaceCategory(cacheKey, entities)
        } else {
            movieDao.insertAll(entities)
        }
        return result.totalPages
    }

    suspend fun search(query: String, page: Int): Result = api.getSearch(apiKey, query, page, language())

    /**
     * TMDB leaves the overview empty where nobody has translated it, so that one field falls back
     * to English. A saved film also gets its where-to-watch snapshot refreshed on the way.
     */
    suspend fun movieDetail(movieId: Int): Movie {
        val lang = language()
        var movie = api.getMovie(movieId, apiKey, lang, TmdbLanguage.videoLanguages(lang))
        if (movie.overview.isNullOrBlank() && !lang.startsWith("en")) {
            val english = runCatching {
                api.getMovie(movieId, apiKey, ENGLISH, TmdbLanguage.videoLanguages(ENGLISH))
            }.getOrNull()
            if (english != null) movie = movie.copy(overview = english.overview)
        }
        val region = settings.region.value
        val streaming = movie.watchProviders?.results?.get(region)?.streaming.orEmpty()
        watchlistLock.withLock {
            val saved = watchlistDao.get(movieId)
            if (saved != null && saved.watchedAt == null) {
                watchlistDao.setStreaming(movieId, StreamingSnapshot.encode(StreamingSnapshot.of(streaming)), region, now())
            }
        }
        return movie
    }

    /** Every service TMDB lists for the user's country, most prominent first. */
    suspend fun providersInRegion(): List<Provider> =
        api.getProvidersIn(apiKey, settings.region.value, language()).results.orEmpty()
            .distinctBy { it.id }
            .sortedBy { it.displayPriority }

    fun observeToWatch(): Flow<List<WatchlistEntity>> = watchlistDao.observeToWatch()

    fun observeWatched(): Flow<List<WatchlistEntity>> = watchlistDao.observeWatched()

    /** Movie id → watched? Missing ids are not saved. */
    fun observeWatchStates(): Flow<Map<Int, Boolean>> =
        watchlistDao.observeStates().map { rows -> rows.associate { it.id to (it.watchedAt != null) } }

    /**
     * Returns the new state: true if the movie is now saved. Toggles are serialized so a double
     * tap can't read the same state twice and leave the bookmark where it started.
     * [streaming], when known, becomes the baseline the daily check compares against.
     */
    suspend fun toggleWatchlist(movie: Movie, streaming: List<Provider>? = null): Boolean =
        watchlistLock.withLock {
            if (watchlistDao.get(movie.id) != null) {
                watchlistDao.remove(movie.id)
                false
            } else {
                watchlistDao.upsert(movie.toWatchlistEntity(now()).withStreaming(streaming))
                true
            }
        }

    /** Marks a film watched (saving it first if needed), or moves it back to "to watch". */
    suspend fun setWatched(movie: Movie, watched: Boolean) = watchlistLock.withLock {
        val saved = watchlistDao.get(movie.id)
        when {
            saved == null && watched ->
                watchlistDao.upsert(movie.toWatchlistEntity(now()).copy(watchedAt = now()))

            saved != null -> watchlistDao.setWatchedAt(movie.id, if (watched) now() else null)
        }
    }

    suspend fun removeFromWatchlist(movieId: Int) = watchlistLock.withLock { watchlistDao.remove(movieId) }

    /**
     * The daily check: refreshes where each "to watch" film streams in the user's country and
     * returns the films that a service (one of theirs, if they picked any) newly carries.
     */
    suspend fun checkStreaming(): List<StreamingAlert> {
        val region = settings.region.value
        val myServices = settings.serviceIds.value
        val alerts = mutableListOf<StreamingAlert>()
        for (entry in watchlistDao.toWatch().take(MAX_CHECKED)) {
            val providers = try {
                api.getWatchProviders(entry.id, apiKey).results?.get(region)?.streaming.orEmpty()
            } catch (_: HttpException) {
                continue // One film TMDB no longer serves (e.g. a 404) must not block the rest.
            } catch (_: IOException) {
                // Connection dropped: keep the alerts found so far (their snapshots are already
                // saved, so they would never fire again); the rest are checked on the next run.
                break
            }
            val current = StreamingSnapshot.of(providers)
            val before = StreamingSnapshot.decode(entry.streaming)
                .takeIf { entry.streamingRegion == region }
            val added = StreamingAlerts.newlyStreaming(before, current, myServices)
            watchlistLock.withLock {
                // Skip films removed or watched while the check was running.
                val still = watchlistDao.get(entry.id)
                if (still != null && still.watchedAt == null) {
                    watchlistDao.setStreaming(entry.id, StreamingSnapshot.encode(current), region, now())
                    if (added.isNotEmpty()) {
                        val title = entry.summary.title ?: entry.summary.originalTitle.orEmpty()
                        alerts += StreamingAlert(entry.id, title, added)
                    }
                }
            }
        }
        return alerts
    }

    private fun WatchlistEntity.withStreaming(streaming: List<Provider>?): WatchlistEntity =
        if (streaming == null) this
        else copy(
            streaming = StreamingSnapshot.encode(StreamingSnapshot.of(streaming)),
            streamingRegion = settings.region.value,
            streamingCheckedAt = now()
        )

    private companion object {
        /** TMDB list endpoints return 20 items per page. */
        const val PAGE_SIZE = 20

        const val ENGLISH = "en-US"

        /** Keeps one daily check to a few seconds of requests even for a huge watchlist. */
        const val MAX_CHECKED = 200
    }
}
