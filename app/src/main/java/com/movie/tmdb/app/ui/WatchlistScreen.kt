package com.movie.tmdb.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movie.tmdb.app.R
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WatchlistScreen(
    onMovieClick: (Movie) -> Unit,
    onBrowse: () -> Unit,
    onOpenStats: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: WatchlistViewModel = viewModel(factory = WatchlistViewModel.Factory),
    settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val region by settingsViewModel.settings.region.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val showingToWatch = tab == 0
    val items = if (showingToWatch) state.toWatch else state.watched
    val transferViewModel: TransferViewModel = viewModel(factory = TransferViewModel.Factory)
    val startImport = rememberImportLauncher(transferViewModel)
    TransferDialogs(transferViewModel)

    // Marking something watched is the moment to ask how it was.
    var reviewing by remember { mutableStateOf<Movie?>(null) }
    LaunchedEffect(viewModel) { viewModel.reviewRequests.collect { reviewing = it } }
    reviewing?.let { movie ->
        ReviewSheet(
            title = movie.title ?: movie.originalTitle.orEmpty(),
            initialRating = null,
            initialNote = null,
            initialWatchedAt = System.currentTimeMillis(),
            onSave = { rating, note, at -> viewModel.saveReview(movie, rating, note, at) },
            onDismiss = { reviewing = null }
        )
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_watchlist)) },
                actions = {
                    IconButton(onClick = onOpenStats) {
                        Icon(painterResource(R.drawable.ic_bar_chart), contentDescription = stringResource(R.string.stats_title))
                    }
                }
            )
        },
        floatingActionButton = {
            if (showingToWatch && state.toWatch.size >= 2) {
                ExtendedFloatingActionButton(
                    onClick = { viewModel.pick()?.let(onMovieClick) },
                    icon = { Icon(painterResource(R.drawable.ic_shuffle), contentDescription = null) },
                    text = { Text(stringResource(R.string.pick_for_me)) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(
                    selected = showingToWatch,
                    onClick = { tab = 0 },
                    text = { Text(stringResource(R.string.tab_to_watch, state.toWatch.size)) }
                )
                Tab(
                    selected = !showingToWatch,
                    onClick = { tab = 1 },
                    text = { Text(stringResource(R.string.tab_watched, state.watched.size)) }
                )
            }

            if (state.hasBothTypes) TypeFilter(selected = state.filter, onSelected = viewModel::setFilter)

            when {
                !state.loaded -> Unit
                items.isEmpty() -> EmptyWatchlist(
                    message = if (showingToWatch) {
                        stringResource(R.string.empty_to_watch, countryName(region))
                    } else {
                        stringResource(R.string.empty_watched)
                    },
                    onBrowse = onBrowse.takeIf { showingToWatch },
                    // An empty list is where people arrive with years of lists kept elsewhere.
                    onImport = startImport.takeIf { showingToWatch }
                )

                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    // Room at the bottom so the last row clears the "Pick for me" button.
                    contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(items, key = { it.movie.key }) { item ->
                        PosterCard(
                            movie = item.movie,
                            onClick = { onMovieClick(item.movie) },
                            action = {
                                if (showingToWatch) {
                                    IconButton(onClick = { viewModel.setWatched(item.movie, true) }) {
                                        Icon(
                                            painterResource(R.drawable.ic_check),
                                            contentDescription = stringResource(R.string.mark_watched),
                                            tint = Color.White
                                        )
                                    }
                                } else {
                                    IconButton(onClick = { viewModel.setWatched(item.movie, false) }) {
                                        Icon(
                                            painterResource(R.drawable.ic_undo),
                                            contentDescription = stringResource(R.string.mark_unwatched),
                                            tint = Color.White
                                        )
                                    }
                                }
                            },
                            extra = {
                                if (showingToWatch) {
                                    StreamingBadge(item, region)
                                    if (item.reminder) ReminderBadge(item.reminderOn)
                                } else {
                                    ReleaseYear(item.movie)
                                    item.rating?.let { RatingStars(halfStars = it, modifier = Modifier.padding(top = 2.dp)) }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

/** All, films only, or series only; shown once the list holds both. */
@Composable
private fun TypeFilter(selected: MediaType?, onSelected: (MediaType?) -> Unit) {
    val options = listOf(null to R.string.genre_all, MediaType.MOVIE to R.string.media_movies, MediaType.TV to R.string.media_tv)
    LazyRow(
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { (type, label) ->
            item(key = type?.path ?: "all") {
                FilterChip(selected = selected == type, onClick = { onSelected(type) }, label = { Text(stringResource(label)) })
            }
        }
    }
}

/** "🔔 12 Mar 2027", or "🔔 Next season" while a series' next season has no date. */
@Composable
private fun ReminderBadge(on: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
        Icon(
            painterResource(R.drawable.ic_notifications),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = on?.let { formatIsoDay(it) } ?: stringResource(R.string.reminder_next_season),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}

/** Where a saved title streams, as of the daily check, with the user's own services first. */
@Composable
private fun StreamingBadge(item: WatchlistItem, region: String) {
    val streaming = item.streaming ?: return // Not checked yet: say nothing rather than guess.
    val (text, highlight) = when {
        item.onMyServices.isNotEmpty() ->
            stringResource(R.string.badge_on_my_services, item.onMyServices.mapNotNull { it.name }.joinToString(", ")) to true

        streaming.isNotEmpty() ->
            stringResource(R.string.badge_streaming_on, streaming.mapNotNull { it.name }.joinToString(", ")) to false

        else -> stringResource(R.string.badge_not_streaming, countryName(region)) to false
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
    // The daily check may not have run (battery saver, no network): say how old the answer is.
    val days = item.checkedAt?.let { ((System.currentTimeMillis() - it) / DAY_MS).toInt() } ?: 0
    if (days >= STALE_DAYS) {
        Text(
            text = pluralStringResource(R.plurals.badge_checked_days_ago, days, days),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private const val DAY_MS = 24L * 60 * 60 * 1000

/** The check runs daily, so an answer two days old means it has been missing runs. */
private const val STALE_DAYS = 2

@Composable
private fun EmptyWatchlist(message: String, onBrowse: (() -> Unit)?, onImport: (() -> Unit)?) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_bookmark_border),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Text(text = message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            if (onBrowse != null) {
                Button(onClick = onBrowse) { Text(stringResource(R.string.browse_movies)) }
            }
            if (onImport != null) {
                OutlinedButton(onClick = onImport) { Text(stringResource(R.string.import_from_other_apps)) }
            }
        }
    }
}
