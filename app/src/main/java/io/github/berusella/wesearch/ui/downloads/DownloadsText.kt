package io.github.berusella.wesearch.ui.downloads

import io.github.berusella.wesearch.download.LibraryEntry
import io.github.berusella.wesearch.logic.Job
import io.github.berusella.wesearch.logic.JobSnapshot
import weworkshop.steam.WorkshopItem

/** What the Downloads tab hands to the detail screen and the queue. */
object DownloadsText {
    private fun item(id: Long, title: String, preview: String?, type: String?, size: Long?) = WorkshopItem(
        id = id, title = title, previewUrl = preview.orEmpty(), type = type, ageRating = null, category = null,
        tags = emptyList(), fileSize = size ?: 0, subscriptions = 0, lifetimeSubscriptions = 0, favorited = 0, views = 0,
        score = null, votesUp = null, votesDown = null, timeCreated = 0, timeUpdated = 0, creatorId = 0, creatorName = null,
        shortDescription = "",
    )

    /** The detail screen's instant data from a job's snapshot. */
    fun itemOf(j: Job): WorkshopItem = item(j.id, j.title, j.previewUrl, j.type, j.fileSize)

    /**
     * The detail screen's instant data from a folder (marker or project.json): title, type, the
     * size on disk and the local preview picture, so it shows something offline too.
     */
    fun itemOf(e: LibraryEntry): WorkshopItem = item(e.id, e.title, e.previewPath, e.type, e.size.takeIf { it > 0 })

    /** Resume: the job's snapshot when there is one, else what the folder says. */
    fun snapshotOf(e: LibraryEntry, j: Job?): JobSnapshot = JobSnapshot(
        id = e.id,
        title = j?.title?.ifBlank { null } ?: e.title,
        previewUrl = j?.previewUrl,
        fileSize = j?.fileSize,
        type = j?.type ?: e.type,
    )
}
