package com.movie.tmdb.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movie.tmdb.app.R
import com.movie.tmdb.app.model.GenreFilter
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.MovieCategory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    onMovieClick: (Movie) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MovieListViewModel = viewModel(factory = MovieListViewModel.Factory),
    settingsViewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val region by settingsViewModel.settings.region.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val messages = viewModel.messages
    val context = LocalContext.current
    val resources = LocalResources.current
    var showServices by rememberSaveable { mutableStateOf(false) }

    // A channel of events, so two identical failures in a row both surface.
    LaunchedEffect(messages, resources) {
        messages.collect { snackbarHostState.showSnackbar(resources.getString(it)) }
    }

    if (showServices) {
        ServicesDialog(viewModel = settingsViewModel, onDismiss = { showServices = false })
    }

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    MediaTypeSwitch(
                        selected = state.mediaType,
                        onSelected = viewModel::onMediaTypeSelected,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            CategoryTabs(type = state.mediaType, selected = state.tab, onSelected = viewModel::onTabSelected)

            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                label = {
                    Text(stringResource(if (state.mediaType == MediaType.TV) R.string.search_tv else R.string.search_movies))
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                singleLine = true
            )

            // "What's on my services tonight" is usually "…that's a comedy".
            if (state.tab == MovieCategory.ON_MY_SERVICES && !state.needsServices && !state.isSearchResult) {
                GenreChips(type = state.mediaType, selected = state.genreId, onSelected = viewModel::onGenreSelected)
            }

            val fatalError = state.fatalError
            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    state.needsServices ->
                        PickServicesPrompt(
                            country = countryName(region),
                            onPick = { showServices = true },
                            modifier = Modifier.fillMaxSize()
                        )

                    state.isLoading && state.movies.isEmpty() ->
                        Box(Modifier.fillMaxSize()) {
                            CircularProgressIndicator(Modifier.align(Alignment.Center))
                        }

                    fatalError != null ->
                        Box(Modifier.fillMaxSize()) {
                            ErrorState(
                                message = stringResource(fatalError),
                                onRetry = viewModel::retry,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }

                    state.movies.isEmpty() ->
                        Box(Modifier.fillMaxSize()) {
                            Text(
                                text = when {
                                    state.isSearchResult ->
                                        stringResource(R.string.no_results_for, state.query.trim())

                                    state.tab == MovieCategory.ON_MY_SERVICES && state.mediaType == MediaType.TV ->
                                        stringResource(R.string.no_shows_on_services, countryName(region))

                                    state.tab == MovieCategory.ON_MY_SERVICES ->
                                        stringResource(R.string.no_movies_on_services, countryName(region))

                                    else -> stringResource(R.string.no_movies)
                                },
                                style = MaterialTheme.typography.bodyLarge,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(24.dp)
                            )
                        }

                    // Keyed so each tab starts from the top: when both tabs have cached rows the
                    // grid never leaves composition, and its scroll state would carry over. Keyed
                    // on moviesTab rather than tab, so a fresh grid never lays out the old tab's
                    // rows and then follows one of them down the new list.
                    else -> key(state.moviesType, state.moviesTab, state.isSearchResult, state.genreId) {
                        MovieGrid(
                            movies = state.movies,
                            watchStates = state.watchStates,
                            isLoadingMore = state.isLoadingMore,
                            loadMoreFailed = state.loadMoreFailed,
                            onLoadMore = viewModel::loadNextPage,
                            onToggleWatchlist = viewModel::toggleWatchlist,
                            onMovieClick = onMovieClick
                        )
                    }
                }
            }
        }
    }
}

/** Films or series, as a two-way switch in the top bar. */
@Composable
private fun MediaTypeSwitch(selected: MediaType, onSelected: (MediaType) -> Unit, modifier: Modifier = Modifier) {
    val options = listOf(MediaType.MOVIE to R.string.media_movies, MediaType.TV to R.string.media_tv)
    SingleChoiceSegmentedButtonRow(modifier = modifier) {
        options.forEachIndexed { index, (type, label) ->
            SegmentedButton(
                selected = type == selected,
                onClick = { onSelected(type) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
                label = { Text(stringResource(label), maxLines = 1) }
            )
        }
    }
}

@Composable
private fun CategoryTabs(type: MediaType, selected: MovieCategory, onSelected: (MovieCategory) -> Unit) {
    val tabs = MovieCategory.forType(type)
    PrimaryScrollableTabRow(selectedTabIndex = tabs.indexOf(selected).coerceAtLeast(0), edgePadding = 8.dp) {
        tabs.forEach { tab ->
            Tab(
                selected = tab == selected,
                onClick = { onSelected(tab) },
                text = { Text(text = stringResource(tab.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }
    }
}

@Composable
private fun GenreChips(type: MediaType, selected: Int?, onSelected: (Int?) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "all") {
            FilterChip(
                selected = selected == null,
                onClick = { onSelected(null) },
                label = { Text(stringResource(R.string.genre_all)) }
            )
        }
        items(GenreFilter.forType(type), key = { it.name }) { genre ->
            val id = genre.idFor(type)
            FilterChip(
                selected = selected == id,
                // Tapping the chosen genre again goes back to all of them.
                onClick = { onSelected(if (selected == id) null else id) },
                label = { Text(stringResource(genre.labelRes)) }
            )
        }
    }
}

/** "On my services" before any service is picked: explain the tab and open the picker. */
@Composable
private fun PickServicesPrompt(country: String, onPick: () -> Unit, modifier: Modifier = Modifier) {
    // Scrollable, so pull-to-refresh has something to pull and small screens still fit.
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_explore),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 32.dp)
        )
        Text(
            text = stringResource(R.string.services_prompt_title, country),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center
        )
        Text(
            text = stringResource(R.string.services_prompt_body),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center
        )
        Button(onClick = onPick) { Text(stringResource(R.string.choose_services)) }
    }
}
