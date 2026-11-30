package io.github.berusella.wesearch.ui.detail

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.gif.AnimatedImageDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.images.Thumbnails
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.buffer

const val PREVIEW_PAGER_TAG = "detail-previews"
const val PREVIEW_PLAY_TAG = "detail-preview-play"

/**
 * The detail screen's pictures: the main preview and the item's extra images, swiped
 * sideways, with "2 / 5" in the corner. Pictures arrive through Steam's resizer at a size for
 * the screen and show whole (fit). A GIF shows its first frame; "Play" animates that one
 * picture (coil-gif's decoder on that request only) until it is stopped or swiped away.
 * [gifPages] tells screenshots which pages to treat as GIFs (there is no disk cache to look at).
 */
@Composable
fun PreviewPager(urls: List<String>, modifier: Modifier = Modifier, gifPages: Set<Int>? = null) {
    if (urls.isEmpty()) {
        Box(modifier.background(WeColors.surface).testTag(PREVIEW_PAGER_TAG), contentAlignment = Alignment.Center) {
            Icon(WeIcons.image, contentDescription = "No preview", tint = WeColors.control, modifier = Modifier.size(32.dp))
        }
        return
    }
    Box(modifier.background(WeColors.surface).testTag(PREVIEW_PAGER_TAG)) {
        val pager = rememberPagerState { urls.size }
        var playing by remember(urls) { mutableStateOf<Int?>(null) }
        val gifs = remember(urls) { mutableStateMapOf<Int, Boolean>() }
        val current = pager.currentPage
        // One animated picture at a time: swiping away stops it.
        LaunchedEffect(current) { if (playing != null && playing != current) playing = null }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { urls[it] }) { page ->
            PreviewImage(
                url = urls[page],
                playing = playing == page,
                description = "Preview ${page + 1} of ${urls.size}",
                onGif = { gifs[page] = it },
            )
        }
        val isGif = gifPages?.contains(current) ?: (gifs[current] == true)
        if (isGif) {
            PlayButton(
                playing = playing == current,
                onClick = { playing = if (playing == current) null else current },
                modifier = Modifier.align(Alignment.BottomStart),
            )
        }
        if (urls.size > 1) {
            Text(
                "${current + 1} / ${urls.size}",
                style = WeType.captionNum,
                color = WeColors.text,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(WeColors.scrim, WeShapes.mark)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .clearAndSetSemantics { },
            )
        }
    }
}

@Composable
private fun PreviewImage(url: String, playing: Boolean, description: String, onGif: (Boolean) -> Unit) {
    val context = LocalContext.current
    val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val src = remember(url, widthPx) { Thumbnails.resized(url, Thumbnails.detailSize(widthPx)) }
    val scope = rememberCoroutineScope()
    var failed by remember(src) { mutableStateOf(false) }
    val request = remember(src, playing) {
        val b = ImageRequest.Builder(context).data(src)
        if (playing) {
            // Same URL (from the disk cache), decoded as an animation; not kept in the memory cache.
            b.decoderFactory(AnimatedImageDecoder.Factory())
            b.memoryCachePolicy(CachePolicy.DISABLED)
        }
        b.build()
    }
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = request,
            contentDescription = description,
            placeholder = ColorPainter(WeColors.surface2),
            error = ColorPainter(WeColors.surface2),
            contentScale = ContentScale.Fit,
            onSuccess = {
                failed = false
                if (!playing) scope.launch { onGif(isGifInCache(context, src)) }
            },
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
        if (failed) {
            Icon(WeIcons.image, contentDescription = null, tint = WeColors.control, modifier = Modifier.align(Alignment.Center).size(32.dp))
        }
    }
}

/** Whether Coil's disk cache holds a GIF for [key] (its first bytes say "GIF8"). */
private suspend fun isGifInCache(context: Context, key: String): Boolean = withContext(Dispatchers.IO) {
    try {
        val cache = SingletonImageLoader.get(context).diskCache ?: return@withContext false
        cache.openSnapshot(key)?.use { snap ->
            cache.fileSystem.source(snap.data).buffer().use { s -> s.request(4) && s.readUtf8(4) == "GIF8" }
        } ?: false
    } catch (e: Exception) {
        false
    }
}

@Composable
private fun PlayButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(WeSpacing.target)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (playing) "Stop the animation" else "Play the animation" }
            .testTag(PREVIEW_PLAY_TAG)
            .padding(start = 8.dp, end = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .background(WeColors.scrim, WeShapes.control)
                .padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp)
                .clearAndSetSemantics { },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(if (playing) WeIcons.pause else WeIcons.play, contentDescription = null, tint = WeColors.text, modifier = Modifier.size(18.dp))
            Text(if (playing) "Stop" else "Play", style = WeType.label, color = WeColors.text)
        }
    }
}
