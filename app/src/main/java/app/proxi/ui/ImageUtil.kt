package app.proxi.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File

object ImageUtil {
    /** Decodes an image (content:// or file://) scaled so the longest side is at most [maxSide]. */
    fun decode(context: Context, uri: Uri, maxSide: Int): Bitmap {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val big = maxOf(w, h)
            if (big > maxSide) {
                val scale = big.toFloat() / maxSide
                decoder.setTargetSize(
                    (w / scale).toInt().coerceAtLeast(1),
                    (h / scale).toInt().coerceAtLeast(1)
                )
            }
        }
    }

    fun saveScaledJpeg(context: Context, uri: Uri, dest: File, maxSide: Int = 512) {
        val bmp = decode(context, uri, maxSide)
        dest.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }
}
