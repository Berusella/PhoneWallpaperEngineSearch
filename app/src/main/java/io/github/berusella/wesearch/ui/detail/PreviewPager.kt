package io.github.berusella.wesearch.ui.detail

import android.content.Context
import android.graphics.drawable.Animatable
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
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.snapshots.SnapshotStateMap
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
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import coil3.DrawableImage
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.gif.AnimatedImageDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.berusella.wesearch.log.AppLog
import io.github.berusella.wesearch.logic.ImageKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.images.Thumbnails
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.buffer

const val PREVIEW_PAGER_TAG = "detail-previews"
const val PREVIEW_PLAY_TAG = "detail-preview-play"
const val PREVIEW_IMAGE_TAG = "detail-preview-image"

/** What a preview page can do; [PreviewPager] shows the Play control only for [ANIMATED]. */
enum class PreviewMotion { UNKNOWN, STILL, ANIMATED }

/**
 * The detail screen's pictures: the main preview and the item's extra images, swiped
 * sideways, with "2 / 5" in the corner. Pictures arrive through Steam's resizer at a size for
 * the screen and show whole (fit); the resizer keeps a GIF's frames, so the cached file is the
 * animation itself.
 *
 * Whether a page is animated is read from the downloaded bytes (GIF with more than one frame,
 * or animated WebP), never from the URL. An animated page plays when tapped anywhere (or by
 * itself with [autoPlay], "Animate previews" in Settings); a second tap stops it. One animated
 * picture at a time: swiping away stops it. Still pictures have no Play control at all.
 * [gifPages] tells screenshots which pages to treat as animated (there is no disk cache to read).
 */
@Composable
fun PreviewPager(
    urls: List<String>,
    modifier: Modifier = Modifier,
    gifPages: Set<Int>? = null,
    autoPlay: Boolean = false,
    /**
     * What each picture turned out to be, by URL. Keyed by URL and kept across changes of
     * [urls]: the list grows when the full details arrive, and a page that already loaded
     * does not load (or report) again. Stage 5 keyed this by page and reset it with the list,
     * which lost the answer for the main preview and hid Play (the phone bug).
     */
    motion: SnapshotStateMap<String, PreviewMotion> = remember { mutableStateMapOf() },
) {
    if (urls.isEmpty()) {
        Box(modifier.background(WeColors.surface).testTag(PREVIEW_PAGER_TAG), contentAlignment = Alignment.Center) {
            Icon(WeIcons.image, contentDescription = "No preview", tint = WeColors.control, modifier = Modifier.size(32.dp))
        }
        return
    }
    Box(modifier.background(WeColors.surface).testTag(PREVIEW_PAGER_TAG)) {
        val pager = rememberPagerState { urls.size }
        // The playing picture and the ones the user stopped, by URL (stable when the list grows).
        var playingUrl by remember { mutableStateOf<String?>(null) }
        val stopped = remember { mutableStateMapOf<String, Boolean>() }
        /** The animated request of the playing picture has drawn its first frame. */
        var ready by remember { mutableStateOf(false) }
        val current = pager.currentPage.coerceIn(0, urls.lastIndex)
        val playing: Int? = playingUrl?.let { u -> urls.indexOf(u).takeIf { it >= 0 } }
        fun isAnimated(page: Int) = gifPages?.contains(page) ?: (motion[urls[page]] == PreviewMotion.ANIMATED)
        // One animated picture at a time: swiping away stops it.
        LaunchedEffect(current) {
            if (playingUrl != null && playingUrl != urls[current]) {
                playingUrl = null
                ready = false
            }
        }
        val currentAnimated = isAnimated(current)
        LaunchedEffect(autoPlay, current, currentAnimated) {
            if (autoPlay && currentAnimated && playingUrl == null && stopped[urls[current]] != true) {
                playingUrl = urls[current]
                ready = false
            }
        }
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { urls[it] }) { page ->
            val animated = isAnimated(page)
            PreviewImage(
                url = urls[page],
                page = page,
                playing = playing == page,
                description = "Preview ${page + 1} of ${urls.size}",
                motionKnown = motion[urls[page]].let { it != null && it != PreviewMotion.UNKNOWN },
                onMotion = { motion[urls[page]] = it },
                onPlaying = { ready = true },
                modifier = if (animated) {
                    Modifier
                        .clickable(role = Role.Button, onClickLabel = if (playing == page) "Stop the animation" else "Play the animation") {
                            val u = urls[page]
                            AppLog.i("Preview ${page + 1}: ${if (playingUrl == u) "stop" else "play"} tapped")
                            if (playingUrl == u) {
                                playingUrl = null
                                stopped[u] = true
                            } else {
                                playingUrl = u
                                stopped.remove(u)
                            }
                            ready = false
                        }
                        .semantics {
                            stateDescription = when {
                                playing != page -> "Animated, stopped"
                                ready -> "Playing"
                                else -> "Loading the animation"
                            }
                        }
                } else {
                    Modifier
                },
            )
        }
        if (currentAnimated) {
            // Shows the state; the whole picture is the button (this pill is only a label).
            PlayLabel(
                state = when {
                    playing != current -> PlayState.STOPPED
                    ready -> PlayState.PLAYING
                    else -> PlayState.LOADING
                },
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
private fun PreviewImage(
    url: String,
    page: Int,
    playing: Boolean,
    description: String,
    motionKnown: Boolean,
    onMotion: (PreviewMotion) -> Unit,
    onPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val widthPx = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val src = remember(url, widthPx) { Thumbnails.resized(url, Thumbnails.detailSize(widthPx)) }
    val scope = rememberCoroutineScope()
    var failed by remember(src) { mutableStateOf(false) }
    val still = remember(src) { PreviewRequests.still(context, src) }
    Box(modifier.fillMaxSize().testTag(PREVIEW_IMAGE_TAG)) {
        // The still picture stays underneath, so starting the animation never flashes empty.
        AsyncImage(
            model = still,
            contentDescription = description,
            placeholder = ColorPainter(WeColors.surface2),
            error = ColorPainter(WeColors.surface2),
            contentScale = ContentScale.Fit,
            onSuccess = {
                failed = false
                // UNKNOWN (no cached file to read) never overrides an answer already known.
                // onSuccess fires again whenever the page re-enters composition: read the file once.
                if (!motionKnown) {
                    scope.launch { motionInCache(context, src, page).takeIf { it != PreviewMotion.UNKNOWN }?.let(onMotion) }
                }
            },
            onError = { failed = true },
            modifier = Modifier.fillMaxSize(),
        )
        if (playing) {
            val animated = remember(src) { PreviewRequests.animated(context, src) }
            AsyncImage(
                model = animated,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                onSuccess = { s ->
                    onPlaying()
                    val d = (s.result.image as? DrawableImage)?.drawable
                    scope.launch {
                        // The painter starts the drawable once it is on screen; check a moment later.
                        delay(700)
                        val inner = (d as? coil3.size.ScaleDrawable)?.child ?: d
                        AppLog.i(
                            "Preview animation: page ${page + 1}, ${d?.javaClass?.simpleName ?: "no drawable"}" +
                                (inner?.takeIf { it !== d }?.let { " (${it.javaClass.simpleName})" } ?: "") +
                                ", animatable ${d is Animatable}, running ${(d as? Animatable)?.isRunning}",
                        )
                    }
                },
                onError = { e -> AppLog.i("Preview animation failed: ${e.result.throwable.javaClass.simpleName}") },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (failed) {
            Icon(WeIcons.image, contentDescription = null, tint = WeColors.control, modifier = Modifier.align(Alignment.Center).size(32.dp))
        }
    }
}

/**
 * The two requests for a preview. Stage 5 asked for the animation by changing the decoder (and
 * the memory cache policy) of the still's request on the same AsyncImage; Coil's AsyncImage
 * compares models with [coil3.compose.AsyncImageModelEqualityDelegate.Default] (data, memory
 * and disk cache keys, size, scale, precision), which ignores both, so it kept the still and
 * never ran the animated request: Play did nothing. The animated request now has its own memory
 * cache key and its own AsyncImage over the still.
 */
object PreviewRequests {
    fun still(context: Context, src: String): ImageRequest = ImageRequest.Builder(context).data(src).build()

    fun animated(context: Context, src: String): ImageRequest = ImageRequest.Builder(context)
        .data(src) // same bytes as the still, from the disk cache (the resizer keeps a GIF's frames)
        .decoderFactory(AnimatedImageDecoder.Factory())
        // Not the still's memory entry (a single bitmap), and not kept: an animation holds
        // several MB of frames.
        .memoryCacheKey("$src#animated")
        .memoryCachePolicy(CachePolicy.DISABLED)
        .build()
}

/**
 * Reads the cached file behind [key] (Coil's disk cache) and decides from its bytes whether it
 * is an animation. A GIF counts only with two or more frames. Reads the first 32 bytes, and for
 * a GIF streams its blocks up to the second frame. Logged once per page (the caller skips pages
 * whose answer is known), so Copy log shows why a Play control did or did not appear.
 */
private suspend fun motionInCache(context: Context, key: String, page: Int): PreviewMotion = withContext(Dispatchers.IO) {
    try {
        val cache = SingletonImageLoader.get(context).diskCache ?: return@withContext PreviewMotion.UNKNOWN
        cache.openSnapshot(key)?.use { snap ->
            val fs = cache.fileSystem
            val size = fs.metadataOrNull(snap.data)?.size ?: -1L
            // The header only; a GIF's blocks are then walked on a stream up to its second frame.
            val head = fs.source(snap.data).buffer().use { s ->
                s.request(ImageKind.HEADER_BYTES.toLong())
                s.readByteArray(minOf(s.buffer.size, ImageKind.HEADER_BYTES.toLong()))
            }
            val frames = if (head.size >= 6 && head[0] == 'G'.code.toByte()) {
                fs.source(snap.data).buffer().use { ImageKind.gifFrames(it.inputStream(), max = 2) }
            } else {
                null
            }
            val kind = ImageKind.sniff(head, frames)
            val frameText = frames?.let { if (it >= 2) ", 2 or more frames" else ", $it frame" } ?: ""
            AppLog.i("Preview ${page + 1}: ${kind.name.lowercase().replace('_', ' ')}$frameText" + (if (size >= 0) ", ${size / 1024} KB" else ""))
            if (kind.animated) PreviewMotion.ANIMATED else PreviewMotion.STILL
        } ?: PreviewMotion.UNKNOWN
    } catch (e: Exception) {
        PreviewMotion.UNKNOWN
    }
}

private enum class PlayState { STOPPED, LOADING, PLAYING }

/** "Play" / "Loading" / "Stop" over the picture's corner; the picture itself takes the tap. */
@Composable
private fun PlayLabel(state: PlayState, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(WeSpacing.target)
            .clearAndSetSemantics { }
            .testTag(PREVIEW_PLAY_TAG)
            .padding(start = 8.dp, end = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .background(WeColors.scrim, WeShapes.control)
                .padding(start = 6.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (state) {
                PlayState.LOADING -> CircularProgressIndicator(color = WeColors.text, strokeWidth = 2.dp, modifier = Modifier.padding(1.dp).size(16.dp))
                PlayState.PLAYING -> Icon(WeIcons.pause, contentDescription = null, tint = WeColors.text, modifier = Modifier.size(18.dp))
                PlayState.STOPPED -> Icon(WeIcons.play, contentDescription = null, tint = WeColors.text, modifier = Modifier.size(18.dp))
            }
            Text(
                when (state) {
                    PlayState.STOPPED -> "Play"
                    PlayState.LOADING -> "Loading"
                    PlayState.PLAYING -> "Stop"
                },
                style = WeType.label, color = WeColors.text,
            )
        }
    }
}
