package app.proxi.ui

import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.proxi.data.AppearancePrefs
import app.proxi.data.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

data class WallpaperInfo(val id: String, val name: String)

/** Wallpapers are drawn in code (gradients and simple patterns), so they add nothing to the app size. */
val builtInWallpapers = listOf(
    WallpaperInfo("none", "Plain"),
    WallpaperInfo("dusk", "Dusk"),
    WallpaperInfo("ocean", "Ocean"),
    WallpaperInfo("forest", "Forest"),
    WallpaperInfo("sunset", "Sunset"),
    WallpaperInfo("dots", "Dots"),
    WallpaperInfo("grid", "Grid"),
    WallpaperInfo("stars", "Stars")
)

fun DrawScope.drawWallpaper(id: String, custom: ImageBitmap?, dark: Boolean) {
    val w = size.width
    val h = size.height
    fun gradient(top: Long, bottom: Long) = drawRect(Brush.verticalGradient(listOf(Color(top), Color(bottom))))
    when (id) {
        "dusk" -> gradient(0xFF1B2735, 0xFF090A0F)
        "ocean" -> gradient(0xFF0F2027, 0xFF2C5364)
        "forest" -> gradient(0xFF0B3D2E, 0xFF1E6B4F)
        "sunset" -> gradient(0xFF2C1A47, 0xFFD4576B)
        "dots" -> {
            drawRect(if (dark) Color(0xFF10141A) else Color(0xFFF3F3F3))
            val c = if (dark) Color(0x1FFFFFFF) else Color(0x22000000)
            var y = 14f
            while (y < h) {
                var x = 14f
                while (x < w) {
                    drawCircle(c, 2.2f, Offset(x, y))
                    x += 30f
                }
                y += 30f
            }
        }
        "grid" -> {
            drawRect(if (dark) Color(0xFF10141A) else Color(0xFFF3F3F3))
            val c = if (dark) Color(0x18FFFFFF) else Color(0x1A000000)
            var x = 0f
            while (x < w) { drawLine(c, Offset(x, 0f), Offset(x, h), 1f); x += 36f }
            var y = 0f
            while (y < h) { drawLine(c, Offset(0f, y), Offset(w, y), 1f); y += 36f }
        }
        "stars" -> {
            drawRect(Color(0xFF0A0E1A))
            var s = 11
            repeat(110) {
                s = (s * 1103515245 + 12345) and 0x7fffffff
                val x = (s % 1000) / 1000f * w
                s = (s * 1103515245 + 12345) and 0x7fffffff
                val y = (s % 1000) / 1000f * h
                drawCircle(Color(0x88FFFFFF), 1.3f + (s % 3) * 0.4f, Offset(x, y))
            }
        }
        "custom" -> custom?.let { bmp ->
            val scale = max(w / bmp.width, h / bmp.height)
            val srcW = (w / scale).toInt().coerceIn(1, bmp.width)
            val srcH = (h / scale).toInt().coerceIn(1, bmp.height)
            drawImage(
                bmp,
                srcOffset = IntOffset((bmp.width - srcW) / 2, (bmp.height - srcH) / 2),
                srcSize = IntSize(srcW, srcH),
                dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
            )
            drawRect(Color(0x33000000)) // slight dimming so text stays readable
        }
        else -> Unit // plain: the theme background shows through
    }
}

/** The photo chosen from the gallery (kept in private storage), or null. */
@Composable
fun rememberCustomWallpaper(wallpaperId: String): State<ImageBitmap?> {
    val context = LocalContext.current
    val file = remember { File(context.filesDir, "wallpaper.jpg") }
    val stamp = if (wallpaperId == "custom") file.lastModified() else 0L
    return produceState<ImageBitmap?>(null, wallpaperId, stamp) {
        value = if (wallpaperId != "custom" || !file.exists()) null else withContext(Dispatchers.IO) {
            runCatching { ImageUtil.decode(context, Uri.fromFile(file), 1080).asImageBitmap() }.getOrNull()
        }
    }
}

/** Background of the chat screens, following the chosen wallpaper. */
@Composable
fun rememberWallpaperModifier(): Modifier {
    val context = LocalContext.current
    val ap by SettingsStore.appearanceFlow(context).collectAsStateWithLifecycle(AppearancePrefs())
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val custom by rememberCustomWallpaper(ap.wallpaper)
    val id = ap.wallpaper
    val bmp = custom
    return Modifier.drawBehind { drawWallpaper(id, bmp, dark) }
}
