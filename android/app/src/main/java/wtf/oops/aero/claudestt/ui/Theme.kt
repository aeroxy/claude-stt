package wtf.oops.aero.claudestt.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The logo's colours: the bot, its eyes, its headphones and the tile behind it.
internal val Orange = Color(0xFFD97757)
private val Ink = Color(0xFF1F1E1D)
internal val Paper = Color(0xFFF6F2EA)
internal val Tile = Color(0xFF2A2724)

private val Night = Color(0xFF171614)

private val Light = lightColorScheme(
    primary = Ink,
    onPrimary = Paper,
    secondaryContainer = Orange,
    onSecondaryContainer = Ink,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    onSurfaceVariant = Color(0xFF666056),
    outline = Color(0xFF8A8276),
    outlineVariant = Color(0xFFDCD5C8),
)

private val Dark = darkColorScheme(
    primary = Orange,
    onPrimary = Ink,
    secondaryContainer = Orange,
    onSecondaryContainer = Ink,
    background = Night,
    onBackground = Paper,
    surface = Night,
    onSurface = Paper,
    onSurfaceVariant = Color(0xFFB0A99C),
    outline = Color(0xFF8A8276),
    outlineVariant = Color(0xFF3A3733),
)

/** Material 3 in the logo's colours, light or dark with the phone. */
@Composable
fun ClaudeSttTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
