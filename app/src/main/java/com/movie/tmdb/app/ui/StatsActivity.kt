package com.movie.tmdb.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.movie.tmdb.app.R
import com.movie.tmdb.app.data.YearStats
import com.movie.tmdb.app.data.toMovie
import com.movie.tmdb.app.model.GenreFilter
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.ui.theme.LayarTheme
import com.movie.tmdb.app.util.Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** A year of watching in numbers, and a picture of it to share. */
class StatsActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            LayarTheme {
                StatsScreen(
                    onBack = { finish() },
                    onMovieClick = { movie -> startActivity(ViewActivity.intent(this, movie.type, movie.id)) }
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StatsScreen(
    onBack: () -> Unit,
    onMovieClick: (Movie) -> Unit,
    viewModel: StatsViewModel = viewModel(factory = StatsViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cardLayer = rememberGraphicsLayer()
    val stats = state.stats

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.stats_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (stats != null && stats.total > 0) {
                        IconButton(onClick = { scope.launch { shareCard(context, cardLayer, stats.year) } }) {
                            Icon(painterResource(R.drawable.ic_share), contentDescription = stringResource(R.string.stats_share))
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (state.isFilling) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.years, key = { it }) { year ->
                    FilterChip(
                        selected = stats?.year == year,
                        onClick = { viewModel.selectYear(year) },
                        label = { Text(year.toString()) }
                    )
                }
            }
            when {
                stats == null -> Unit
                stats.total == 0 -> Text(
                    text = stringResource(R.string.stats_empty, stats.year),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 32.dp)
                )

                else -> {
                    // What's drawn here is also recorded, so Share sends exactly this card.
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .drawWithContent {
                                cardLayer.record { this@drawWithContent.drawContent() }
                                drawLayer(cardLayer)
                            }
                    ) { StatsCard(stats, state.genreNames) }

                    if (stats.filmsWithoutRuntime > 0 && !state.isFilling) {
                        Text(
                            text = pluralStringResource(R.plurals.stats_missing_runtime, stats.filmsWithoutRuntime, stats.filmsWithoutRuntime),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                    }

                    Text(
                        text = stringResource(R.string.stats_favourites),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(stats.favourites, key = { it.key }) { entry ->
                            val movie = entry.toMovie()
                            Column(modifier = Modifier.width(110.dp).clickable { onMovieClick(movie) }) {
                                MoviePoster(posterPath = movie.posterPath, title = movie.title, modifier = Modifier.clip(RoundedCornerShape(8.dp)))
                                Text(
                                    text = movie.title ?: movie.originalTitle.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                                entry.myRating?.let { RatingStars(halfStars = it, size = 12.dp) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private val CardTop = Color(0xFF232A3B)
private val CardBottom = Color(0xFF12151C)
private val CardEdge = Color(0xFF343B4E)
private val CardRaised = Color(0x24FFFFFF)
private val CardAmber = Color(0xFFF2B134)
private val CardCoral = Color(0xFFE5533D)
private val CardText = Color(0xFFF1EEE8)
private val CardMuted = Color(0xFFA9A6B0)

/** The shareable card: always dark and on-brand, whatever theme the phone uses. */
@Composable
private fun StatsCard(stats: YearStats, genreNames: Map<Int, String>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(listOf(CardTop, CardBottom)))
            .border(1.dp, CardEdge, RoundedCornerShape(20.dp))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.stats_card_title, stats.year),
            color = CardAmber,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Column {
            Text(text = stats.total.toString(), color = CardText, fontSize = 56.sp, fontWeight = FontWeight.Black, lineHeight = 60.sp)
            Text(
                text = pluralStringResource(R.plurals.stats_titles_watched, stats.total, stats.total),
                color = CardText,
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = listOfNotNull(
                    if (stats.films > 0) pluralStringResource(R.plurals.stats_films, stats.films, stats.films) else null,
                    if (stats.series > 0) pluralStringResource(R.plurals.stats_series, stats.series, stats.series) else null
                ).joinToString(" · "),
                color = CardMuted,
                style = MaterialTheme.typography.bodyMedium
            )
        }
        // Same height for both tiles, whichever label wraps.
        Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val hours = stats.filmMinutes / 60
            if (hours > 0) {
                StatTile(
                    value = hours.toString(),
                    label = pluralStringResource(R.plurals.stats_hours, hours),
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
            stats.averageRating?.let { average ->
                StatTile(
                    value = "%.1f★".format(Locale.getDefault(), average / 2),
                    label = pluralStringResource(R.plurals.stats_average_of, stats.rated, stats.rated),
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }
        }
        MonthBars(stats.byMonth)
        if (stats.topGenres.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = stringResource(R.string.stats_top_genres), color = CardMuted, style = MaterialTheme.typography.labelLarge)
                val most = stats.topGenres.first().second.coerceAtLeast(1)
                stats.topGenres.forEach { (id, count) ->
                    val name = genreNames[id] ?: GenreFilter.labelFor(id)?.let { stringResource(it) } ?: return@forEach
                    GenreBar(name = name, count = count, fraction = count.toFloat() / most)
                }
            }
        }
        stats.favourites.firstOrNull { it.myRating != null }?.let { best ->
            Column {
                Text(text = stringResource(R.string.stats_top_pick), color = CardMuted, style = MaterialTheme.typography.labelLarge)
                Text(
                    text = best.summary.title ?: best.summary.originalTitle.orEmpty(),
                    color = CardText,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(text = stringResource(R.string.stats_card_footer), color = CardMuted, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun StatTile(value: String, label: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CardRaised)
            .padding(12.dp)
    ) {
        Text(text = value, color = CardAmber, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(text = label, color = CardText, style = MaterialTheme.typography.bodySmall)
    }
}

/** Twelve bars, January first, scaled to the busiest month. */
@Composable
private fun MonthBars(byMonth: List<Int>) {
    val most = byMonth.maxOrNull()?.coerceAtLeast(1) ?: 1
    val locale = Locale.getDefault()
    Row(
        modifier = Modifier.fillMaxWidth().height(84.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        byMonth.forEachIndexed { index, count ->
            Column(modifier = Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(if (count == 0) 0.03f else count.toFloat() / most)
                            .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                            .background(if (count == most && count > 0) CardAmber else CardCoral.copy(alpha = 0.75f))
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = Month.of(index + 1).getDisplayName(TextStyle.NARROW, locale),
                    color = CardMuted,
                    fontSize = 10.sp
                )
            }
        }
    }
}

@Composable
private fun GenreBar(name: String, count: Int, fraction: Float) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = name,
            color = CardText,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(110.dp)
        )
        Box(modifier = Modifier.weight(1f).height(10.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction.coerceIn(0.05f, 1f))
                    .clip(RoundedCornerShape(5.dp))
                    .background(CardAmber)
            )
        }
        Text(text = count.toString(), color = CardMuted, style = MaterialTheme.typography.bodySmall)
    }
}

/** Saves the card as a PNG in the cache and hands it to the share sheet with a link to the app. */
private suspend fun shareCard(context: Context, layer: GraphicsLayer, year: Int) {
    val file = try {
        val bitmap = layer.toImageBitmap().asAndroidBitmap()
        withContext(Dispatchers.IO) {
            // A hardware bitmap can't always be compressed directly; copy it to plain memory.
            val plain = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap
            val dir = File(context.cacheDir, SHARE_DIR).apply { mkdirs() }
            File(dir, "layar-$year.png").also { out -> out.outputStream().use { plain.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        }
    } catch (_: Exception) {
        Toast.makeText(context, R.string.error_generic, Toast.LENGTH_SHORT).show()
        return
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, context.getString(R.string.stats_share_text, year, Utils.PLAY_STORE_URL))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    try {
        context.startActivity(Intent.createChooser(send, context.getString(R.string.stats_share)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.no_browser_app, Toast.LENGTH_SHORT).show()
    }
}

/** Matches res/xml/file_paths.xml; the only folder the FileProvider exposes. */
private const val SHARE_DIR = "shared"
