package io.github.berusella.wesearch.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeSpacing
import io.github.berusella.wesearch.ui.theme.WeType
import kotlinx.coroutines.delay

/** One message at the bottom of the screen, with at most one text action ("Undo"). */
data class ToastMessage(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null, val id: Long = 0)

/** The app's toast (favorites.js toast): a new message replaces the current one. */
@Stable
class ToastState {
    var current by mutableStateOf<ToastMessage?>(null)
        private set
    private var next = 0L

    fun show(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
        current = ToastMessage(text, action, onAction, ++next)
    }

    fun dismiss(id: Long? = null) {
        if (id == null || current?.id == id) current = null
    }

    companion object {
        /** How long a message stays: longer with an action or long text (favorites.js). */
        fun durationMs(m: ToastMessage): Long =
            minOf(9_000L, maxOf(if (m.onAction != null) 6_000L else 3_000L, m.text.length * 60L))
    }
}

const val TOAST_TAG = "toast"
const val TOAST_ACTION_TAG = "toast-action"

/**
 * DESIGN.md: bottom, above the nav, 4 dp radius, one optional text action; one of the two
 * things that float (small offset shadow). Tapping the text dismisses it. [autoHide] off for
 * screenshots.
 */
@Composable
fun ToastHost(state: ToastState, modifier: Modifier = Modifier, autoHide: Boolean = true) {
    val m = state.current ?: return
    if (autoHide) {
        LaunchedEffect(m.id) {
            delay(ToastState.durationMs(m))
            state.dismiss(m.id)
        }
    }
    Row(
        modifier
            .padding(horizontal = WeSpacing.gutter, vertical = WeSpacing.gutter)
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .shadow(8.dp, WeShapes.control, ambientColor = Color.Black, spotColor = Color.Black)
            .background(WeColors.surface3, WeShapes.control)
            .heightIn(min = 48.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { state.dismiss(m.id) }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(TOAST_TAG)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(m.text, style = WeType.body, color = WeColors.text, modifier = Modifier.weight(1f).padding(vertical = 12.dp))
        val label = m.action
        val act = m.onAction
        if (label != null && act != null) {
            WeButton(
                label,
                onClick = {
                    state.dismiss(m.id)
                    act()
                },
                kind = WeButtonKind.TEXT,
                textColor = WeColors.accent,
                modifier = Modifier.testTag(TOAST_ACTION_TAG),
            )
        }
    }
}
