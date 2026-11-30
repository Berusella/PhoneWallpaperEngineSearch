package io.github.berusella.wesearch.ui.images

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import coil3.serviceLoaderEnabled
import coil3.compose.AsyncImage
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.request.crossfade
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.theme.WeColors
import okio.Path.Companion.toOkioPath

/**
 * Workshop previews. Grid and list thumbnails go through Steam's image resizer (the web app's
 * directThumbUrl), so a 360 px JPEG/GIF arrives instead of the full preview, and Coil decodes
 * only the first frame (no animated decoder is registered), downsampled to the tile.
 */
object Thumbnails {
    const val GRID_SIZE = 360
    const val LIST_SIZE = 128
    const val DETAIL_SIZE = 960
    const val DETAIL_SIZE_LARGE = 1280

    /** The resizer size for a full-width preview on a screen [widthPx] wide: 960 up to about 1100 px, else 1280. */
    fun detailSize(widthPx: Int): Int = if (widthPx <= 1100) DETAIL_SIZE else DETAIL_SIZE_LARGE
    const val DISK_CACHE_BYTES = 250L * 1024 * 1024

    private val STEAM_IMAGES = Regex("^https://images\\.steamusercontent\\.com/")

    /** Steam's resizer URL for [url] at [size] px (core.js directThumbUrl); other URLs unchanged. */
    fun resized(url: String, size: Int = GRID_SIZE): String {
        if (url.isEmpty()) return ""
        if (!STEAM_IMAGES.containsMatchIn(url) || url.contains('?')) return url
        return "$url?imw=$size&imh=$size&ima=fit&impolicy=Letterbox&imcolor=%23000000&letterbox=false"
    }

    /** Bytes in Coil's disk cache now (Settings), or null when there is none. */
    suspend fun diskCacheSize(context: Context): Long? = withContext(Dispatchers.IO) {
        try {
            SingletonImageLoader.get(context).diskCache?.size
        } catch (e: Exception) {
            null
        }
    }

    /** Settings, Images, Clear: the disk and memory caches; pictures load again from Steam. */
    suspend fun clearCaches(context: Context) = withContext(Dispatchers.IO) {
        val loader = SingletonImageLoader.get(context)
        loader.memoryCache?.clear()
        try {
            loader.diskCache?.clear()
        } catch (e: Exception) {
            // A file still open is removed when it is closed; the size shows what is left.
        }
    }

    /** [cacheMb]: the disk cache limit from settings.json, read once when the loader is made. */
    fun newImageLoader(context: Context, cacheMb: Int = (DISK_CACHE_BYTES / (1024 * 1024)).toInt()): ImageLoader {
        return ImageLoader.Builder(context)
            // Only what is added here: coil-gif's animated decoder must not be picked up for
            // every request (grids show the first frame); the detail screen asks for it per request.
            .serviceLoaderEnabled(false)
            // OkHttp with its default timeouts; the client is created lazily on the first request.
            .components { add(OkHttpNetworkFetcherFactory()) }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.15).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("images").toOkioPath())
                    .maxSizeBytes(cacheMb.coerceIn(50, 2000) * 1024L * 1024L)
                    .build()
            }
            .crossfade(false)
            .build()
    }
}

/**
 * A preview picture filling its box: flat surface-2 placeholder while it loads (no shimmer),
 * a neutral tile with a picture outline when it fails or there is none.
 */
@Composable
fun Thumb(url: String, size: Int, modifier: Modifier = Modifier, contentDescription: String? = null) {
    val src = remember(url, size) { Thumbnails.resized(url, size) }
    var failed by remember(src) { mutableStateOf(src.isEmpty()) }
    Box(modifier.background(WeColors.surface2)) {
        if (src.isNotEmpty()) {
            val context = LocalContext.current
            val request = remember(src) {
                ImageRequest.Builder(context)
                    .data(src)
                    // Software bitmaps would cost RAM; hardware ones are fine for display.
                    .allowHardware(true)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                placeholder = ColorPainter(WeColors.surface2),
                error = ColorPainter(WeColors.surface2),
                contentScale = ContentScale.Crop,
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (failed) {
            Icon(
                WeIcons.image, contentDescription = null, tint = WeColors.control,
                modifier = Modifier.align(Alignment.Center).size(24.dp),
            )
        }
    }
}
