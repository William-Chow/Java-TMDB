package com.movie.tmdb.app.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.play.core.review.ReviewManagerFactory
import com.movie.tmdb.app.R
import com.movie.tmdb.app.TmdbApplication
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.ui.theme.LayarTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The three bottom-bar destinations. */
enum class Destination(val labelRes: Int, val iconRes: Int) {
    DISCOVER(R.string.nav_discover, R.drawable.ic_explore),
    WATCHLIST(R.string.nav_watchlist, R.drawable.ic_bookmark),
    MORE(R.string.nav_more, R.drawable.ic_more_horiz)
}

class MainActivity : ComponentActivity() {

    private var backPressedTime = 0L

    /** Survives rotation through the saved state below; not a ViewModel, as it is pure UI. */
    private val destination = mutableStateOf(Destination.DISCOVER)

    /** Watched films when last seen; -1 until the first count arrives. */
    private var lastWatchedCount = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        // Android 15+ forces edge-to-edge on apps targeting it; this makes 9-14 match, and the
        // Scaffold insets (top bar, navigation bar, content padding) already account for the bars.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString(KEY_DESTINATION)
            ?.let { name -> Destination.entries.firstOrNull { it.name == name } }
            ?.let { destination.value = it }

        setContent {
            LayarTheme {
                LayarApp(
                    destination = destination.value,
                    onDestination = { destination.value = it },
                    onMovieClick = ::openMovie,
                    onOpenStats = ::openStats
                )
            }
        }

        watchForReviewMoment()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Back from another tab returns to Discover before it can leave the app.
                if (destination.value != Destination.DISCOVER) {
                    destination.value = Destination.DISCOVER
                    return
                }
                if (backPressedTime + 3000 > System.currentTimeMillis()) {
                    finish()
                } else {
                    Toast.makeText(this@MainActivity, R.string.press_back_again, Toast.LENGTH_LONG).show()
                }
                backPressedTime = System.currentTimeMillis()
            }
        })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_DESTINATION, destination.value.name)
    }

    /**
     * Google Play's review sheet, offered once: right after the user marks a film watched (here or
     * on its page), once they have watched a few and have had the app for a couple of days. Never
     * at launch, and Play itself decides whether the sheet actually shows.
     */
    private fun watchForReviewMoment() {
        val container = (application as TmdbApplication).container
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                container.repository.observeWatched().map { it.size }.distinctUntilChanged().collect { count ->
                    val grew = lastWatchedCount in 0 until count
                    lastWatchedCount = count
                    if (grew && count >= REVIEW_AFTER_WATCHED && !container.settings.reviewAsked && installedLongEnough()) {
                        container.settings.reviewAsked = true
                        askForReview()
                    }
                }
            }
        }
    }

    private fun installedLongEnough(): Boolean {
        val installedAt = runCatching { packageManager.getPackageInfo(packageName, 0).firstInstallTime }.getOrNull()
            ?: return false
        return System.currentTimeMillis() - installedAt >= REVIEW_MIN_INSTALL_AGE_MS
    }

    private fun askForReview() {
        val manager = ReviewManagerFactory.create(this)
        manager.requestReviewFlow().addOnCompleteListener { request ->
            if (request.isSuccessful && !isFinishing && !isDestroyed) {
                manager.launchReviewFlow(this, request.result)
            }
        }
    }

    private fun openMovie(movie: Movie) {
        startActivity(ViewActivity.intent(this, movie.type, movie.id))
    }

    private fun openStats() {
        startActivity(Intent(this, StatsActivity::class.java))
    }

    private companion object {
        const val KEY_DESTINATION = "destination"
        const val REVIEW_AFTER_WATCHED = 3
        const val REVIEW_MIN_INSTALL_AGE_MS = 2L * 24 * 60 * 60 * 1000
    }
}

@Composable
private fun LayarApp(
    destination: Destination,
    onDestination: (Destination) -> Unit,
    onMovieClick: (Movie) -> Unit,
    onOpenStats: () -> Unit
) {
    // Each screen draws its own top bar, which handles the status bar; this Scaffold only adds
    // the bottom navigation, so it must not pad for the system bars a second time.
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar {
                Destination.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == destination,
                        onClick = { onDestination(item) },
                        icon = { Icon(painterResource(item.iconRes), contentDescription = null) },
                        label = { Text(stringResource(item.labelRes)) }
                    )
                }
            }
        }
    ) { innerPadding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
        when (destination) {
            Destination.DISCOVER -> DiscoverScreen(onMovieClick = onMovieClick, modifier = modifier)
            Destination.WATCHLIST -> WatchlistScreen(
                onMovieClick = onMovieClick,
                onBrowse = { onDestination(Destination.DISCOVER) },
                onOpenStats = onOpenStats,
                modifier = modifier
            )
            Destination.MORE -> MoreScreen(onOpenStats = onOpenStats, modifier = modifier)
        }
    }
}
