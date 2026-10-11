package com.tobiasschuerg.shelfdrive.playback

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.ConcatenatingMediaSource2
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.tobiasschuerg.shelfdrive.api.AbsApi

/**
 * Turns a title into a single media source spanning all of its audio files.
 *
 * Multi-file audiobooks then have one timeline from start to end, so positions, chapters and the progress bar
 * all use book time rather than file time.
 */
@OptIn(UnstableApi::class)
class SessionMediaSourceFactory(
    private val sessions: ListeningSessions,
    private val api: AbsApi,
    private val tracks: MediaSource.Factory,
) : MediaSource.Factory {

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        if (mediaItem.localConfiguration?.uri?.scheme != ListeningSessions.SCHEME) return tracks.createMediaSource(mediaItem)
        val open = sessions[mediaItem.mediaId] ?: error("No open session for ${mediaItem.mediaId}")
        val builder = ConcatenatingMediaSource2.Builder().setMediaItem(mediaItem)
        open.session.audioTracks.sortedBy { it.startOffset }.forEach { track ->
            val trackItem = MediaItem.Builder()
                .setUri(api.contentUrl(track.contentUrl).toString())
                .setMimeType(track.mimeType)
                .build()
            builder.add(tracks.createMediaSource(trackItem), (track.duration * 1000).toLong())
        }
        return builder.build()
    }

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        tracks.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        tracks.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = tracks.supportedTypes
}
