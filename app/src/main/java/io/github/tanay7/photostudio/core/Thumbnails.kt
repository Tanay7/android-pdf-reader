package io.github.tanay7.photostudio.core

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Grid thumbnails from Android's own thumbnail cache (ContentResolver.loadThumbnail: fast, already rotated, shared
 * with every gallery app), kept in a memory cache sized to the device, and loaded a few at a time so fast scrolling
 * through thousands of photos stays smooth. No image-loading library needed.
 */
object Thumbnails {
    private val budget = (Runtime.getRuntime().maxMemory() / 6).coerceIn(24L shl 20, 160L shl 20).toInt()
    private val cache = object : LruCache<String, Bitmap>(budget) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val io = Dispatchers.IO.limitedParallelism(6)

    /** Tests and previews can supply pictures without a content provider. */
    var override: ((Uri, Int) -> Bitmap?)? = null

    private fun key(uri: Uri, size: Int) = "$uri@$size"

    fun cached(uri: Uri, size: Int): Bitmap? = cache.get(key(uri, size))

    suspend fun load(context: Context, uri: Uri, size: Int): Bitmap? {
        cache.get(key(uri, size))?.let { return it }
        override?.let { f -> return f(uri, size)?.also { cache.put(key(uri, size), it) } }
        return withContext(io) {
            val bmp = try {
                context.contentResolver.loadThumbnail(uri, Size(size, size), null)
            } catch (_: Exception) {
                try { Images.decode(context, uri, maxSide = size) } catch (_: Exception) { null }
            }
            bmp?.also { cache.put(key(uri, size), it) }
        }
    }

    fun clear() = cache.evictAll()
}

/** A thumbnail that fades in when it arrives; [sizePx] is the size asked of Android (rounded for cache hits). */
@Composable
fun Thumbnail(uri: Uri, sizePx: Int, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current
    val bucket = when { sizePx <= 192 -> 192; sizePx <= 320 -> 320; sizePx <= 512 -> 512; else -> 768 }
    val image by produceState<ImageBitmap?>(Thumbnails.cached(uri, bucket)?.asImageBitmap(), uri, bucket) {
        if (value == null) value = Thumbnails.load(context, uri, bucket)?.asImageBitmap()
    }
    val alpha by animateFloatAsState(if (image != null) 1f else 0f, tween(160), label = "thumb")
    Box(modifier.background(Color(0x14808080))) {
        image?.let {
            Image(it, null, Modifier.matchParentSize().alpha(alpha), contentScale = contentScale, filterQuality = FilterQuality.Low)
        }
    }
}
