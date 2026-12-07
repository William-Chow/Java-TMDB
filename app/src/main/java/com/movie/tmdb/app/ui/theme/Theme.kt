package com.movie.tmdb.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Layar's colours, matching the launcher icon: popcorn amber and a cinema-seat coral on a dark
// screen. Fixed rather than Material You, so the app looks like itself on every phone.
private val Amber = Color(0xFFF2B035)
private val AmberDark = Color(0xFF8A5A00)
private val Coral = Color(0xFFE5533D)
private val CoralDark = Color(0xFFB3261E)
private val Screen = Color(0xFF16181F)
private val ScreenRaised = Color(0xFF20232C)
private val ScreenHigh = Color(0xFF2B2F3A)

private val DarkColors = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF2A1C00),
    primaryContainer = Color(0xFF4A3500),
    onPrimaryContainer = Color(0xFFFFDEA6),
    secondary = Coral,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF5C1A10),
    onSecondaryContainer = Color(0xFFFFDAD4),
    background = Screen,
    onBackground = Color(0xFFE6E1E5),
    surface = Screen,
    onSurface = Color(0xFFE6E1E5),
    surfaceVariant = ScreenHigh,
    onSurfaceVariant = Color(0xFFC9C5D0),
    surfaceContainerLowest = Color(0xFF101217),
    surfaceContainerLow = Color(0xFF1B1E25),
    surfaceContainer = ScreenRaised,
    surfaceContainerHigh = Color(0xFF262A33),
    surfaceContainerHighest = ScreenHigh
)

private val LightColors = lightColorScheme(
    primary = AmberDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDEA6),
    onPrimaryContainer = Color(0xFF2A1C00),
    secondary = CoralDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDAD4),
    onSecondaryContainer = Color(0xFF410001)
)

@Composable
fun LayarTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
