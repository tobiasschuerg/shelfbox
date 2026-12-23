package com.tobiasschuerg.shelfbox.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.cast.Cast
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import com.google.android.gms.cast.MediaStatus
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.tobiasschuerg.shelfbox.api.AbsApi
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Plays on the phone, or on a Cast device while a Cast session is connected, and moves playback between them.
 *
 * The app plays a title as one item spanning all of its audio files, so positions and chapters are in book time.
 * A Cast device can only play the files one after the other, so they go there as a queue, and this player shows
 * that queue to the rest of the app as the one item again: same media id, book positions, ended only after the
 * last file.
 */
@OptIn(UnstableApi::class)
class CastBookPlayer private constructor(
    private val context: Context,
    private val castPlayer: CastPlayer,
    private val queue: CastQueue,
) : ForwardingSimpleBasePlayer(castPlayer) {

    /**
     * Called when the Cast device can't load the title, e.g. because the token in its urls expired, with the number
     * of failed loads in a row.
     */
    var onLoadFailed: (failures: Int) -> Unit = {}

    private val handler = Handler(Looper.getMainLooper())

    /** Whether playback runs on a Cast device. */
    val isRemote: Boolean get() = castPlayer.deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE

    /** Loads the title on the Cast device again where it was, with fresh urls. */
    fun reload() {
        val title = queue.title ?: return
        if (!isRemote) return
        queue.load(castPlayer, title, queue.positionMs)
        invalidateState()
    }

    override fun getState(): State {
        val state = super.getState()
        if (!isRemote) return state
        // A session that was already running when the app started still plays one of our titles
        val title = queue.title ?: queue.adopt(castPlayer)?.also { queue.title = it } ?: return state
        val live = queue.liveTrack(castPlayer, title)
        val idle = castPlayer.playbackState == STATE_IDLE
        val idleReason = if (idle) idleReason() else MediaStatus.IDLE_REASON_NONE
        if (live != null) {
            queue.loading = false
            if (!idle) {
                queue.ended = false
                queue.failures = 0
            }
            // The device goes idle after every file, only after the last one the title ended
            if (idle && idleReason == MediaStatus.IDLE_REASON_FINISHED && live.index == title.tracks.lastIndex) queue.ended = true
            if (idle && idleReason == MediaStatus.IDLE_REASON_ERROR && queue.reportedLoad != queue.loads) {
                queue.reportedLoad = queue.loads
                val failures = ++queue.failures
                Log.w(TAG, "The Cast device couldn't load ${title.id} ($failures in a row)")
                handler.post { onLoadFailed(failures) }
            }
        } else if (!queue.loading && !queue.ended && title.durationMs - queue.positionMs < END_TOLERANCE_MS) {
            // The device may drop its queue together with finishing the last file
            queue.ended = true
        }
        val playbackState = when {
            queue.loading -> STATE_BUFFERING
            queue.ended -> STATE_ENDED
            live == null -> STATE_IDLE
            // Between two files, or while a new queue replaces the old one
            idle && castPlayer.playWhenReady && idleReason in CONTINUING -> STATE_BUFFERING
            else -> state.playbackState
        }
        val item = MediaItemData.Builder(title.id)
            .setMediaItem(title.item)
            .setDurationUs(Util.msToUs(title.durationMs))
            .setIsSeekable(true)
            .build()
        val position = PositionSupplier { queue.positionOf(castPlayer, title) }
        return state.buildUpon()
            .clearPositionDiscontinuity()
            .setPlaylist(listOf(item))
            .setCurrentMediaItemIndex(0)
            .setContentPositionMs(position)
            .setContentBufferedPositionMs(position)
            .setTotalBufferedDurationMs(PositionSupplier.ZERO)
            .setPlaybackState(playbackState)
            .setIsLoading(playbackState == STATE_BUFFERING)
            .setAvailableCommands(state.availableCommands.buildUpon().addAll(*TITLE_COMMANDS).build())
            .build()
    }

    override fun handleSetMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        if (!isRemote) return super.handleSetMediaItems(mediaItems, startIndex, startPositionMs)
        val item = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: return clear()
        val title = queue.titleFor(item) ?: run {
            Log.w(TAG, "Can't cast ${item.mediaId}, it has no open session")
            return Futures.immediateVoidFuture()
        }
        queue.title = title
        queue.ended = false
        queue.load(castPlayer, title, if (startPositionMs == C.TIME_UNSET) 0 else startPositionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>): ListenableFuture<*> {
        val title = queue.title
        // New metadata for the title, e.g. the chapter, the device keeps playing the same files
        if (isRemote && title != null && mediaItems.singleOrNull()?.mediaId == title.id) {
            queue.title = title.copy(item = mediaItems.single())
            return Futures.immediateVoidFuture()
        }
        return super.handleReplaceMediaItems(fromIndex, toIndex, mediaItems)
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> =
        if (isRemote) clear() else super.handleRemoveMediaItems(fromIndex, toIndex)

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val title = queue.title
        if (!isRemote || title == null) return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        val target = (if (seekCommand == COMMAND_SEEK_TO_DEFAULT_POSITION || positionMs == C.TIME_UNSET) 0 else positionMs)
            .coerceIn(0, title.durationMs)
        val playing = queue.liveTrack(castPlayer, title) != null && !queue.ended && castPlayer.playbackState != STATE_IDLE
        if (playing) {
            val (index, offset) = title.locate(target)
            queue.positionMs = target
            castPlayer.seekTo(index, offset)
        } else {
            // Ended, stopped, or still loading: load it again from there
            queue.ended = false
            queue.load(castPlayer, title, target)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        val title = queue.title
        // Stopped on the device, e.g. from the TV remote, play loads it again where it was
        if (isRemote && title != null && !queue.loading && !queue.ended && castPlayer.playbackState == STATE_IDLE) {
            queue.load(castPlayer, title, queue.positionMs)
            return Futures.immediateVoidFuture()
        }
        return super.handlePrepare()
    }

    private fun clear(): ListenableFuture<*> {
        queue.title = null
        // Not to be picked up again while the device still reports it
        queue.joinable = false
        queue.loading = false
        queue.ended = false
        castPlayer.clearMediaItems()
        return Futures.immediateVoidFuture()
    }

    private fun idleReason(): Int = runCatching {
        Cast.getSingletonInstance(context).currentCastSession?.remoteMediaClient?.mediaStatus?.idleReason
    }.getOrNull() ?: MediaStatus.IDLE_REASON_NONE

    companion object {
        private const val TAG = "CastBookPlayer"

        /** File durations from the server can be off a little, this close to the end counts as played to it. */
        private const val END_TOLERANCE_MS = 5_000L

        /** Idle reasons that mean the device moves on by itself. */
        private val CONTINUING = setOf(MediaStatus.IDLE_REASON_NONE, MediaStatus.IDLE_REASON_FINISHED, MediaStatus.IDLE_REASON_INTERRUPTED)

        private val TITLE_COMMANDS = intArrayOf(
            COMMAND_GET_CURRENT_MEDIA_ITEM,
            COMMAND_GET_TIMELINE,
            COMMAND_GET_METADATA,
            COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            COMMAND_SEEK_TO_DEFAULT_POSITION,
            COMMAND_SET_MEDIA_ITEM,
            COMMAND_CHANGE_MEDIA_ITEMS,
            COMMAND_PREPARE,
            COMMAND_PLAY_PAUSE,
        )

        fun create(context: Context, localPlayer: Player, sessions: ListeningSessions, api: AbsApi): CastBookPlayer {
            val queue = CastQueue(sessions, api)
            val castPlayer = CastPlayer.Builder(context)
                .setLocalPlayer(localPlayer)
                .setTransferCallback(queue::transfer)
                .build()
            return CastBookPlayer(context, castPlayer, queue)
        }
    }
}

/**
 * One audio file of a title on a Cast device. Its media id says which title it belongs to and where it starts in it,
 * so the title can be put back together from the device's queue, also when joining a session that already runs.
 * [load] tells loads of the same title apart, the device reports the old queue for a moment after a new one.
 */
data class CastTrack(val titleId: String, val index: Int, val startMs: Long, val durationMs: Long, val load: Int = 0) {

    val mediaId: String get() = "$titleId#$index@$startMs+$durationMs~$load"

    val endMs: Long get() = startMs + durationMs

    companion object {
        private val ID = Regex("""^(.+)#(\d+)@(\d+)\+(\d+)~(\d+)$""")

        fun parse(mediaId: String?): CastTrack? {
            val match = ID.matchEntire(mediaId ?: return null) ?: return null
            val (titleId, index, start, duration, load) = match.destructured
            return CastTrack(titleId, index.toInt(), start.toLong(), duration.toLong(), load.toInt())
        }
    }
}

/**
 * A title as it plays on a Cast device: [item] is what the app shows, [tracks] where its files are in it, and
 * [files] what the device loads for them. The files are kept, the listening session closes when the title ends.
 */
data class CastTitle(val item: MediaItem, val tracks: List<CastTrack>, val files: List<MediaItem> = emptyList()) {

    val id: String get() = item.mediaId

    val durationMs: Long get() = tracks.maxOf { it.endMs }

    /** The file playing at [positionMs] of the title, and the position in that file. */
    fun locate(positionMs: Long): Pair<Int, Long> {
        val position = positionMs.coerceIn(0, durationMs)
        val index = tracks.indexOfLast { it.startMs <= position }.coerceAtLeast(0)
        return index to (position - tracks[index].startMs).coerceIn(0, tracks[index].durationMs)
    }
}

/** What plays on the Cast device, shared by [CastBookPlayer] and the transfer between phone and device. */
@OptIn(UnstableApi::class)
internal class CastQueue(
    private val sessions: ListeningSessions,
    private val api: AbsApi,
) {
    /** The title put on the device, null while the phone plays. */
    var title: CastTitle? = null

    /** Whether a title found on the device is ours to continue, not after the app removed it there. */
    var joinable = true

    /** Last known position in the title, used while the device doesn't report one. */
    var positionMs = 0L

    /** Asked the device to load the title, it doesn't play it yet. */
    var loading = false

    /** The device played the title to the end. */
    var ended = false

    /** Loads asked for so far. Only the files of the last one count, and each failed one is reported once. */
    var loads = 0

    /** The load whose failure was reported last. */
    var reportedLoad = -1

    /** Failed loads since the device played last. */
    var failures = 0

    /** The title of [item] as files on the device, null without an open session. */
    fun titleFor(item: MediaItem): CastTitle? {
        val open = sessions[item.mediaId] ?: return null
        val audioTracks = open.session.audioTracks.sortedBy { it.startOffset }
        if (audioTracks.isEmpty()) return null
        val tracks = audioTracks.mapIndexed { index, track ->
            CastTrack(item.mediaId, index, (track.startOffset * 1000).toLong(), (track.duration * 1000).toLong())
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(open.session.displayTitle)
            .setArtist(open.session.displayAuthor)
            .setAlbumTitle(open.session.displayAuthor)
            .setArtworkUri(api.coverUrl(open.id.itemId, width = COVER_SIZE).toString().toUri())
            .setMediaType(if (open.id is MediaId.Episode) MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
            .build()
        val files = audioTracks.map { track ->
            MediaItem.Builder()
                .setUri(api.contentUrl(track.contentUrl).toString())
                .setMimeType(track.mimeType ?: DEFAULT_MIME_TYPE)
                .setMediaMetadata(metadata)
                .build()
        }
        return CastTitle(item, tracks, files)
    }

    /** A title already playing on the device, put together from its queue. */
    fun adopt(player: Player): CastTitle? {
        if (!joinable) return null
        val timeline = player.currentTimeline
        val window = Timeline.Window()
        val items = (0 until timeline.windowCount).map { timeline.getWindow(it, window).mediaItem }
        val tracks = items.map { CastTrack.parse(it.mediaId) ?: return null }
        val first = tracks.firstOrNull() ?: return null
        if (tracks.any { it.titleId != first.titleId || it.load != first.load }) return null
        loads = first.load
        val item = MediaItem.Builder().setMediaId(first.titleId).setMediaMetadata(items.first().mediaMetadata).build()
        val sorted = items.zip(tracks).sortedBy { it.second.index }
        return CastTitle(item, sorted.map { it.second }, sorted.map { it.first })
    }

    /** The file of [title] the device plays now, null when it plays something else, an older load, or nothing. */
    fun liveTrack(player: Player, title: CastTitle): CastTrack? =
        CastTrack.parse(player.currentMediaItem?.mediaId)?.takeIf { it.titleId == title.id && it.load == loads }

    /** The position in [title], in book time. */
    fun positionOf(player: Player, title: CastTitle): Long {
        if (ended) return title.durationMs
        if (loading) return positionMs
        val track = liveTrack(player, title) ?: return positionMs
        return (track.startMs + player.currentPosition.coerceAtLeast(0)).coerceAtMost(title.durationMs).also { positionMs = it }
    }

    /** Puts [title] on the device, starting at [positionMs] of it, with the current token in the urls. */
    fun load(player: Player, title: CastTitle, positionMs: Long) {
        val (index, offset) = title.locate(positionMs)
        this.positionMs = positionMs
        loading = true
        joinable = true
        loads++
        val items = title.files.zip(title.tracks) { file, track ->
            val metadata = file.mediaMetadata.buildUpon().setArtworkUri(file.mediaMetadata.artworkUri?.let(::withToken)).build()
            file.buildUpon()
                .setMediaId(track.copy(load = loads).mediaId)
                .setUri(file.localConfiguration?.uri?.let(::withToken))
                .setMediaMetadata(metadata)
                .build()
        }
        player.setMediaItems(items, index, offset)
    }

    private fun withToken(uri: Uri): Uri {
        val url = uri.toString().toHttpUrlOrNull() ?: return uri
        return api.withToken(url).toString().toUri()
    }

    /** Moves playback between phone and Cast device when a Cast session starts or ends. */
    fun transfer(source: Player, target: Player) {
        if (target is RemoteCastPlayer) toDevice(source, target) else toPhone(source, target)
    }

    private fun toDevice(phone: Player, device: Player) {
        // Without a title on the phone, whatever already plays on the device stays
        val item = phone.currentMediaItem ?: return
        if (phone.playbackState == Player.STATE_ENDED) return
        val title = titleFor(item) ?: return
        this.title = title
        ended = false
        device.setPlaybackParameters(phone.playbackParameters)
        // Used as autoplay when the device loads the queue
        device.playWhenReady = phone.playWhenReady
        load(device, title, phone.currentPosition)
        Log.i(TAG, "Casting ${title.id}")
    }

    private fun toPhone(device: Player, phone: Player) {
        val title = title ?: return
        val position = positionOf(device, title)
        this.title = null
        loading = false
        ended = false
        val open = sessions[title.id] ?: return
        val local = sessions.mediaItem(open)
        // Keeps the chapter shown, with the artwork the phone can load
        val metadata = title.item.mediaMetadata.buildUpon().setArtworkUri(local.mediaMetadata.artworkUri).build()
        phone.setMediaItem(local.buildUpon().setMediaMetadata(metadata).build(), position)
        phone.setPlaybackParameters(device.playbackParameters)
        // Stopping casting shouldn't make the phone start talking
        phone.playWhenReady = false
        Log.i(TAG, "Back on the phone with ${title.id}")
    }

    private companion object {
        const val TAG = "CastQueue"
        const val COVER_SIZE = 1024
        const val DEFAULT_MIME_TYPE = "audio/mpeg"
    }
}
