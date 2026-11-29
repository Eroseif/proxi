package app.proxi.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

val BubbleGrey = Color(0xFF2A2A2A)

/** Colours of sent and received message bubbles, chosen in Settings, Appearance. */
data class BubbleColors(val sent: Color, val received: Color)

val LocalBubbles = staticCompositionLocalOf { BubbleColors(Color(0xFF3A3A3A), Color(0xFF2A2A2A)) }

/** Readable text colour on top of any bubble colour. */
fun contrastOn(background: Color): Color = if (background.luminance() > 0.5f) Color(0xFF111111) else Color(0xFFF2F2F2)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE6E6E6),
    onPrimary = Color(0xFF000000),
    secondary = Color(0xFFBDBDBD),
    onSecondary = Color(0xFF000000),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F2F2),
    surface = Color(0xFF0E0E0E),
    onSurface = Color(0xFFF2F2F2),
    surfaceVariant = Color(0xFF1E1E1E),
    onSurfaceVariant = Color(0xFFBDBDBD),
    outline = Color(0xFF4A4A4A),
    error = Color(0xFFFF6B6B)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F1F1F),
    onPrimary = Color(0xFFFFFFFF),
    secondary = Color(0xFF555555),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF111111),
    surface = Color(0xFFF6F6F6),
    onSurface = Color(0xFF111111),
    surfaceVariant = Color(0xFFEAEAEA),
    onSurfaceVariant = Color(0xFF555555),
    outline = Color(0xFFBDBDBD),
    error = Color(0xFFD32F2F)
)

private val ProxiShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp)
)

/** Dark by default; the user can switch to light in Settings, Appearance. */
@Composable
fun ProxiTheme(dark: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, shapes = ProxiShapes, content = content)
}
