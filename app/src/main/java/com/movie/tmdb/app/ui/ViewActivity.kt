package com.movie.tmdb.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.net.toUri
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import com.movie.tmdb.app.R
import com.movie.tmdb.app.model.CastMember
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.Provider
import com.movie.tmdb.app.model.RegionProviders
import com.movie.tmdb.app.ui.theme.LayarTheme
import com.movie.tmdb.app.util.Utils

class ViewActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Same as MainActivity: edge-to-edge on every supported Android version, not just 15+.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val movieId = intent?.extras?.getInt(EXTRA_MOVIE_ID, 0) ?: 0

        setContent {
            LayarTheme {
                MovieDetailScreen(
                    movieId = movieId,
                    onBack = { finish() },
                    onMovieClick = { movie ->
                        startActivity(
                            Intent(this, ViewActivity::class.java)
                                .putExtra(EXTRA_MOVIE_ID, movie.id)
                        )
                    }
                )
            }
        }
    }

    companion object {
        const val EXTRA_MOVIE_ID = "movie_id"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MovieDetailScreen(
    movieId: Int,
    onBack: () -> Unit,
    onMovieClick: (Movie) -> Unit,
    viewModel: MovieDetailViewModel = viewModel(factory = MovieDetailViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(movieId) { viewModel.load(movieId) }

    // The first save is when "tell me when it streams" makes sense, so that is when Android 13+
    // asks for the notification permission; refusing it only silences the alerts.
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(viewModel, resources) {
        viewModel.events.collect { event ->
            when (event) {
                is DetailEvent.Saved -> {
                    if (event.askNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    snackbarHostState.showSnackbar(
                        resources.getString(R.string.saved_snackbar, countryName(viewModel.uiState.value.region))
                    )
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.movie?.title ?: stringResource(R.string.movie_details),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.back)
                        )
                    }
                },
                actions = {
                    val movie = state.movie
                    if (movie != null) {
                        IconButton(onClick = { shareText(context, shareMessage(context, movie, state)) }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_share),
                                contentDescription = stringResource(R.string.share_movie)
                            )
                        }
                        IconButton(onClick = viewModel::toggleWatchlist) {
                            Icon(
                                painter = painterResource(
                                    if (state.isSaved) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border
                                ),
                                contentDescription = stringResource(
                                    if (state.isSaved) R.string.remove_from_watchlist else R.string.add_to_watchlist
                                )
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val movie = state.movie
            val errorMessage = state.errorMessage
            when {
                state.isLoading && movie == null ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))

                movie == null ->
                    ErrorState(
                        message = stringResource(errorMessage ?: R.string.error_generic),
                        onRetry = viewModel::retry,
                        modifier = Modifier.align(Alignment.Center)
                    )

                else -> MovieDetailContent(
                    movie = movie,
                    state = state,
                    onToggleWatchlist = viewModel::toggleWatchlist,
                    onSetWatched = viewModel::setWatched,
                    onOpenLink = { url -> openUrl(context, url) },
                    onPlayTrailer = { url ->
                        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
                        try {
                            context.startActivity(intent)
                        } catch (_: ActivityNotFoundException) {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    resources.getString(R.string.no_trailer_app)
                                )
                            }
                        }
                    },
                    onMovieClick = onMovieClick
                )
            }
        }
    }
}

@Composable
private fun MovieDetailContent(
    movie: Movie,
    state: MovieDetailUiState,
    onToggleWatchlist: () -> Unit,
    onSetWatched: (Boolean) -> Unit,
    onOpenLink: (String) -> Unit,
    onPlayTrailer: (String) -> Unit,
    onMovieClick: (Movie) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MoviePoster(
            posterPath = movie.posterPath,
            title = movie.title,
            modifier = Modifier.fillMaxWidth(0.6f)
        )

        Text(
            text = movie.title ?: movie.originalTitle.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )

        movie.tagline?.takeIf { it.isNotBlank() }?.let {
            Text(text = it, style = MaterialTheme.typography.titleSmall, fontStyle = FontStyle.Italic)
        }

        MetadataRow(movie)

        WatchlistButtons(
            isSaved = state.isSaved,
            isWatched = state.isWatched,
            onToggleWatchlist = onToggleWatchlist,
            onSetWatched = onSetWatched
        )

        WhereToWatch(
            providers = state.providers,
            country = countryName(state.region),
            myServices = state.myServices,
            isSaved = state.isSaved && !state.isWatched,
            onOpen = { url -> onOpenLink(url) },
            fallbackUrl = Utils.tmdbMovieUrl(movie.id)
        )

        movie.genres?.takeIf { it.isNotEmpty() }?.let { genres ->
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(genres, key = { it.id }) { genre ->
                    AssistChip(onClick = {}, label = { Text(genre.name.orEmpty()) })
                }
            }
        }

        movie.trailerUrl?.let { url ->
            Button(onClick = { onPlayTrailer(url) }) {
                Icon(
                    painter = painterResource(R.drawable.ic_play),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.watch_trailer),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }

        Text(text = movie.overview.orEmpty(), style = MaterialTheme.typography.bodyMedium)

        movie.credits?.cast?.takeIf { it.isNotEmpty() }?.let { cast ->
            SectionHeader(stringResource(R.string.section_cast))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Not keyed on the person id: a duplicate key crashes the row.
                itemsIndexed(
                    cast.take(MAX_CAST),
                    key = { index, member -> member.creditId ?: index }
                ) { _, member -> CastCard(member) }
            }
        }

        movie.similar?.results?.takeIf { it.isNotEmpty() }?.let { similar ->
            SectionHeader(stringResource(R.string.section_similar))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(similar.take(MAX_SIMILAR), key = { it.id }) { related ->
                    Column(
                        modifier = Modifier
                            .width(110.dp)
                            .clickable { onMovieClick(related) }
                    ) {
                        MoviePoster(
                            posterPath = related.posterPath,
                            title = related.title,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = related.title ?: related.originalTitle.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchlistButtons(
    isSaved: Boolean,
    isWatched: Boolean,
    onToggleWatchlist: () -> Unit,
    onSetWatched: (Boolean) -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!isWatched) {
            FilledTonalButton(onClick = onToggleWatchlist) {
                Icon(
                    painter = painterResource(if (isSaved) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(if (isSaved) R.string.on_watchlist else R.string.add_to_watchlist),
                    modifier = Modifier.padding(start = 8.dp)
                )
            }
        }
        OutlinedButton(onClick = { onSetWatched(!isWatched) }) {
            Icon(
                painter = painterResource(if (isWatched) R.drawable.ic_check_circle else R.drawable.ic_check),
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = stringResource(if (isWatched) R.string.watched else R.string.mark_watched),
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

/**
 * Where to stream, rent or buy in the user's country, from JustWatch via TMDB. Tapping a service
 * opens TMDB's page for the film, which carries JustWatch's links into each service.
 */
@Composable
private fun WhereToWatch(
    providers: RegionProviders?,
    country: String,
    myServices: Set<Int>,
    isSaved: Boolean,
    onOpen: (String) -> Unit,
    fallbackUrl: String
) {
    SectionHeader(stringResource(R.string.where_to_watch, country))
    val stream = providers?.streaming.orEmpty()
    val rent = providers?.rent.orEmpty().sortedBy { it.displayPriority }
    val buy = providers?.buy.orEmpty().sortedBy { it.displayPriority }
    val link = providers?.link ?: fallbackUrl

    if (stream.isEmpty() && rent.isEmpty() && buy.isEmpty()) {
        Text(
            text = stringResource(R.string.not_available, country) +
                if (isSaved) " " + stringResource(R.string.will_notify) else "",
            style = MaterialTheme.typography.bodyMedium
        )
    } else {
        if (stream.isEmpty()) {
            Text(
                text = stringResource(R.string.not_streaming_yet, country) +
                    if (isSaved) " " + stringResource(R.string.will_notify) else "",
                style = MaterialTheme.typography.bodyMedium
            )
        } else {
            ProviderRow(stringResource(R.string.watch_stream), stream, myServices) { onOpen(link) }
        }
        if (rent.isNotEmpty()) ProviderRow(stringResource(R.string.watch_rent), rent, myServices) { onOpen(link) }
        if (buy.isNotEmpty()) ProviderRow(stringResource(R.string.watch_buy), buy, myServices) { onOpen(link) }
    }
    // Required by TMDB's terms for this data.
    Text(
        text = stringResource(R.string.justwatch_short),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ProviderRow(label: String, providers: List<Provider>, myServices: Set<Int>, onClick: () -> Unit) {
    Text(text = label, style = MaterialTheme.typography.labelLarge)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(providers, key = { it.id }) { provider ->
            val mine = provider.id in myServices
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(64.dp)
                    .clickable(onClick = onClick)
            ) {
                ProviderLogo(
                    logoPath = provider.logoPath,
                    name = provider.name,
                    size = 48.dp,
                    modifier = if (mine) {
                        Modifier.border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(10.dp))
                    } else Modifier
                )
                Text(
                    text = if (mine) stringResource(R.string.yours) else provider.name.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (mine) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

/** "Dune (2021) is streaming on Netflix in Malaysia" plus links, for the share sheet. */
private fun shareMessage(context: android.content.Context, movie: Movie, state: MovieDetailUiState): String {
    val title = movie.title ?: movie.originalTitle.orEmpty()
    val year = movie.releaseDate?.take(4)?.takeIf { it.length == 4 }
    val name = if (year != null) "$title ($year)" else title
    val services = state.providers?.streaming.orEmpty().mapNotNull { it.name }.take(3)
    val headline = if (services.isNotEmpty()) {
        context.getString(R.string.share_streaming, name, services.joinToString(", "), countryName(state.region))
    } else {
        context.getString(R.string.share_plain, name)
    }
    return context.getString(R.string.share_movie_text, headline, Utils.tmdbMovieUrl(movie.id), Utils.PLAY_STORE_URL)
}

@Composable
private fun MetadataRow(movie: Movie) {
    val parts = buildList {
        movie.releaseDate?.takeIf { it.isNotBlank() }?.let { add(stringResource(R.string.released_on, it)) }
        movie.runtime?.takeIf { it > 0 }?.let { add(stringResource(R.string.runtime_minutes, it)) }
        movie.voteAverage?.takeIf { it > 0 }?.let {
            add(stringResource(R.string.rating_format, it, movie.voteCount))
        }
    }
    if (parts.isEmpty()) return

    Text(
        text = parts.joinToString("  ·  "),
        style = MaterialTheme.typography.bodySmall
    )
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp)
    )
}

@Composable
private fun CastCard(member: CastMember) {
    Column(modifier = Modifier.width(96.dp)) {
        MoviePoster(
            posterPath = member.profilePath,
            title = member.name,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = member.name.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp)
        )
        member.character?.takeIf { it.isNotBlank() }?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private const val MAX_CAST = 15
private const val MAX_SIMILAR = 15
