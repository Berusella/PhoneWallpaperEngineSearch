package io.github.berusella.wesearch.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.berusella.wesearch.convert.PhoneState
import io.github.berusella.wesearch.download.DlButton
import io.github.berusella.wesearch.ui.convert.ConvertActions
import io.github.berusella.wesearch.ui.convert.PhoneConvertBlock
import io.github.berusella.wesearch.download.DlButtons
import io.github.berusella.wesearch.logic.DetailText
import io.github.berusella.wesearch.ui.components.WeButton
import io.github.berusella.wesearch.ui.components.WeButtonKind
import io.github.berusella.wesearch.ui.components.WeIcons
import io.github.berusella.wesearch.ui.theme.WeColors
import io.github.berusella.wesearch.ui.theme.WeShapes
import io.github.berusella.wesearch.ui.theme.WeType

const val DETAIL_DOWNLOAD_TAG = "detail-download"

class DownloadBoxActions(
    val onDownload: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onCopyPath: (String) -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onAllowStorage: () -> Unit = {},
    /** Done: the Downloads tab, Downloaded section. */
    val onShowDownloads: () -> Unit = {},
    /** Done, a Scene: converting it for the phone. */
    val convert: ConvertActions = ConvertActions(),
)

/**
 * The detail screen's download box (DESIGN.md "Download box"): the button alone while idle; the
 * place in the queue with Cancel while it waits; a line with the percentage, Cancel and a thin
 * bar while it runs; the path with Copy once on the phone (kept across restarts: it comes from
 * the folder), then the import hint and the sound fact (said here once, not on every item).
 */
@Composable
fun DownloadBox(state: DlButton, actions: DownloadBoxActions, modifier: Modifier = Modifier, phone: PhoneState? = null, itemId: Long = 0) {
    Column(
        modifier
            .fillMaxWidth()
            .testTag(DETAIL_DOWNLOAD_TAG)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (state) {
            DlButton.Ready -> WeButton("Download", onClick = actions.onDownload, kind = WeButtonKind.PRIMARY, modifier = Modifier.fillMaxWidth())
            is DlButton.Queued -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            if (state.paused) WeIcons.warning else WeIcons.download, contentDescription = null,
                            tint = if (state.paused) WeColors.warn else WeColors.accent, modifier = Modifier.size(18.dp),
                        )
                        Text(DlButtons.queuedLabel(state), style = WeType.strong, color = WeColors.text)
                    }
                    WeButton("Cancel", onClick = actions.onCancel, kind = WeButtonKind.TEXT)
                }
                if (state.paused) {
                    Hint("Downloads are paused until you sign in to Steam; the queue then continues by itself.")
                    WeButton("Sign in", onClick = actions.onSignIn, kind = WeButtonKind.FILLED, modifier = Modifier.fillMaxWidth())
                } else {
                    Hint("Downloads run one at a time; this one starts when it's its turn, also in the background.")
                }
            }
            DlButton.Incomplete -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(WeIcons.warning, contentDescription = null, tint = WeColors.warn, modifier = Modifier.size(18.dp))
                    Text("An unfinished download is on the phone", style = WeType.strong, color = WeColors.warn)
                }
                WeButton("Resume download", onClick = actions.onDownload, kind = WeButtonKind.PRIMARY, modifier = Modifier.fillMaxWidth())
                Hint("Only what is missing is fetched; files already there are checked.")
            }
            DlButton.NeedsSignIn -> {
                WeButton("Sign in to download", onClick = actions.onSignIn, kind = WeButtonKind.FILLED, modifier = Modifier.fillMaxWidth())
                Hint("Downloads need a Steam account; browsing doesn't.")
            }
            DlButton.NeedsStorage -> {
                WeButton("Allow file access to download", onClick = actions.onAllowStorage, kind = WeButtonKind.FILLED, modifier = Modifier.fillMaxWidth())
                Hint("Downloads go to Download/WE-Workshop/, which needs All files access. Turn it on, then come back.")
            }
            is DlButton.Running -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(DlButtons.runningLabel(state), style = WeType.strong.copy(fontFeatureSettings = "tnum"), color = WeColors.text)
                        if (state.percent != null && !state.cancelling && !state.stage.equals("Downloading", ignoreCase = true)) Text(state.stage, style = WeType.caption, color = WeColors.text2)
                    }
                    WeButton("Cancel", onClick = actions.onCancel, kind = WeButtonKind.TEXT, enabled = !state.cancelling)
                }
                ProgressBar(state.percent)
            }
            is DlButton.Done -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(WeIcons.check, contentDescription = null, tint = WeColors.ok, modifier = Modifier.size(18.dp))
                    Text("Downloaded", style = WeType.strong, color = WeColors.ok)
                }
                Text(state.path, style = WeType.mono, color = WeColors.text2)
                state.note?.let { Text(it, style = WeType.caption, color = WeColors.warn) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.offset(x = (-8).dp)) {
                    WeButton("Copy path", onClick = { actions.onCopyPath(state.path) }, kind = WeButtonKind.TEXT)
                    WeButton("Show in Downloads", onClick = actions.onShowDownloads, kind = WeButtonKind.TEXT)
                }
                if (phone == null) {
                    Hint("Import this in the Wallpaper Engine app. ${DetailText.SILENT_NOTE}")
                } else {
                    // A Scene: Wallpaper Engine on the phone imports the converted .mpkg, not the folder.
                    PhoneConvertBlock(phone, actions.convert, Modifier.padding(top = 2.dp), id = itemId, prominent = true)
                    if (phone is PhoneState.Converted) Hint("Import the converted file in the Wallpaper Engine app. ${DetailText.SILENT_NOTE}")
                }
            }
            is DlButton.Failed -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(WeIcons.warning, contentDescription = null, tint = WeColors.warn, modifier = Modifier.size(18.dp))
                    Text(
                        when {
                            state.needsSignIn -> "Download waits for a sign-in"
                            state.cancelled -> "Download cancelled"
                            else -> "Download failed"
                        },
                        style = WeType.strong, color = WeColors.warn,
                    )
                }
                Text(state.reason.replaceFirstChar { it.uppercase() }, style = WeType.body, color = WeColors.text2)
                if (state.needsSignIn) {
                    WeButton("Sign in", onClick = actions.onSignIn, kind = WeButtonKind.PRIMARY, modifier = Modifier.fillMaxWidth())
                } else {
                    WeButton("Retry", onClick = actions.onDownload, kind = WeButtonKind.PRIMARY, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = WeType.caption, color = WeColors.text2)
}

/** 3 dp bar (DESIGN.md: transform scale): accent on surface-3; empty until there is a percentage. */
@Composable
private fun ProgressBar(percent: Int?) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(WeColors.surface3, WeShapes.tinyMark),
    ) {
        if (percent != null) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .graphicsLayer {
                        scaleX = percent.coerceIn(0, 100) / 100f
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                    .background(WeColors.accent, WeShapes.tinyMark),
            )
        }
    }
}
