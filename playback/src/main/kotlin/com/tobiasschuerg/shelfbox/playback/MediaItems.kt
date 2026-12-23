package com.tobiasschuerg.shelfbox.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.tobiasschuerg.shelfbox.api.LibraryItem
import com.tobiasschuerg.shelfbox.api.MediaProgress
import com.tobiasschuerg.shelfbox.data.EpisodeEntry
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Builds the [MediaItem]s of the browse tree. */
@OptIn(UnstableApi::class)
class MediaItems(
    private val context: Context,
    private val isDownloaded: (MediaId.Playable) -> Boolean = { false },
    private val speed: () -> Float = { 1f },
) {

    fun coverUri(itemId: String): Uri = CoverProvider.uri(context, itemId)

    fun folder(
        id: MediaId,
        title: String,
        subtitle: String? = null,
        artworkItemId: String? = null,
        artworkUri: String? = null,
        childStyle: Int = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
    ): MediaItem {
        val extras = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, childStyle)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, childStyle)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setArtworkUri(artworkItemId?.let(::coverUri) ?: artworkUri?.toUri())
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .setExtras(extras)
            .build()
        return MediaItem.Builder().setMediaId(id.asString()).setMediaMetadata(metadata).build()
    }

    fun book(item: LibraryItem, progress: MediaProgress?, groupTitle: String? = null, showRemaining: Boolean = false): MediaItem {
        val metadata = item.media.metadata
        val sequence = metadata.series.firstOrNull()?.sequence
        return playable(
            id = MediaId.Book(item.id),
            title = metadata.title.orEmpty(),
            subtitle = listOfNotNull(metadata.displayAuthor, sequence?.let { "#$it" }).joinToString(" · ").ifEmpty { null },
            artist = metadata.displayAuthor,
            albumTitle = metadata.seriesName?.takeIf { it.isNotBlank() },
            artworkItemId = item.id,
            durationSeconds = item.media.duration,
            progress = progress,
            mediaType = MediaMetadata.MEDIA_TYPE_AUDIO_BOOK,
            groupTitle = groupTitle,
            showRemaining = showRemaining,
        )
    }

    fun episode(
        entry: EpisodeEntry,
        progress: MediaProgress?,
        showShowTitle: Boolean,
        groupTitle: String? = null,
        showRemaining: Boolean = false,
    ): MediaItem {
        val episode = entry.episode
        // The remaining time is more useful than the date of an episode that's already started
        val date = (episode.publishedAt ?: episode.addedAt)?.takeIf { it > 0 && !showRemaining }?.let(::formatDate)
        // Date first, it is what tells new episodes apart
        val subtitle = if (showShowTitle) listOfNotNull(date, entry.showTitle).joinToString(" · ") else date
        return playable(
            id = MediaId.Episode(entry.itemId, episode.id),
            title = episode.title,
            subtitle = subtitle,
            artist = entry.showAuthor ?: entry.showTitle,
            albumTitle = entry.showTitle,
            artworkItemId = entry.itemId,
            durationSeconds = episode.duration.takeIf { it > 0 } ?: episode.audioTrack?.duration ?: 0.0,
            progress = progress,
            mediaType = MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE,
            groupTitle = groupTitle,
            showRemaining = showRemaining,
        )
    }

    /** A continue-listening entry, which is either a book or the episode last played of a show. */
    fun inProgress(item: LibraryItem, progress: (String, String?) -> MediaProgress?): MediaItem {
        val episode = item.recentEpisode
        return if (item.isPodcast && episode != null) {
            val entry = EpisodeEntry(item.id, item.libraryId, episode, item.media.metadata.title, item.media.metadata.displayAuthor)
            episode(entry, progress(item.id, episode.id), showShowTitle = true, showRemaining = true)
        } else {
            book(item, progress(item.id, null), showRemaining = true)
        }
    }

    fun downloaded(id: MediaId.Playable, title: String, author: String?, durationSeconds: Double, progress: MediaProgress?) = playable(
        id = id,
        title = title,
        subtitle = author,
        artist = author,
        albumTitle = null,
        artworkItemId = id.itemId,
        durationSeconds = durationSeconds,
        progress = progress,
        mediaType = if (id is MediaId.Episode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_AUDIO_BOOK,
        groupTitle = null,
    )

    private fun playable(
        id: MediaId.Playable,
        title: String,
        subtitle: String?,
        artist: String?,
        albumTitle: String?,
        artworkItemId: String,
        durationSeconds: Double,
        progress: MediaProgress?,
        mediaType: Int,
        groupTitle: String?,
        showRemaining: Boolean = false,
    ): MediaItem {
        val extras = Bundle()
        when {
            progress == null || (progress.currentTime <= 0.0 && !progress.isFinished) ->
                extras.putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_NOT_PLAYED)

            progress.isFinished ->
                extras.putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED)

            else -> {
                extras.putInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED)
                val fraction = progress.progress.takeIf { it > 0 }
                    ?: if (durationSeconds > 0) progress.currentTime / durationSeconds else 0.0
                extras.putDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, fraction.coerceIn(0.0, 1.0))
            }
        }
        if (groupTitle != null) extras.putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, groupTitle)
        if (isDownloaded(id)) extras.putLong(MediaConstants.EXTRAS_KEY_DOWNLOAD_STATUS, MediaConstants.EXTRAS_VALUE_STATUS_DOWNLOADED)
        val remaining = if (showRemaining) remainingText(progress, durationSeconds) else null
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            // Remaining time first, it is what matters when picking up where you left off
            .setSubtitle(listOfNotNull(remaining, subtitle?.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { null })
            .setArtist(artist)
            .setAlbumTitle(albumTitle)
            .setArtworkUri(coverUri(artworkItemId))
            .setDurationMs((durationSeconds * 1000).toLong().takeIf { it > 0 })
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(mediaType)
            .setExtras(extras)
            .build()
        return MediaItem.Builder().setMediaId(id.asString()).setMediaMetadata(metadata).build()
    }

    /** "Heute", "Gestern", "Montag", "3. Okt." or "3. Okt. 2025". */
    fun formatDate(epochMillis: Long): String {
        val locale = Locale.getDefault()
        return when (val relative = RelativeDate.of(epochMillis, System.currentTimeMillis())) {
            RelativeDate.Today -> context.getString(R.string.date_today)
            RelativeDate.Yesterday -> context.getString(R.string.date_yesterday)
            is RelativeDate.ThisWeek -> relative.date.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
            is RelativeDate.ThisYear -> relative.date.format(formatter(locale, "dMMM"))
            is RelativeDate.Older -> relative.date.format(formatter(locale, "dMMMyyyy"))
        }
    }

    /** Building a formatter is slow, and long episode lists need one per row. */
    private val formatters = ConcurrentHashMap<Pair<Locale, String>, DateTimeFormatter>()

    private fun formatter(locale: Locale, skeleton: String): DateTimeFormatter = formatters.getOrPut(locale to skeleton) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }

    /** "noch 1 h 12 min", or null when the title hasn't been started or is finished. */
    private fun remainingText(progress: MediaProgress?, durationSeconds: Double): String? {
        if (progress == null || progress.isFinished || progress.currentTime <= 0) return null
        val duration = progress.duration.takeIf { it > 0 } ?: durationSeconds
        if (duration <= 0) return null
        // At the playback speed, that's the time it really takes
        val minutes = ((duration - progress.currentTime) / speed().coerceAtLeast(0.1f) / 60).toInt().coerceAtLeast(1)
        val time = if (minutes >= 60) {
            context.getString(R.string.duration_hours_minutes, minutes / 60, minutes % 60)
        } else {
            context.getString(R.string.duration_minutes, minutes)
        }
        return context.getString(R.string.time_left, time)
    }
}
