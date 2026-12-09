package com.movie.tmdb.app.data

import com.movie.tmdb.app.BuildConfig
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.MovieCategory
import com.movie.tmdb.app.model.Person
import com.movie.tmdb.app.model.Provider
import com.movie.tmdb.app.model.Result
import com.movie.tmdb.app.network.APIInterface
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.HttpException
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/** A watchlist title that a service started streaming since the last check. */
data class StreamingAlert(
    val type: MediaType,
    val movieId: Int,
    val title: String,
    val providers: List<StreamingProvider>
)

/** What an import did. [interrupted]: the connection dropped part-way; a re-run finishes it. */
data class ImportReport(
    val added: Int = 0,
    val markedWatched: Int = 0,
    val alreadySaved: Int = 0,
    val unmatched: List<String> = emptyList(),
    val skipped: Int = 0,
    val interrupted: Boolean = false
)

/**
 * Browse lists are served from Room and refreshed from the network, so they survive going
 * offline. Search results are transient and never cached. The watchlist lives only in Room.
 * Films and series go through the same calls, told apart by [MediaType].
 */
class MovieRepository(
    private val api: APIInterface,
    private val movieDao: MovieDao,
    private val watchlistDao: WatchlistDao,
    private val settings: SettingsStore,
    /** Supplied by `tmdb.apiKey` in the git-ignored local.properties. */
    private val apiKey: String = BuildConfig.TMDB_API_KEY,
    private val now: () -> Long = System::currentTimeMillis,
    private val language: () -> String = { TmdbLanguage.current() },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() }
) {

    /** One repository per app (see AppContainer), so this covers every screen's toggles. */
    private val watchlistLock = Mutex()

    /** Today on the user's calendar, as TMDB writes dates. */
    fun today(): String = Instant.ofEpochMilli(now()).atZone(zone()).toLocalDate().toString()

    /**
     * Rows are cached per list, country (where it matters), language and, for "on my services",
     * the services picked, so switching any of them never shows another combination's rows.
     * Series lists carry a "tv:" prefix.
     */
    fun cacheKey(category: MovieCategory, genreId: Int? = null, type: MediaType = MediaType.MOVIE): String = buildString {
        if (type == MediaType.TV) append("tv:")
        append(category.path)
        if (category.regional) append('|').append(settings.region.value)
        append('|').append(language())
        if (category == MovieCategory.ON_MY_SERVICES) {
            append('|').append(settings.serviceIds.value.sorted().joinToString(","))
            if (genreId != null) append("|g").append(genreId)
        }
    }

    fun observeCategory(cacheKey: String): Flow<List<Movie>> =
        movieDao.observeCategory(cacheKey).map { entities -> entities.map(CachedMovieEntity::toMovie) }

    suspend fun cachedCount(cacheKey: String): Int = movieDao.countFor(cacheKey)

    /** Fetches one page, writes it through to the cache, and returns the total page count. */
    suspend fun loadCategoryPage(
        category: MovieCategory,
        cacheKey: String,
        page: Int,
        genreId: Int? = null,
        type: MediaType = MediaType.MOVIE
    ): Int {
        val region = settings.region.value
        val result = when (category) {
            MovieCategory.ON_MY_SERVICES -> api.discoverOnServices(
                type = type.path,
                apiKey = apiKey,
                page = page,
                language = language(),
                region = region,
                providers = settings.serviceIds.value.sorted().joinToString("|"),
                genres = genreId?.toString()
            )

            else -> api.getList(
                type = type.path,
                list = category.path,
                apiKey = apiKey,
                page = page,
                language = language(),
                region = region.takeIf { category.regional }
            )
        }
        val fetchedAt = now()
        val entities = result.results.orEmpty().mapIndexed { index, movie ->
            movie.withType(type).toCacheEntity(cacheKey, (page - 1) * PAGE_SIZE + index, page, fetchedAt)
        }
        if (page == 1) {
            movieDao.replaceCategory(cacheKey, entities)
        } else {
            movieDao.insertAll(entities)
        }
        return result.totalPages
    }

    suspend fun search(query: String, page: Int, type: MediaType = MediaType.MOVIE): Result =
        api.search(type.path, apiKey, query, page, language()).stamped(type)

    /**
     * A film's or series' page. TMDB leaves the overview empty where nobody has translated it, so
     * that one field falls back to English. A saved title also gets its stored info, and (while
     * it is still to watch) its where-to-watch snapshot, refreshed on the way.
     */
    suspend fun titleDetail(type: MediaType, id: Int): Movie {
        val lang = language()
        val append = if (type == MediaType.MOVIE) "$DETAIL_APPEND,release_dates" else DETAIL_APPEND
        var movie = api.getTitle(type.path, id, apiKey, lang, append, TmdbLanguage.videoLanguages(lang))
        if (movie.overview.isNullOrBlank() && !lang.startsWith("en")) {
            val english = runCatching { api.getTitle(type.path, id, apiKey, ENGLISH) }.getOrNull()
            if (english != null) movie = movie.copy(overview = english.overview)
        }
        movie = movie.withType(type).copy(
            recommendations = movie.recommendations?.stamped(type),
            similar = movie.similar?.stamped(type)
        )
        val region = settings.region.value
        val streaming = movie.watchProviders?.results?.get(region)?.streaming.orEmpty()
        watchlistLock.withLock {
            val saved = watchlistDao.get(type.path, id)
            if (saved != null) {
                writeSummary(saved, movie)
                if (saved.watchedAt == null) {
                    watchlistDao.setStreaming(type.path, id, StreamingSnapshot.encode(StreamingSnapshot.of(streaming)), region, now())
                }
            }
        }
        return movie
    }

    /** Kept for the films-only callers and tests. */
    suspend fun movieDetail(movieId: Int): Movie = titleDetail(MediaType.MOVIE, movieId)

    /**
     * Someone's page and everything they made. A biography nobody has translated falls back to
     * English, like overviews do.
     */
    suspend fun person(id: Int): Person {
        val lang = language()
        val person = api.getPerson(id, apiKey, lang)
        if (!person.biography.isNullOrBlank() || lang.startsWith("en")) return person
        val english = runCatching { api.getPerson(id, apiKey, ENGLISH, append = null) }.getOrNull()
        return if (english == null) person else person.copy(biography = english.biography)
    }

    /** Every service TMDB lists for the user's country, in the order JustWatch ranks them there. */
    suspend fun providersInRegion(): List<Provider> {
        val region = settings.region.value
        return ServiceGroups.sortedFor(region, api.getProvidersIn(apiKey, region, language()).results.orEmpty())
    }

    /** TMDB's genre names in the user's language, films' and series' together. */
    suspend fun genreNames(): Map<Int, String> {
        val lang = language()
        return MediaType.entries.flatMap { type ->
            runCatching { api.getGenres(type.path, apiKey, lang).genres.orEmpty() }.getOrDefault(emptyList())
        }.filter { !it.name.isNullOrBlank() }.associate { it.id to it.name!! }
    }

    fun observeToWatch(): Flow<List<WatchlistEntity>> = watchlistDao.observeToWatch()

    fun observeWatched(): Flow<List<WatchlistEntity>> = watchlistDao.observeWatched()

    fun observeEntry(type: MediaType, id: Int): Flow<WatchlistEntity?> = watchlistDao.observe(type.path, id)

    /** [Movie.key] → watched? Missing keys are not saved. */
    fun observeWatchStates(): Flow<Map<String, Boolean>> =
        watchlistDao.observeStates().map { rows ->
            rows.associate { Movie.keyOf(MediaType.from(it.mediaType), it.id) to (it.watchedAt != null) }
        }

    /**
     * Returns the new state: true if the title is now saved. Toggles are serialized so a double
     * tap can't read the same state twice and leave the bookmark where it started.
     * [streaming], when known, becomes the baseline the daily check compares against.
     */
    suspend fun toggleWatchlist(movie: Movie, streaming: List<Provider>? = null): Boolean =
        watchlistLock.withLock {
            if (watchlistDao.get(movie.type.path, movie.id) != null) {
                watchlistDao.remove(movie.type.path, movie.id)
                false
            } else {
                watchlistDao.upsert(movie.toWatchlistEntity(now()).withStreaming(streaming))
                true
            }
        }

    /** Marks a title watched (saving it first if needed), or moves it back to "to watch". */
    suspend fun setWatched(movie: Movie, watched: Boolean) = watchlistLock.withLock {
        val saved = watchlistDao.get(movie.type.path, movie.id)
        when {
            saved == null && watched ->
                watchlistDao.upsert(movie.toWatchlistEntity(now()).copy(watchedAt = now()))

            saved != null -> watchlistDao.setWatchedAt(movie.type.path, movie.id, if (watched) now() else null)
        }
    }

    /**
     * The user's verdict on a watched title: [rating] in half stars (1–10) or null, a [note], and
     * the day they watched it. Saves the title as watched if it wasn't saved.
     */
    suspend fun saveReview(movie: Movie, rating: Int?, note: String?, watchedAt: Long) = watchlistLock.withLock {
        val cleanRating = rating?.coerceIn(1, WatchlistTransfer.MAX_RATING)
        val cleanNote = note?.trim()?.take(MAX_NOTE)?.takeIf { it.isNotEmpty() }
        if (watchlistDao.get(movie.type.path, movie.id) == null) {
            watchlistDao.upsert(
                movie.toWatchlistEntity(now()).copy(watchedAt = watchedAt, myRating = cleanRating, note = cleanNote)
            )
        } else {
            watchlistDao.setReview(movie.type.path, movie.id, cleanRating, cleanNote, watchedAt)
        }
    }

    suspend fun removeFromWatchlist(movie: Movie) =
        watchlistLock.withLock { watchlistDao.remove(movie.type.path, movie.id) }

    /** Whether "remind me" has anything to wait for: a dated release ahead, or a running series. */
    fun reminderFor(movie: Movie): ArmedReminder? = Reminders.arm(movie, settings.region.value, today())

    /**
     * Arms or clears a release reminder. Arming saves the title to "to watch" if it isn't saved:
     * someone who wants to hear when it's out wants to watch it. Returns what was armed.
     */
    suspend fun setReminder(movie: Movie, on: Boolean, streaming: List<Provider>? = null): ArmedReminder? =
        watchlistLock.withLock {
            val type = movie.type.path
            if (!on) {
                watchlistDao.setReminder(type, movie.id, null, null)
                return@withLock null
            }
            val armed = reminderFor(movie) ?: return@withLock null
            if (watchlistDao.get(type, movie.id) == null) {
                watchlistDao.upsert(movie.toWatchlistEntity(now()).withStreaming(streaming))
            }
            watchlistDao.setReminder(type, movie.id, armed.tag, armed.date)
            armed
        }

    /**
     * The daily check: refreshes where each "to watch" title streams in the user's country and
     * returns the titles that a service (one of theirs, if they picked any) newly carries.
     */
    suspend fun checkStreaming(): List<StreamingAlert> {
        val region = settings.region.value
        val myServices = settings.serviceIds.value
        val alerts = mutableListOf<StreamingAlert>()
        for (entry in watchlistDao.toWatch().take(MAX_CHECKED)) {
            val type = entry.type
            val providers = try {
                api.getWatchProviders(type.path, entry.id, apiKey).results?.get(region)?.streaming.orEmpty()
            } catch (_: HttpException) {
                continue // One title TMDB no longer serves (e.g. a 404) must not block the rest.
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
                // Skip titles removed or watched while the check was running.
                val still = watchlistDao.get(type.path, entry.id)
                if (still != null && still.watchedAt == null) {
                    watchlistDao.setStreaming(type.path, entry.id, StreamingSnapshot.encode(current), region, now())
                    if (added.isNotEmpty()) {
                        val title = entry.summary.title ?: entry.summary.originalTitle.orEmpty()
                        alerts += StreamingAlert(type, entry.id, title, added)
                    }
                }
            }
        }
        return alerts
    }

    /**
     * The daily reminder pass. Each armed reminder's title is fetched again (dates move, and a
     * series only gets its premiere date late); one whose release has come returns an alert and
     * re-arms for the next release (a film's digital date after its cinema date, a series' next
     * season). Reminders far in the future are left alone until they get close.
     */
    suspend fun checkReminders(): List<ReminderAlert> {
        val region = settings.region.value
        val today = today()
        val horizon = Instant.ofEpochMilli(now() + REMINDER_HORIZON_MS).atZone(zone()).toLocalDate().toString()
        val lang = language()
        val alerts = mutableListOf<ReminderAlert>()
        for (entry in watchlistDao.reminders(MAX_REMINDERS)) {
            val tag = entry.remindKind ?: continue
            if (entry.remindOn != null && entry.remindOn > horizon) continue
            val type = entry.type
            val fresh = try {
                api.getTitle(type.path, entry.id, apiKey, lang, if (type == MediaType.MOVIE) "release_dates" else null)
                    .withType(type)
            } catch (_: HttpException) {
                continue
            } catch (_: IOException) {
                break
            }
            val due = Reminders.due(ArmedReminder(tag, entry.remindOn), Reminders.releases(fresh, region), today)
            val next = Reminders.arm(fresh, region, today, inclusive = due == null)
            watchlistLock.withLock {
                val still = watchlistDao.get(type.path, entry.id) ?: return@withLock
                if (still.remindKind == null) return@withLock // Turned off meanwhile.
                writeSummary(still, fresh)
                watchlistDao.setReminder(type.path, entry.id, next?.tag, next?.date)
                if (due != null) {
                    val title = fresh.title ?: entry.summary.title ?: entry.summary.originalTitle.orEmpty()
                    alerts += ReminderAlert(entry.key, type.path, entry.id, title, due)
                }
            }
        }
        return alerts
    }

    /**
     * TMDB's terms allow caching their data for six months at most. Saved titles whose info is
     * older than [STALE_AFTER_MS] are fetched again, a batch per run; browse-list rows older than
     * [CACHE_MAX_AGE_MS] are dropped (they come back the next time that list is opened).
     */
    suspend fun refreshStaleData(limit: Int = MAX_REFRESHED) {
        movieDao.deleteOlderThan(now() - CACHE_MAX_AGE_MS)
        val lang = language()
        for (entry in watchlistDao.staleSince(now() - STALE_AFTER_MS, limit)) {
            val movie = try {
                api.getTitle(entry.type.path, entry.id, apiKey, lang)
            } catch (e: HttpException) {
                // Gone from TMDB (404): keep the user's row, but stop asking every day.
                if (e.code() == 404) {
                    watchlistLock.withLock { watchlistDao.setRefreshedAt(entry.type.path, entry.id, now()) }
                }
                continue
            } catch (_: IOException) {
                break
            }
            watchlistLock.withLock {
                watchlistDao.get(entry.type.path, entry.id)?.let { writeSummary(it, movie) }
            }
        }
    }

    /**
     * Watched titles of one period that lack a runtime or genres (saved from a list, or imported)
     * are fetched once, so the stats page can count hours and genres. Returns how many were filled.
     */
    suspend fun fillMissingDetails(from: Long, to: Long, limit: Int = MAX_FILLED): Int {
        val lang = language()
        var filled = 0
        for (chunk in watchlistDao.watchedMissingDetails(from, to, limit).chunked(IMPORT_PARALLELISM)) {
            val fetched = try {
                coroutineScope {
                    chunk.map { entry ->
                        async {
                            entry to try {
                                api.getTitle(entry.type.path, entry.id, apiKey, lang)
                            } catch (_: HttpException) {
                                null
                            }
                        }
                    }.awaitAll()
                }
            } catch (_: IOException) {
                break
            }
            watchlistLock.withLock {
                for ((entry, movie) in fetched) {
                    if (movie != null && watchlistDao.get(entry.type.path, entry.id) != null) {
                        writeSummary(entry, movie)
                        filled++
                    }
                }
            }
        }
        return filled
    }

    /** Must be called under [watchlistLock]. */
    private suspend fun writeSummary(entry: WatchlistEntity, movie: Movie) {
        val summary = movie.toSummary()
        watchlistDao.setSummary(
            type = entry.type.path,
            id = entry.id,
            title = summary.title,
            originalTitle = summary.originalTitle,
            posterPath = summary.posterPath,
            overview = summary.overview,
            releaseDate = summary.releaseDate,
            voteAverage = summary.voteAverage,
            voteCount = summary.voteCount,
            refreshedAt = now(),
            runtime = movie.minutes,
            genreIds = movie.allGenreIds.takeIf { it.isNotEmpty() }?.joinToString(",")
        )
    }

    suspend fun watchedCount(): Int = watchlistDao.watchedCount()

    /** The whole watchlist as Layar's CSV. */
    suspend fun exportCsv(): String = WatchlistTransfer.export(watchlistDao.all())

    /**
     * Matches each row to a TMDB film or series and saves it. Titles already saved keep their
     * state, except that "watched" in the source moves a "to watch" title over, and a rating
     * fills in where the user has none. New rows get no streaming snapshot, so the first daily
     * check only records a baseline: importing never sets off a burst of notifications.
     */
    suspend fun importRows(rows: List<ImportRow>, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): ImportReport {
        val merged = WatchlistTransfer.merge(rows)
        val lang = language()
        val matches = ArrayList<Pair<ImportRow, Movie?>>(merged.size)
        var interrupted = false
        try {
            for (chunk in merged.chunked(IMPORT_PARALLELISM)) {
                coroutineScope {
                    chunk.map { row -> async { row to resolve(row, lang) } }.awaitAll()
                }.let(matches::addAll)
                onProgress(matches.size, merged.size)
            }
        } catch (_: IOException) {
            interrupted = true
        }

        var added = 0
        var markedWatched = 0
        var alreadySaved = 0
        val unmatched = mutableListOf<String>()
        val start = now()
        watchlistLock.withLock {
            matches.forEachIndexed { index, (row, movie) ->
                if (movie == null || movie.id == 0) {
                    unmatched += row.label
                    return@forEachIndexed
                }
                val type = movie.type.path
                val saved = watchlistDao.get(type, movie.id)
                when {
                    saved == null -> {
                        // Without a date, keep the file's order: earlier rows count as added later.
                        val addedAt = row.date ?: (start - index)
                        watchlistDao.upsert(
                            movie.toWatchlistEntity(addedAt, refreshedAt = start).copy(
                                watchedAt = if (row.watched) row.date ?: start else null,
                                myRating = row.rating,
                                note = row.note
                            )
                        )
                        added++
                    }

                    row.watched && saved.watchedAt == null -> {
                        watchlistDao.setReview(type, movie.id, saved.myRating ?: row.rating, saved.note ?: row.note, row.date ?: start)
                        markedWatched++
                    }

                    else -> {
                        if (saved.watchedAt != null && saved.myRating == null && row.rating != null) {
                            watchlistDao.setReview(type, movie.id, row.rating, saved.note ?: row.note, saved.watchedAt)
                        }
                        alreadySaved++
                    }
                }
            }
        }
        return ImportReport(added, markedWatched, alreadySaved, unmatched, interrupted = interrupted)
    }

    /** Null when TMDB has no such title; network failures propagate so the import can stop. */
    private suspend fun resolve(row: ImportRow, lang: String): Movie? = try {
        val type = row.type ?: MediaType.MOVIE
        when {
            row.tmdbId != null -> api.getTitle(type.path, row.tmdbId, apiKey, lang).withType(type)
            row.imdbId != null -> {
                val found = api.findByImdbId(row.imdbId, apiKey, lang)
                val films = found.movieResults.orEmpty().map { it.withType(MediaType.MOVIE) }
                val series = found.tvResults.orEmpty().map { it.withType(MediaType.TV) }
                (if (type == MediaType.TV) series + films else films + series).firstOrNull()
            }
            !row.title.isNullOrBlank() -> searchByTitle(row.title, row.year, lang, type)
            else -> null
        }
    } catch (_: HttpException) {
        null
    }

    /**
     * Letterboxd and TMDB sometimes disagree on a film's year by one (festival vs. release), so a
     * miss on the exact year retries without it and accepts a year either side.
     */
    private suspend fun searchByTitle(title: String, year: Int?, lang: String, type: MediaType): Movie? {
        val tv = type == MediaType.TV
        if (year != null) {
            api.search(type.path, apiKey, title, 1, lang, year.takeUnless { tv }, year.takeIf { tv })
                .results?.firstOrNull()?.let { return it.withType(type) }
        }
        val results = api.search(type.path, apiKey, title, 1, lang).results.orEmpty().map { it.withType(type) }
        if (year == null) return results.firstOrNull()
        return results.firstOrNull { movie ->
            val y = movie.releaseDate?.take(4)?.toIntOrNull()
            y != null && kotlin.math.abs(y - year) <= 1
        }
    }

    private fun Result.stamped(type: MediaType): Result = copy(results = results?.map { it.withType(type) })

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

        /** Cast, trailers, recommendations and where to watch ride along on one detail request. */
        const val DETAIL_APPEND = "credits,videos,recommendations,similar,watch/providers"

        /** Keeps one daily check to a few seconds of requests even for a huge watchlist. */
        const val MAX_CHECKED = 200

        /** Saved titles re-fetched per daily run; a 1,000-title list cycles in under a month. */
        const val MAX_REFRESHED = 40

        /** Reminders looked at per daily run. */
        const val MAX_REMINDERS = 60

        /** Dated reminders further out than this aren't re-checked yet. */
        const val REMINDER_HORIZON_MS = 45L * 24 * 60 * 60 * 1000

        /** Titles filled in per visit to the stats page. */
        const val MAX_FILLED = 80

        const val MAX_NOTE = 500

        /** Well inside TMDB's six-month cache limit, so a missed week of runs still complies. */
        const val STALE_AFTER_MS = 150L * 24 * 60 * 60 * 1000

        /** Browse lists are re-fetched whenever they are opened; old pages only take up space. */
        const val CACHE_MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

        /** TMDB allows ~50 requests a second; four at a time stays far below that. */
        const val IMPORT_PARALLELISM = 4
    }
}
