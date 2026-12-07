# Java-TMDB → Layar: Movie Watchlist

Published on Google Play as **Layar: Movie Watchlist** (package `com.movie.tmdb.app`; it was
"Java TMDB" until 6.0). A movie watchlist that knows where each film streams in your country:
save films, see which of *your* streaming services carry them, get a notification when a saved
film arrives on a service, and browse what your services have tonight.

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
  model/     Movie, Result, Genre, Credits, Videos, WatchProviders — Gson data classes
             MovieCategory          — On my services, Popular, In cinemas, Coming soon, Top rated
  network/   APIClient, APIInterface — Retrofit setup + suspend endpoint definitions
  data/      TmdbDatabase, Daos, Entities — Room (list cache + watchlist, schema v2)
             MovieRepository              — network + cache, the ViewModels' only dependency
             UserSettings, TmdbLanguage   — country, services, alerts; device language → TMDB codes
             Streaming                    — where-to-watch snapshots and the "newly streaming" diff
             ConnectivityChecker          — keeps Context out of the ViewModels
  alerts/    StreamingCheckWorker  — daily WorkManager job that posts "now streaming" notifications
  ui/        MainActivity          — bottom navigation: Discover, Watchlist, More
             DiscoverScreen, WatchlistScreen, MoreScreen, ViewActivity (movie details)
             MovieListViewModel, MovieDetailViewModel, WatchlistViewModel, SettingsViewModel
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
| **Discover** | `discover/movie` (`watch_region`, `with_watch_providers`), `movie/{popular,now_playing,upcoming,top_rated}`, `search/movie` | **On my services** lists films streaming on the services the user picked, in their country. In cinemas / Coming soon use the country too. Paged grid, pull to refresh, 300 ms search debounce. Bookmark any poster to save it. |
| **Watchlist** | — (Room) | To watch / Watched tabs. Each film shows where it streams as of the daily check, with the user's own services first. **Pick for me** chooses a film, preferring ones on the user's services. |
| **More** | `watch/providers/movie` | Country, my services, streaming alerts, share, rate, privacy policy, and the TMDB / JustWatch attribution. |
| **ViewActivity** | `movie/{movie_id}` | Poster, facts, overview, **where to watch** (stream / rent / buy in the user's country, from `append_to_response=…,watch/providers`), cast, trailer, similar films. Overview falls back to English when TMDB has no translation. |

Every screen holds its state in a `ViewModel`, so rotating the device does not
re-fetch or clear the list.

The browse lists are **Room-backed**: rows paint from the cache first and
are refreshed from the network behind them, so the app opens with content while
offline. The cache key includes the country, language and (for On my services) the
chosen services. Search results are transient and never cached; the watchlist lives
in Room and needs no network at all.

Once a day `StreamingCheckWorker` asks TMDB where each "to watch" film streams in
the user's country, stores the answer on the watchlist row, and posts a notification
for films that appeared on a service since the last check (only the user's own
services, if any are picked). The first check of a film, or the first after a change
of country, only records a baseline.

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
`append_to_response` and watch-provider payloads.

`src/androidTest` needs a device or emulator and covers the Room DAOs and the
v1 → v2 migration (favorites become the watchlist):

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
