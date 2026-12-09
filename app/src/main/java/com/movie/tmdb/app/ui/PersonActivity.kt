package com.movie.tmdb.app.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movie.tmdb.app.R
import com.movie.tmdb.app.model.MediaType
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.model.Person
import com.movie.tmdb.app.ui.theme.LayarTheme

/** An actor's or director's page: who they are, and everything they made, to save from. */
class PersonActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val id = intent?.getIntExtra(EXTRA_PERSON_ID, 0) ?: 0
        val name = intent?.getStringExtra(EXTRA_NAME).orEmpty()
        setContent {
            LayarTheme {
                PersonScreen(
                    personId = id,
                    initialName = name,
                    onBack = { finish() },
                    onMovieClick = { movie -> startActivity(ViewActivity.intent(this, movie.type, movie.id)) }
                )
            }
        }
    }

    companion object {
        private const val EXTRA_PERSON_ID = "person_id"
        private const val EXTRA_NAME = "name"

        fun intent(context: Context, id: Int, name: String): Intent =
            Intent(context, PersonActivity::class.java)
                .putExtra(EXTRA_PERSON_ID, id)
                .putExtra(EXTRA_NAME, name)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PersonScreen(
    personId: Int,
    initialName: String,
    onBack: () -> Unit,
    onMovieClick: (Movie) -> Unit,
    viewModel: PersonViewModel = viewModel(factory = PersonViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(personId) { viewModel.load(personId) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.person?.name ?: initialName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                }
            )
        }
    ) { padding ->
        val person = state.person
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when {
                person == null && state.isLoading ->
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))

                person == null && state.errorMessage != null ->
                    ErrorState(
                        message = stringResource(state.errorMessage!!),
                        onRetry = viewModel::retry,
                        modifier = Modifier.align(Alignment.Center)
                    )

                person != null -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    contentPadding = PaddingValues(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "header") { PersonHeader(person) }
                    if (state.hasBothTypes) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "filter") {
                            CreditFilter(selected = state.filter, onSelected = viewModel::setFilter)
                        }
                    }
                    items(state.shown, key = { it.movie.key }) { credit ->
                        val saved = state.watchStates[credit.movie.key]
                        PosterCard(
                            movie = credit.movie,
                            onClick = { onMovieClick(credit.movie) },
                            dimmed = saved == true,
                            action = { WatchlistToggle(watched = saved, onToggle = { viewModel.toggleWatchlist(credit.movie) }) },
                            extra = {
                                ReleaseYear(credit.movie)
                                if (credit.roles.isNotEmpty()) {
                                    Text(
                                        text = credit.roles.joinToString(" · "),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonHeader(person: Person) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            MoviePoster(posterPath = person.profilePath, title = person.name, modifier = Modifier.width(110.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = person.name.orEmpty(), style = MaterialTheme.typography.headlineSmall)
                person.birthday?.takeIf { it.isNotBlank() }?.let { born ->
                    val place = person.placeOfBirth?.takeIf { it.isNotBlank() }
                    Text(
                        text = if (place != null) stringResource(R.string.person_born_in, formatIsoDay(born), place)
                        else stringResource(R.string.person_born, formatIsoDay(born)),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                person.deathday?.takeIf { it.isNotBlank() }?.let {
                    Text(text = stringResource(R.string.person_died, formatIsoDay(it)), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        person.biography?.takeIf { it.isNotBlank() }?.let { bio ->
            Text(
                text = bio,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else BIO_LINES,
                overflow = TextOverflow.Ellipsis
            )
            if (bio.length > BIO_FOLD_CHARS) {
                TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                    Text(stringResource(if (expanded) R.string.show_less else R.string.show_more))
                }
            }
        }
        Text(text = stringResource(R.string.section_filmography), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun CreditFilter(selected: MediaType?, onSelected: (MediaType?) -> Unit) {
    val options = listOf(null to R.string.genre_all, MediaType.MOVIE to R.string.media_movies, MediaType.TV to R.string.media_tv)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
        items(options.size) { index ->
            val (type, label) = options[index]
            FilterChip(selected = selected == type, onClick = { onSelected(type) }, label = { Text(stringResource(label)) })
        }
    }
}

private const val BIO_LINES = 5

/** Shorter bios fit in [BIO_LINES] anyway, so they get no "More". */
private const val BIO_FOLD_CHARS = 320
