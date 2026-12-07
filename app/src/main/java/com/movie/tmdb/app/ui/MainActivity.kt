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
import com.movie.tmdb.app.R
import com.movie.tmdb.app.model.Movie
import com.movie.tmdb.app.ui.theme.LayarTheme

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
                    onMovieClick = ::openMovie
                )
            }
        }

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

    private fun openMovie(movie: Movie) {
        startActivity(Intent(this, ViewActivity::class.java).putExtra(ViewActivity.EXTRA_MOVIE_ID, movie.id))
    }

    private companion object {
        const val KEY_DESTINATION = "destination"
    }
}

@Composable
private fun LayarApp(
    destination: Destination,
    onDestination: (Destination) -> Unit,
    onMovieClick: (Movie) -> Unit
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
                modifier = modifier
            )
            Destination.MORE -> MoreScreen(modifier = modifier)
        }
    }
}
