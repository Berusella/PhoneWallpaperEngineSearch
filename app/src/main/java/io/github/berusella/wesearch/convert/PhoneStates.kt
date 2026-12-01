package io.github.berusella.wesearch.convert

import io.github.berusella.wesearch.download.ConvertedFile
import io.github.berusella.wesearch.download.LibraryEntry
import weworkshop.mpkg.Quality
import weworkshop.mpkg.SceneConverter
import weworkshop.mpkg.Size
import weworkshop.steam.RecordLine

/** A downloaded Scene as the Downloaded list and the detail screen show its conversion. */
sealed interface PhoneState {
    data object NotConverted : PhoneState

    data object Queued : PhoneState

    /** [text]: "Converting · texture 3 of 6". */
    data class Converting(val text: String, val fraction: Float, val cancelling: Boolean) : PhoneState

    /** [quality]: "Half" (what the choice meant), null when converted.json doesn't know the file (e.g. after a reinstall). */
    /**
     * [outdated]: converted.json says an older converter revision made the file (0.9 copied DXT
     * pictures the phone can't show, had fewer shader fixes and no option values); converting
     * again gives a better file. False when the revision is unknown (no record).
     */
    data class Converted(
        val fileName: String,
        val path: String,
        val bytes: Long,
        val quality: String?,
        val notes: List<String>,
        val outdated: Boolean = false,
    ) : PhoneState {
        /** "Converted · Half · 10 MB" */
        val summary: String get() = listOfNotNull("Converted", quality, RecordLine.formatBytes(bytes).takeIf { it.isNotEmpty() }).joinToString(" · ")

        /** "Half · 10 MB" */
        val sizeText: String get() = listOfNotNull(quality, RecordLine.formatBytes(bytes).takeIf { it.isNotEmpty() }).joinToString(" · ")
    }

    /** The last attempt failed; [previous] is an older converted file that is still there. */
    data class Failed(val reason: String, val previous: Converted?) : PhoneState
}

/** Pure, unit-tested: which [PhoneState] an item is in. */
object PhoneStates {
    fun isScene(type: String?): Boolean = type.equals("Scene", ignoreCase = true)

    /** Null for anything that is not a complete Scene (Video rows stay as they are; Web and Application get no convert action). */
    fun of(entry: LibraryEntry?, conv: ConversionsState): PhoneState? {
        if (entry == null || !isScene(entry.type) || !entry.complete) return null
        return of(entry.id, entry.converted, conv)
    }

    fun of(id: Long, file: ConvertedFile?, conv: ConversionsState): PhoneState {
        conv.running?.takeIf { it.request.id == id }?.let {
            return PhoneState.Converting(
                if (it.cancelling) "Cancelling" else "Converting · ${it.progress.text}",
                it.progress.fraction,
                it.cancelling,
            )
        }
        if (conv.queued.any { it.id == id }) return PhoneState.Queued
        val converted = file?.let { f ->
            val rec = conv.records[id]?.takeIf { it.file == f.name }
            PhoneState.Converted(
                f.name, f.path, f.bytes, rec?.let { Quality.ofDivisor(it.divisor).label }, rec?.notes.orEmpty(),
                outdated = rec != null && rec.revision < SceneConverter.REVISION,
            )
        }
        val failure = conv.failures[id]
        if (failure != null && (file == null || failure.at >= file.modifiedAt)) return PhoneState.Failed(failure.reason, converted)
        return converted ?: PhoneState.NotConverted
    }

    /**
     * The quality sheet's lines: "Original · 3840 × 2160", and for Auto what it picks here.
     * [largest]: the plan's biggest colour texture (null while it is read or when there is none).
     */
    fun optionLine(q: Quality, largest: Size?, screenLongEdge: Int): String {
        val d = Quality.divisorFor(q, largest, screenLongEdge)
        val size = largest?.let { weworkshop.mpkg.Pixels.reduce(it, d) }?.let { "${it.width} × ${it.height}" }
        return when (q) {
            // Until the scene is read Auto can't say what it picks.
            Quality.AUTO -> if (size == null) "Auto" else "Auto · ${Quality.ofDivisor(d).label}, $size"
            else -> q.label + (size?.let { " · $it" } ?: "")
        }
    }

    /** One sentence under each choice in the sheet. */
    fun optionHelp(q: Quality): String = when (q) {
        Quality.AUTO -> "Keeps the biggest picture at least as large as this screen."
        Quality.ORIGINAL -> "Full size. Largest file, most memory on the phone."
        Quality.HALF -> "Half width and height. Lighter, usually still sharp."
        Quality.QUARTER -> "A quarter. Smallest; for slow phones or huge scenes."
    }
}
