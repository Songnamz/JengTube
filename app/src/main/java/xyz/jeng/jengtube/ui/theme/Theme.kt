package xyz.jeng.jengtube.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val JengRed = Color(0xFFFF2D3F)
val Background = Color(0xFF0F0F0F)
val Surface2 = Color(0xFF212121)
val Surface3 = Color(0xFF2E2E2E)
val TextSecondary = Color(0xFFAAAAAA)

private val DarkScheme = darkColorScheme(
    primary = JengRed,
    onPrimary = Color.White,
    secondary = Color.White,
    onSecondary = Color.Black,
    background = Background,
    onBackground = Color.White,
    surface = Background,
    onSurface = Color.White,
    surfaceVariant = Surface2,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = Surface2,
    surfaceContainerLow = Background,
    surfaceContainerHigh = Surface2,
    surfaceContainerHighest = Surface3,
    secondaryContainer = Surface3,
    onSecondaryContainer = Color.White,
    outline = Color(0xFF3F3F3F),
    outlineVariant = Color(0xFF303030),
)

@Composable
fun JengTubeTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DarkScheme, content = content)
}
