package com.movie.tmdb.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.movie.tmdb.app.R
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.util.Utils
import java.util.Locale

/** TMDB posters are 2:3. */
private const val POSTER_ASPECT_RATIO = 2f / 3f

/** How faint a watched film's poster is in the browse grids. */
private const val DIMMED_ALPHA = 0.45f

/** Start fetching the next page while this many items are still below the fold. */
private const val LOAD_MORE_THRESHOLD = 4

/** The country's name in the user's language ("Malaysia", "Malasia"), from its ISO code. */
fun countryName(region: String): String =
    Locale("", region).getDisplayCountry(Locale.getDefault()).ifBlank { region }

@Composable
fun ErrorState(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

/**
 * TMDB image widths, picked for how wide the image is drawn: a grid card is ~150 dp, so w342
 * covers it on a 3x screen at a third of w500's bytes, which matters on mobile data.
 */
enum class ImageSize(val path: String) {
    /** Cast photos and small rows. */
    SMALL("w185"),
    /** Grid cards. */
    MEDIUM("w342"),
    /** The poster on a film's own page. */
    LARGE("w500")
}

/**
 * Pinning the poster ratio stops the grid from reflowing as images arrive. A null [title] marks
 * the image decorative, for cards whose title is already read out below it.
 */
@Composable
fun MoviePoster(
    posterPath: String?,
    title: String?,
    modifier: Modifier = Modifier,
    size: ImageSize = ImageSize.MEDIUM
) {
    val fallback = painterResource(R.drawable.ic_no_exist)
    AsyncImage(
        model = posterPath?.let { "${Utils.IMAGE_BASE_URL}${size.path}$it" },
        contentDescription = title?.let { stringResource(R.string.poster_of, it) },
        contentScale = ContentScale.Crop,
        placeholder = painterResource(R.drawable.ic_logo),
        error = fallback,
        fallback = fallback,
        modifier = modifier.aspectRatio(POSTER_ASPECT_RATIO)
    )
}

/** A streaming service's square logo, rounded like the services' own app icons. */
@Composable
fun ProviderLogo(logoPath: String?, name: String?, size: Dp, modifier: Modifier = Modifier) {
    AsyncImage(
        model = logoPath?.let { "${Utils.LOGO_URL}$it" },
        contentDescription = name,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size / 5))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    )
}

/**
 * A poster with its title below; [action] sits in the top-end corner on a dark disc so it stays
 * visible on any poster, and [extra] adds lines under the title. [dimmed] fades the poster, for
 * films the user has already watched.
 */
@Composable
fun PosterCard(
    movie: Movie,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    dimmed: Boolean = false,
    action: @Composable (() -> Unit)? = null,
    extra: @Composable ColumnScope.() -> Unit = {}
) {
    Card(modifier = modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Box {
            // The title is printed (and read out) below, so the poster itself is decorative.
            MoviePoster(
                posterPath = movie.posterPath,
                title = null,
                modifier = Modifier.fillMaxWidth().alpha(if (dimmed) DIMMED_ALPHA else 1f)
            )
            if (action != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) { action() }
            }
        }
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Text(
                text = movie.title ?: movie.originalTitle ?: "",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            extra()
        }
    }
}

/** Bookmark on a dark disc: saved (filled), watched (tick), or not saved (outline). */
@Composable
fun WatchlistToggle(watched: Boolean?, onToggle: () -> Unit) {
    IconButton(onClick = onToggle) {
        Icon(
            painter = painterResource(
                when (watched) {
                    null -> R.drawable.ic_bookmark_border
                    false -> R.drawable.ic_bookmark
                    true -> R.drawable.ic_check_circle
                }
            ),
            contentDescription = stringResource(
                if (watched == null) R.string.add_to_watchlist else R.string.remove_from_watchlist
            ),
            tint = if (watched == null) Color.White else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
    }
}

/** The browse grid: pages in more rows as the user nears the end. */
@Composable
fun MovieGrid(
    movies: List<Movie>,
    watchStates: Map<String, Boolean>,
    isLoadingMore: Boolean,
    loadMoreFailed: Boolean,
    onLoadMore: () -> Unit,
    onToggleWatchlist: (Movie) -> Unit,
    onMovieClick: (Movie) -> Unit
) {
    val gridState = rememberLazyGridState()
    val shouldLoadMore by remember(movies.size) {
        derivedStateOf {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible >= movies.size - LOAD_MORE_THRESHOLD
        }
    }

    // Keyed on the size too: a page that adds only a few rows leaves shouldLoadMore true,
    // and an effect keyed on the flag alone would never ask again.
    LaunchedEffect(shouldLoadMore, movies.size) {
        if (shouldLoadMore) onLoadMore()
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 150.dp),
        contentPadding = PaddingValues(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(movies, key = { it.key }) { movie ->
            val watched = watchStates[movie.key] == true
            PosterCard(
                movie = movie,
                onClick = { onMovieClick(movie) },
                dimmed = watched,
                action = { WatchlistToggle(watched = watchStates[movie.key], onToggle = { onToggleWatchlist(movie) }) },
                extra = {
                    ReleaseYear(movie)
                    if (watched) {
                        Text(
                            text = stringResource(R.string.watched),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            )
        }
        if (isLoadingMore) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
        } else if (loadMoreFailed) {
            // The scroll trigger has already fired for this position, so retrying needs a tap.
            item(span = { GridItemSpan(maxLineSpan) }) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    TextButton(onClick = onLoadMore) { Text(stringResource(R.string.retry)) }
                }
            }
        }
    }
}

/** "2026 · ★ 7.8" under a poster (with "TV" first for a series), when TMDB has either. */
@Composable
fun ReleaseYear(movie: Movie) {
    val year = movie.releaseDate?.take(4)?.takeIf { it.length == 4 }
    val rating = movie.voteAverage?.takeIf { it > 0 && movie.voteCount > 0 }
    val series = if (movie.isTv) stringResource(R.string.tv_label) else null
    val text = listOfNotNull(series, year, rating?.let { "★ %.1f".format(Locale.getDefault(), it) }).joinToString(" · ")
    if (text.isNotEmpty()) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * The user's own rating as five stars, in halves: [halfStars] 1 (½★) to 10 (★★★★★). Read out as
 * "4.5 of 5 stars" rather than five icons.
 */
@Composable
fun RatingStars(halfStars: Int, modifier: Modifier = Modifier, size: Dp = 14.dp) {
    val description = stringResource(R.string.rating_stars, halfStars / 2.0)
    Row(modifier = modifier.clearAndSetSemantics { contentDescription = description }) {
        for (star in 1..5) {
            val icon = when {
                halfStars >= star * 2 -> R.drawable.ic_star
                halfStars == star * 2 - 1 -> R.drawable.ic_star_half
                else -> R.drawable.ic_star_border
            }
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(size)
            )
        }
    }
}
