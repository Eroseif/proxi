package app.proxi.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlin.math.max

/**
 * Keeps a chat screen above the keyboard on every phone. Some phones resize the window when the keyboard opens
 * and also report the keyboard as an inset, which pushed the message box to the top of the screen (seen on a
 * Pixel). This measures how much the window already shrank and only adds the remainder as padding.
 */
@Composable
fun Modifier.keyboardSafe(): Modifier {
    val density = LocalDensity.current
    val direction: LayoutDirection = LocalLayoutDirection.current
    val orientation = LocalConfiguration.current.orientation
    var baseline by remember(orientation) { mutableIntStateOf(0) }
    var current by remember(orientation) { mutableIntStateOf(0) }
    val bars = WindowInsets.systemBars
    val imeBottom = WindowInsets.ime.getBottom(density)
    val alreadyShrunk = (baseline - current).coerceAtLeast(0)
    val imePadding = (imeBottom - alreadyShrunk).coerceAtLeast(0)
    val bottomPx = max(bars.getBottom(density), imePadding)
    return this
        .onSizeChanged {
            current = it.height
            if (it.height > baseline) baseline = it.height
        }
        .padding(
            start = with(density) { bars.getLeft(density, direction).toDp() },
            top = with(density) { bars.getTop(density).toDp() },
            end = with(density) { bars.getRight(density, direction).toDp() },
            bottom = with(density) { bottomPx.toDp() }
        )
}
