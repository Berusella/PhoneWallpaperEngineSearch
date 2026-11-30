package io.github.berusella.wesearch.screenshots

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.compose.AsyncImageModelEqualityDelegate
import coil3.gif.AnimatedImageDecoder
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.berusella.wesearch.ui.detail.PreviewRequests
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The stage 5 Play bug, pinned down: AsyncImage treats two requests as the same model when
 * Coil's equality delegate says so, and that delegate ignores the decoder. (Robolectric for the
 * Context; it runs in the screenshots job.)
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PreviewRequestTest {
    private val src = "https://images.steamusercontent.com/ugc/1/ABC/?imw=960&imh=960&ima=fit&impolicy=Letterbox&imcolor=%23000000&letterbox=false"

    @Test
    fun stageFivePlayRequestLookedLikeTheStill() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val still = ImageRequest.Builder(ctx).data(src).build()
        val oldPlay = ImageRequest.Builder(ctx).data(src)
            .decoderFactory(AnimatedImageDecoder.Factory())
            .memoryCachePolicy(CachePolicy.DISABLED)
            .build()
        // Equal for AsyncImage: it never started the animated request.
        assertTrue(AsyncImageModelEqualityDelegate.Default.equals(still, oldPlay))
    }

    @Test
    fun theAnimatedRequestIsADifferentModel() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertFalse(AsyncImageModelEqualityDelegate.Default.equals(PreviewRequests.still(ctx, src), PreviewRequests.animated(ctx, src)))
    }
}
