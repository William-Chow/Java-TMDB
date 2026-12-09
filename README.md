# Java-TMDB → Layar: Movie & TV Watchlist

Published on Google Play as **Layar** (package `com.movie.tmdb.app`; it was "Java TMDB" until
6.0). A watchlist for films and series that knows where each one streams in your country: save
titles, see which of *your* streaming services carry them, get a notification when a saved title
arrives on a service or comes out (cinema, rent/buy, a new season), rate what you watched, and
see your year in numbers.

> **The name is historical.** This started as a Java app, but the source is now
> **100 % Kotlin** with a Jetpack Compose UI. Not a single `.java` file remains.

> **No ads, on purpose.** TMDB's API terms (section 2.A) count any revenue earned from their data,
> ads included, as commercial use that needs a separate written (paid) agreement. 6.0 removed
> AdMob for that reason. Don't add ads or in-app purchases back without such an agreement.
> TMDB also requires its logo and notice in the app (More → About) and JustWatch credit wherever
> where-to-watch data appears.

## Stack

| | |
|---|---|
| Language | Kotlin 2.2.10 |
| UI | Jetpack Compose + Material 3 (`compose-bom`) |
| Networking | Retrofit 3 (suspend) + OkHttp logging interceptor |
| JSON | Gson (`@SerializedName`) |
| Storage | Room 2.8 (KSP) — list cache + watchlist; SharedPreferences for country, services and alerts |
| Images | Coil (`AsyncImage`) |
| Background work | WorkManager: one daily where-to-watch check for the "to watch" list |
| Build | AGP 8.9.1 / Gradle 9.4.1, Java 17, version catalog in `gradle/libs.versions.toml` |
| SDK | `minSdk` 28, `compileSdk`/`targetSdk` 36 |

## Source layout

```
app/src/main/java/com/movie/tmdb/app/
  model/     Movie (films and series), Result, Genre, Credits, Videos, WatchProviders, Person,
             Releases — Gson data classes; MediaType (movie / tv)
             MovieCategory, GenreFilter — the tabs and genre chips, per media type
  network/   APIClient, APIInterface — Retrofit setup + suspend endpoint definitions
  data/      TmdbDatabase, Daos, Entities — Room (list cache + watchlist keyed on (mediaType, id), schema v3)
             MovieRepository              — network + cache, the ViewModels' only dependency
             UserSettings, TmdbLanguage   — country, services, alerts; device language → TMDB codes
             Streaming                    — where-to-watch snapshots and the "newly streaming" diff
             Reminders                    — release dates per country, arming and firing reminders
             Stats                        — a year of watching: counts, hours, months, genres, ratings
             WatchlistTransfer            — IMDb / Letterboxd / Layar CSV import and CSV export
             ConnectivityChecker          — keeps Context out of the ViewModels
  alerts/    StreamingCheckWorker  — daily WorkManager job: "now streaming" alerts and release reminders
  ui/        MainActivity          — bottom navigation: Discover, Watchlist, More
             DiscoverScreen, WatchlistScreen, MoreScreen, ViewActivity (film / series details),
             PersonActivity (actor or director), StatsActivity (your year, shareable picture)
             MovieListViewModel, MovieDetailViewModel, WatchlistViewModel, SettingsViewModel,
             PersonViewModel, StatsViewModel; ReviewUi (stars, note, watched date)
             CommonUi              — shared composables
             theme/Theme.kt        — Layar colour scheme
  util/      Utils                 — connectivity check, image URLs, store link
  TmdbApplication.kt               — hand-rolled DI container; schedules the daily check
```

Model properties are camelCase; the TMDB wire format is mapped with
`@SerializedName`, so renaming a property never changes the parsed JSON.

## Screens

| Screen | Endpoint | Notes |
|---|---|---|
| **Discover** | `discover/{movie,tv}` (`watch_region`, `with_watch_providers`, `with_genres`), `movie/{popular,now_playing,upcoming,top_rated}`, `tv/{popular,on_the_air,top_rated}`, `search/{movie,tv}` | A **Movies / TV shows** switch in the top bar; tabs, search and genre chips follow it (series genres have their own ids). **On my services** lists titles streaming on the services the user picked, in their country, optionally narrowed by genre. Paged grid, pull to refresh, 300 ms search debounce. Bookmark any poster to save it; saved titles carry a badge and watched ones are dimmed. Type, tab, search and genre survive process death (`SavedStateHandle`). |
| **Watchlist** | — (Room) | To watch / Watched tabs, with All / Movies / TV chips once both are saved. Each title shows where it streams as of the daily check, with the user's own services first, and a bell when a reminder is on; watched ones show the user's stars. Marking something watched offers the rating sheet. **Pick for me** chooses a title, preferring ones on the user's services. The chart icon opens **Your stats**. |
| **More** | `watch/providers/movie`, `find/{imdb_id}`, `movie/{id}`, `search/movie` | Country, my services (sorted by the country's own ranking, `display_priorities`; "… with Ads" plans are folded into their service), **import** (IMDb CSV, Letterboxd CSV or export zip, a Layar CSV) and **export** (CSV), streaming alerts, share, rate, privacy policy, and the TMDB / JustWatch attribution. |
| **ViewActivity** | `{movie,tv}/{id}` (`append_to_response=credits,videos,recommendations,similar,watch/providers[,release_dates]`) | Poster, facts (a series shows its years, seasons, episode length, creators and next episode), director, overview, **your rating**, **coming up** (cinema and rent/buy dates for the user's country, or the next season) with **Remind me**, **where to watch**, cast, trailer, **More like this**. Director, creator and cast open the person's page. Overview falls back to English when TMDB has no translation. "Fix it on TMDB" links to the title's TMDB page. |
| **PersonActivity** | `person/{id}?append_to_response=combined_credits` | Photo, birth date and place, biography (English fallback), and every film and series they acted in, directed, wrote or created, newest first (talk, news and reality guest spots left out), with bookmarks and an All / Movies / TV filter. |
| **StatsActivity** | `genre/{movie,tv}/list`, `{movie,tv}/{id}` | Year chips; titles watched, film hours, a month chart, top genres, average rating and favourites. Running times and genres missing from older rows are fetched once per year shown. **Share** draws the on-screen card to a PNG (`GraphicsLayer`) and hands it to the share sheet through a `FileProvider` (cache `shared/` only). |

Every screen holds its state in a `ViewModel`, so rotating the device does not
re-fetch or clear the list.

The browse lists are **Room-backed**: rows paint from the cache first and
are refreshed from the network behind them, so the app opens with content while
offline. The cache key includes the country, language and (for On my services) the
chosen services. Search results are transient and never cached; the watchlist lives
in Room and needs no network at all.

Once a day `StreamingCheckWorker` asks TMDB where each "to watch" title streams in
the user's country, stores the answer on the watchlist row, and posts a notification
for films that appeared on a service since the last check (only the user's own
services, if any are picked). The first check of a film, or the first after a change
of country, only records a baseline — so an import of hundreds of films never floods
the user with notifications.

The same worker keeps the app inside TMDB's caching rule (API terms 1.C: nothing
older than six months): it drops browse-list pages older than 30 days and refetches
up to 40 saved films a day whose stored info is older than 150 days (`refreshedAt`).
Opening a saved film refreshes it too.

The same run handles **release reminders**. "Remind me" on a title arms the next release
for the user's country (TMDB release types 2/3 for cinema, 4 for digital; for a series, the
next season's episode 1, or an undated wait while the show is still running). Reminders
within 45 days are re-fetched daily, since dates move; one that comes due posts a
notification on its own channel (even with streaming alerts off, since it was asked for
title by title) and re-arms for the next release.

After the user's watched count grows past 3 (and the app is at least two days old on
the device), Google Play's in-app review sheet is requested once, never at launch.

Android backup and device transfer include the Room database and settings
(`res/xml/backup_rules.xml`, `data_extraction_rules.xml`), so the watchlist moves to
a new phone.

Failures are reported two ways: with nothing on screen, a full-screen message
and a **Retry** button; with results already visible (a stale cache, or a failed
*next* page), a snackbar. Error text is carried through the state as a string
resource id, which is what keeps the ViewModels free of a `Context`.

Searches are cancellable — starting a new query cancels the in-flight call, so a
slow response for `ab` can never overwrite the results already shown for `abc`.

## Build

The TMDB API key is read from `local.properties` (git-ignored), so add this
before the first build:

```properties
tmdb.apiKey=your-tmdb-api-key
```

It reaches the code as `BuildConfig.TMDB_API_KEY`. Without it a debug build still
succeeds (and every request comes back 401); packaging a release fails.

```bash
./gradlew :app:assembleDebug
```

```bash
./gradlew :app:testDebugUnitTest
```

Or open the project in Android Studio and run the `app` configuration.

## Tests

`src/test` covers the ViewModels against fake DAOs and a fake `APIInterface`
(no Robolectric, no device): search debouncing and cancellation, paging, the
offline-with-and-without-cache split, the watchlist, tab switching, regional
reloads, the streaming-alert diff, "pick for me", and Gson mapping of the list,
`append_to_response` and watch-provider payloads; the IMDb / Letterboxd / Layar
parsers and the import matcher (TMDB id, IMDb id, title ± 1 year, dropped
connection); the stale-data refresh; regional service ordering and ad-tier
grouping; genre caching; process-death restore; and (7.0) series parsing and
type-keyed rows, reminders (country dates, arming, firing once, a premiere that has
moved on), ratings, yearly stats, filling missing running times, person credits and the
English biography fallback.

`src/androidTest` needs a device or emulator and covers the Room DAOs (including a
film and a series sharing an id) and the v1 → v2 (favorites become the watchlist) and
v2 → v3 (cache dates, `refreshedAt`, `mediaType` re-key, ratings and reminders) migrations:

```bash
./gradlew :app:connectedDebugAndroidTest
```

Room schemas are exported to `app/schemas` and checked in. There is no
destructive migration fallback, because the watchlist is user data: bumping the
database version needs a `Migration` or `AutoMigration` written against them.

## Release

Release builds are minified with R8 and signed from `key.properties`
(git-ignored) in the project root:

```properties
storeFile=app/keystore/your-keystore.jks
storePassword=...
keyAlias=...
keyPassword=...
```

If `key.properties` is absent, `app/build.gradle` leaves the `release` signing
config unpopulated — build a release variant on a fresh clone only after adding
it.

R8 also shrinks resources. There are no hand-written keep rules: Gson keeps the
models through their `@SerializedName` fields and Retrofit keeps `APIInterface`
(see `app/proguard-rules.pro`), so every new model field needs `@SerializedName`.

The privacy policy that Google Play and the app's More screen link to is
[`docs/privacy-policy.md`](docs/privacy-policy.md) (URL in `privacy_policy_url` in
`strings.xml`); update it when the app starts collecting or sharing anything new.

## Notes

- The TMDB API key now comes from `local.properties`, but the old hardcoded one
  is still in the git history — rotate it if this repo ever matters. Either way
  the key ships inside the APK, so a genuinely secret key needs a backend proxy.
- HTTP body logging is on in debug only; response bodies carry the api_key-bearing
  URL and have no business in a release logcat.
- A Kotlin Multiplatform sibling of this app (Android + iOS, Compose
  Multiplatform, Ktor) lives in **TMDBProject**.
