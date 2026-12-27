package com.tobiasschuerg.shelfbox.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.ui.WearUnsuitableOutputPlaybackSuppressionResolverListener
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.tobiasschuerg.shelfbox.api.catching
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

@OptIn(UnstableApi::class)
@kotlin.OptIn(FlowPreview::class)
class PlaybackService : MediaLibraryService() {

    private val scope = MainScope()
    private lateinit var graph: PlaybackGraph
    private lateinit var exoPlayer: ExoPlayer

    /** Null where the app can't cast, see R.bool.cast_enabled. */
    private var castPlayer: CastBookPlayer? = null
    private lateinit var player: ShelfPlayer
    private lateinit var session: MediaLibrarySession
    private lateinit var sync: ProgressSync
    private lateinit var sleepTimer: SleepTimer

    private val settings get() = graph.data.settings
    private val tree get() = graph.browseTree
    private val playlist get() = graph.lastPlaylist

    override fun onCreate() {
        super.onCreate()
        graph = PlaybackGraph.get(this)
        val headphonesRequired = resources.getBoolean(R.bool.headphones_required)
        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                SessionMediaSourceFactory(graph.sessions, graph.data.api, DefaultMediaSourceFactory(graph.dataSourceFactory)),
            )
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                true,
            )
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(60_000, 300_000, 1_000, 2_000)
                    .build(),
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setSuppressPlaybackOnUnsuitableOutput(headphonesRequired)
            .build()
        // Lets the user choose headphones, and starts playing once they are connected
        if (headphonesRequired) exoPlayer.addListener(WearUnsuitableOutputPlaybackSuppressionResolverListener(this))
        exoPlayer.setPlaybackSpeed(settings.playback.value.speed)
        if (resources.getBoolean(R.bool.cast_enabled)) {
            castPlayer = CastBookPlayer.create(this, exoPlayer, graph.sessions, graph.data.api)
            castPlayer?.onLoadFailed = ::onCastLoadFailed
        }
        player = ShelfPlayer(castPlayer ?: exoPlayer, graph.sessions, settings)
        // Play on an episode that ended without the next one starting tries the next one again
        player.continueAfterEnd = {
            val ended = MediaId.parse(player.currentMediaItem?.mediaId.orEmpty()) as? MediaId.Episode
            if (ended != null && settings.playback.value.autoplayNextEpisode) {
                playNextEpisode(ended)
                true
            } else {
                false
            }
        }
        sleepTimer = SleepTimer(player, scope)
        sync = ProgressSync(player, graph.sessions, graph.data, graph.lastPlayed, scope, graph.scope) { finished ->
            val id = finished.id
            if (id is MediaId.Episode) {
                AutoDownloadWorker.scheduleAfterPlayed(this)
                if (settings.playback.value.autoplayNextEpisode) playNextEpisode(id)
            }
        }

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).build().apply { setSmallIcon(R.drawable.ic_notification) },
        )
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .apply { launchIntent()?.let(::setSessionActivity) }
            .build()

        // Keep the car buttons in sync with the speed, the skip intervals and the sleep timer
        scope.launch {
            val shown = settings.playback.map { Triple(it.speed, it.skipBackSeconds, it.skipForwardSeconds) }.distinctUntilChanged()
            combine(shown, sleepTimer.endsAt) { _, endsAt -> endsAt }
                .collect { endsAt ->
                    session.setMediaButtonPreferences(mediaButtons())
                    session.sessionExtras = Bundle().apply { if (endsAt != null) putLong(PlayerCommands.EXTRA_SLEEP_ENDS_AT, endsAt) }
                }
        }
        scope.launch {
            settings.playback.map { it.speed }.distinctUntilChanged().drop(1).collect { player.setPlaybackSpeed(it) }
        }
        // The bookmark button only makes sense for books
        player.addListener(object : Player.Listener {
            private var mediaId: String? = null

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // Chapter title updates replace the item too, only react to another title
                if (mediaItem?.mediaId == mediaId) return
                mediaId = mediaItem?.mediaId
                prefetchNextEpisode(MediaId.parse(mediaId.orEmpty()) as? MediaId.Episode)
                if (castPlayer?.isRemote == true) openMissingSession()
                session.setMediaButtonPreferences(mediaButtons())
                refreshCarLists()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) openMissingSession()
            }
        })
        // Lists open in the car show finished and downloaded state, refresh them when that changes
        scope.launch {
            combine(
                graph.downloads.states.map { states -> states.filterValues { it == DownloadState.Completed }.keys },
                graph.data.repository.progress.map { progress -> progress.filterValues { it.isFinished }.keys },
            ) { downloaded, finished -> downloaded to finished }
                .distinctUntilChanged()
                .drop(1)
                .debounce(2_000)
                .collect { refreshCarLists() }
        }
        scope.launch {
            graph.data.repository.changes.debounce(300).collect { refreshCarLists() }
        }
        scope.launch {
            tree.lastFolderChanged.collect {
                session.notifyChildrenChanged(MediaId.Libraries.asString(), Int.MAX_VALUE, null)
                refreshCarLists()
            }
        }
        // Playback starts from the cached position, follow the server if it knows better and nobody seeked yet
        scope.launch {
            graph.sessions.corrections.collect { (open, positionMs) ->
                val current = player.currentMediaItem?.mediaId == open.id.asString()
                // Seeking an episode that just ended would play it again instead of the next one
                val ended = player.playbackState == Player.STATE_ENDED || player.advancing
                if (current && !ended && abs(player.currentPosition - open.startPositionMs) < CORRECTION_WINDOW_MS) {
                    Log.i(TAG, "Following the server's position ${positionMs}ms instead of ${open.startPositionMs}ms for ${open.id}")
                    player.seekTo(positionMs)
                }
            }
        }
        // Stop and forget everything on logout, and when the phone logs the watch in as somebody else
        scope.launch {
            graph.data.accounts.account.map { it?.userId }.distinctUntilChanged().drop(1).collect {
                player.stop()
                player.clearMediaItems()
                graph.clearHistory()
                session.notifyChildrenChanged(MediaId.Root.asString(), 0, null)
            }
        }
    }

    private var openingSession: Job? = null

    /**
     * Progress and chapters need a listening session. There is none for a title a Cast device already played when the
     * app started, and none any more for one that ended and is played again.
     */
    private fun openMissingSession() {
        val mediaId = player.currentMediaItem?.mediaId
        val id = MediaId.parse(mediaId.orEmpty()) as? MediaId.Playable ?: return
        if (graph.sessions[mediaId] != null) return
        openingSession?.cancel()
        openingSession = scope.launch {
            try {
                graph.sessions.open(id)
                sync.refresh()
            } catch (e: IOException) {
                Log.w(TAG, "Opening a session for $id failed", e)
            }
        }
    }

    /** The Cast device fetches the files itself, with the access token in the url, which may have expired. */
    private fun onCastLoadFailed(failures: Int) {
        scope.launch {
            // Asking the server renews an expired token
            val reachable = catching { graph.data.api.me() }.isSuccess
            if (failures == 1 && reachable) {
                castPlayer?.reload()
            } else {
                session.sendError(SessionError(SessionError.ERROR_IO, getString(R.string.error_cast)))
            }
        }
    }

    /** Parent ids browsers are subscribed to, i.e. lists that are open on the car screen. */
    private val subscriptions: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private fun refreshCarLists() {
        subscriptions.forEach { session.notifyChildrenChanged(it, Int.MAX_VALUE, null) }
    }

    /** The episode to continue with once the playing one ends, looked up early as the network may be gone by then. */
    private var nextEpisode: Pair<MediaId.Episode, Deferred<MediaId.Episode?>>? = null

    private fun prefetchNextEpisode(playing: MediaId.Episode?) {
        nextEpisode = playing?.let { id ->
            id to scope.async(Dispatchers.Default) {
                // Its details too, so it starts from the cache when the network is gone
                findNextEpisode(id)?.also { next -> catching { graph.data.repository.item(next.itemId) } }
            }
        }
    }

    /** The first unfinished episode after [current] in the list it was started from, or in "New episodes". */
    private suspend fun findNextEpisode(current: MediaId.Episode): MediaId.Episode? {
        playlist.get()?.takeIf { current in it }?.let { return it.next(current, ::isFinished) }
        return catching { withContext(Dispatchers.Default) { tree.nextEpisode(current) } }.getOrNull()
    }

    /** The closest unfinished episode before [current], skipping the ones just played to the end. */
    private suspend fun findPreviousEpisode(current: MediaId.Episode): MediaId.Episode? {
        playlist.get()?.takeIf { current in it }?.let { return it.previous(current, ::isFinished) }
        return catching { withContext(Dispatchers.Default) { tree.previousEpisode(current) } }.getOrNull()
    }

    private fun isFinished(id: MediaId.Episode) = graph.data.repository.isFinished(id.itemId, id.episodeId)

    private fun playNextEpisode(finished: MediaId.Episode) {
        val prefetched = nextEpisode?.takeIf { it.first == finished }?.second
        playEpisode(finished) { prefetched?.await() ?: findNextEpisode(finished) }
    }

    private fun playPreviousEpisode(current: MediaId.Episode) {
        playEpisode(current) { findPreviousEpisode(current) }
    }

    private fun playEpisode(current: MediaId.Episode, find: suspend () -> MediaId.Episode?) {
        player.advancing = true
        scope.launch {
            try {
                val next = find()
                if (next == null) {
                    Log.i(TAG, "No episode to continue with from $current")
                    return@launch
                }
                Log.i(TAG, "Continuing with $next")
                val open = graph.sessions.open(next)
                player.setMediaItem(graph.sessions.mediaItem(open), open.startPositionMs)
                player.prepare()
                player.play()
            } catch (e: IOException) {
                Log.w(TAG, "Switching episodes from $current failed", e)
                session.sendError(SessionError(SessionError.ERROR_IO, getString(R.string.error_offline)))
            } finally {
                player.advancing = false
            }
        }
    }

    /** The next chapter, episodes without one continue with the next episode like a playlist would. */
    private fun nextTrack() {
        val id = MediaId.parse(player.currentMediaItem?.mediaId.orEmpty())
        if (id is MediaId.Episode && !player.hasNextChapter()) playNextEpisode(id) else player.nextChapter()
    }

    /**
     * The previous chapter, episodes without one restart like a CD player, or go back to the previous episode. An
     * episode that just ended doesn't restart, previous then goes to the one before it.
     */
    private fun previousTrack() {
        val id = MediaId.parse(player.currentMediaItem?.mediaId.orEmpty())
        when {
            id !is MediaId.Episode || player.hasPreviousChapter() -> player.previousChapter()
            player.playbackState != Player.STATE_ENDED && player.currentPosition > RESTART_EPISODE_MS -> player.seekTo(0)
            else -> playPreviousEpisode(id)
        }
    }

    private fun playsEpisodeWithoutChapters(): Boolean {
        val open = graph.sessions[player.currentMediaItem?.mediaId] ?: return false
        return open.id is MediaId.Episode && open.chapters.size < 2
    }

    /** Elapsed realtime of the last bookmark, the car button shows it as set for a moment. */
    private var bookmarkedAt = 0L

    private fun addBookmark() {
        val open = graph.sessions[player.currentMediaItem?.mediaId] ?: return
        if (open.id !is MediaId.Book) return
        val positionMs = player.currentPosition
        val chapter = open.chapters.getOrNull(open.chapterAt(positionMs))?.title?.takeIf { it.isNotBlank() }
        val title = chapter ?: open.session.displayTitle ?: getString(R.string.command_bookmark)
        scope.launch {
            try {
                graph.data.repository.addBookmark(open.id.itemId, (positionMs / 1000).toDouble(), title)
                bookmarkedAt = SystemClock.elapsedRealtime()
                session.setMediaButtonPreferences(mediaButtons())
                delay(BOOKMARK_FEEDBACK_MS)
                session.setMediaButtonPreferences(mediaButtons())
            } catch (e: IOException) {
                Log.w(TAG, "Adding a bookmark failed", e)
                session.sendError(SessionError(SessionError.ERROR_IO, getString(R.string.error_bookmark)))
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        sync.release()
        session.release()
        player.release()
        sleepTimer.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun launchIntent(): PendingIntent? {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
            ?: packageManager.getLeanbackLaunchIntentForPackage(packageName) // the TV app has no other launcher entry
            ?: return null
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun mediaButtons(): List<CommandButton> {
        val playback = settings.playback.value
        val sleeping = sleepTimer.endsAt.value != null
        // Android Auto shows three of the overflow buttons, the others go into a menu: chapters and speed first
        return listOf(
            CommandButton.Builder(skipBackIcon(playback.skipBackSeconds))
                .setPlayerCommand(Player.COMMAND_SEEK_BACK)
                .setDisplayName("-${playback.skipBackSeconds}s")
                .setSlots(CommandButton.SLOT_BACK)
                .build(),
            CommandButton.Builder(skipForwardIcon(playback.skipForwardSeconds))
                .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
                .setDisplayName("+${playback.skipForwardSeconds}s")
                .setSlots(CommandButton.SLOT_FORWARD)
                .build(),
            CommandButton.Builder(CommandButton.ICON_PREVIOUS)
                .setSessionCommand(PlayerCommands.PREVIOUS_CHAPTER)
                .setDisplayName(getString(if (playsEpisodeWithoutChapters()) R.string.command_previous_episode else R.string.command_previous_chapter))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(CommandButton.ICON_NEXT)
                .setSessionCommand(PlayerCommands.NEXT_CHAPTER)
                .setDisplayName(getString(if (playsEpisodeWithoutChapters()) R.string.command_next_episode else R.string.command_next_chapter))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(speedIcon(playback.speed))
                .setSessionCommand(PlayerCommands.CYCLE_SPEED)
                .setDisplayName("${getString(R.string.command_speed)} ${formatSpeed(playback.speed)}")
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
            CommandButton.Builder(CommandButton.ICON_UNDEFINED)
                .setCustomIconResId(if (sleeping) R.drawable.ic_sleep else R.drawable.ic_sleep_off)
                .setSessionCommand(PlayerCommands.CYCLE_SLEEP)
                .setDisplayName(sleepLabel())
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build(),
        ) + listOfNotNull(bookmarkButton())
    }

    private fun bookmarkButton(): CommandButton? {
        if (MediaId.parse(player.currentMediaItem?.mediaId.orEmpty()) !is MediaId.Book) return null
        val justSet = SystemClock.elapsedRealtime() - bookmarkedAt < BOOKMARK_FEEDBACK_MS
        return CommandButton.Builder(if (justSet) CommandButton.ICON_BOOKMARK_FILLED else CommandButton.ICON_BOOKMARK_UNFILLED)
            .setSessionCommand(PlayerCommands.ADD_BOOKMARK)
            .setDisplayName(getString(R.string.command_bookmark))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
    }

    private fun sleepLabel(): String {
        val remaining = sleepTimer.remainingMs ?: return getString(R.string.command_sleep)
        val minutes = (remaining + 59_999) / 60_000
        return "${getString(R.string.command_sleep)} ${minutes}min"
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        /** The last query and its results per browser, Android Auto asks for them right after the search. */
        private val searchResults = ConcurrentHashMap<String, Pair<String, List<MediaItem>>>()

        @Volatile
        private var maxRootTabs = BrowseTree.DEFAULT_ROOT_TABS

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(PlayerCommands.CYCLE_SPEED)
                .add(PlayerCommands.CYCLE_SLEEP)
                .add(PlayerCommands.SET_SLEEP)
                .add(PlayerCommands.ADD_BOOKMARK)
                .add(PlayerCommands.NEXT_CHAPTER)
                .add(PlayerCommands.PREVIOUS_CHAPTER)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands)
                .setMediaButtonPreferences(mediaButtons())
                .build()
        }

        override fun onSubscribe(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            // The default implementation asks onGetItem, which only knows playable items
            val id = MediaId.parse(parentId)
            if (id == null || id is MediaId.Playable) return Futures.immediateFuture(LibraryResult.ofError(SessionError.ERROR_BAD_VALUE))
            subscriptions += parentId
            if (browser.controllerVersion != MediaSession.ControllerInfo.LEGACY_CONTROLLER_VERSION) {
                session.notifyChildrenChanged(browser, parentId, Int.MAX_VALUE, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onUnsubscribe(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
        ): ListenableFuture<LibraryResult<Void>> {
            subscriptions -= parentId
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            params?.extras?.getInt(MediaConstants.EXTRAS_KEY_ROOT_CHILDREN_LIMIT, 0)?.takeIf { it > 0 }?.let { maxRootTabs = it }
            val extras = Bundle().apply {
                putBoolean(SEARCH_SUPPORTED, true)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            }
            val rootParams = LibraryParams.Builder().setExtras(extras).build()
            return Futures.immediateFuture(LibraryResult.ofItem(tree.root(), rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future(Dispatchers.Default) {
            val id = MediaId.parse(parentId) ?: return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            if (graph.data.accounts.account.value == null) return@future notLoggedIn()
            try {
                val children = tree.children(id, maxRootTabs, shortTabs = browser.packageName != packageName)
                LibraryResult.ofItemList(children.page(page, pageSize), params)
            } catch (e: IOException) {
                Log.w(TAG, "Loading $parentId failed", e)
                LibraryResult.ofError(SessionError(SessionError.ERROR_IO, getString(R.string.error_offline)))
            }
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future(Dispatchers.Default) {
            val item = MediaId.parse(mediaId)?.let { catching { tree.item(it) }.getOrNull() }
            if (item == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE) else LibraryResult.ofItem(item, null)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future(Dispatchers.Default) {
            val results = catching { tree.search(query) }.getOrDefault(emptyList())
            searchResults[browser.packageName] = query to results
            session.notifySearchResultChanged(browser, query, results.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future(Dispatchers.Default) {
            val results = searchResults[browser.packageName]?.takeIf { it.first == query }?.second ?: catching { tree.search(query) }.getOrDefault(emptyList())
            LibraryResult.ofItemList(results.page(page, pageSize), params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> = scope.future {
            listOfNotNull(resolve(mediaItems.firstOrNull())?.first)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val requested = mediaItems.getOrNull(startIndex.coerceAtLeast(0)) ?: mediaItems.firstOrNull()
            val (item, resumeAt) = resolve(requested) ?: throw IllegalArgumentException("Nothing to play")
            val position = if (startPositionMs != C.TIME_UNSET && startPositionMs > 0) startPositionMs else resumeAt
            MediaSession.MediaItemsWithStartPosition(listOf(item), 0, position)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val id = resumeId() ?: throw IllegalStateException("Nothing played yet")
            if (!isForPlayback) {
                // Only metadata for the system UI, don't open a listening session yet
                val item = withContext(Dispatchers.Default) { tree.item(id) } ?: throw IllegalStateException("Unknown item")
                return@future MediaSession.MediaItemsWithStartPosition(listOf(item), 0, graph.lastPlayed.positionMs)
            }
            val (item, resumeAt) = resolve(MediaItem.Builder().setMediaId(id.asString()).build()) ?: throw IllegalStateException()
            MediaSession.MediaItemsWithStartPosition(listOf(item), 0, resumeAt)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                PlayerCommands.CYCLE_SPEED.customAction -> settings.update { playback ->
                    val next = PlayerCommands.SPEEDS.firstOrNull { it > playback.speed + 0.01f } ?: PlayerCommands.SPEEDS.first()
                    playback.copy(speed = next)
                }

                PlayerCommands.CYCLE_SLEEP.customAction -> {
                    val preferred = settings.playback.value.sleepTimerMinutes
                    sleepTimer.cycle((listOf(preferred) + PlayerCommands.SLEEP_PRESETS_MINUTES.filter { it > preferred }).distinct())
                }

                PlayerCommands.ADD_BOOKMARK.customAction -> addBookmark()
                PlayerCommands.NEXT_CHAPTER.customAction -> nextTrack()
                PlayerCommands.PREVIOUS_CHAPTER.customAction -> previousTrack()

                PlayerCommands.SET_SLEEP.customAction -> {
                    val minutes = args.getInt(PlayerCommands.ARG_MINUTES, 0)
                    if (minutes > 0) sleepTimer.start(minutes) else sleepTimer.cancel()
                }

                else -> return super.onCustomCommand(session, controller, customCommand, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        /** The title played last, or the episode after it when that one was played to the end. */
        private suspend fun resumeId(): MediaId.Playable? {
            val lastPlayed = graph.lastPlayed
            val id = lastPlayed.mediaId ?: return null
            if (id !is MediaId.Episode || !settings.playback.value.autoplayNextEpisode) return id
            if (!lastPlayed.finished && !graph.sessions.isPlayedToEnd(id)) return id
            // Not the ended episode again, also when the list it was started from has nothing left
            return findNextEpisode(id)
                ?: catching { withContext(Dispatchers.Default) { tree.nextEpisode(id) } }.getOrNull()
                ?: id
        }

        /** Follows the list an episode was started from, and keeps following it when it is played again. */
        private suspend fun updatePlaylist(played: MediaId.Playable, list: MediaId?) {
            val current = playlist.get()
            playlist.save(
                when {
                    played !is MediaId.Episode -> null
                    list != null -> withContext(Dispatchers.Default) { tree.playlist(list) }?.takeIf { played in it }
                    current != null && played in current -> current
                    else -> null
                },
            )
        }

        /** Opens a listening session for a browse item or a voice search ("play <query>"). */
        private suspend fun resolve(requested: MediaItem?): Pair<MediaItem, Long>? {
            requested ?: return null
            val id = MediaId.parse(requested.mediaId) as? MediaId.Playable
                ?: requested.requestMetadata.searchQuery?.let { query ->
                    withContext(Dispatchers.Default) { tree.playableFor(query) }
                }
                ?: graph.lastPlayed.mediaId
                ?: return null
            return try {
                val open = graph.sessions.open(id)
                tree.onPlay(id)
                updatePlaylist(id, MediaId.parseList(requested.mediaId))
                graph.sessions.mediaItem(open) to open.startPositionMs
            } catch (e: IOException) {
                Log.w(TAG, "Opening $id failed", e)
                session.sendError(SessionError(SessionError.ERROR_IO, getString(R.string.error_offline)))
                null
            }
        }

        private fun <T : Any> notLoggedIn(): LibraryResult<T> {
            val extras = Bundle().apply {
                putString(MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_LABEL_COMPAT, getString(R.string.error_open_app))
                launchIntent()?.let { putParcelable(MediaConstants.EXTRAS_KEY_ERROR_RESOLUTION_ACTION_INTENT_COMPAT, it) }
            }
            return LibraryResult.ofError<T>(
                SessionError(SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED, getString(R.string.error_not_logged_in), extras),
            )
        }
    }

    private companion object {
        const val TAG = "PlaybackService"
        const val SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"
        const val BOOKMARK_FEEDBACK_MS = 3_000L
        const val CORRECTION_WINDOW_MS = 15_000L
        const val RESTART_EPISODE_MS = 3_000L

        fun <T> List<T>.page(page: Int, pageSize: Int): ImmutableList<T> {
            if (pageSize <= 0 || pageSize == Int.MAX_VALUE) return ImmutableList.copyOf(this)
            val from = page * pageSize
            if (from >= size) return ImmutableList.of()
            return ImmutableList.copyOf(subList(from, minOf(size, from + pageSize)))
        }

        fun formatSpeed(speed: Float) = if (speed % 1f == 0f) "${speed.toInt()}x" else "${speed}x"

        fun speedIcon(speed: Float) = when {
            speed < 0.9f -> CommandButton.ICON_PLAYBACK_SPEED_0_8
            speed < 1.1f -> CommandButton.ICON_PLAYBACK_SPEED_1_0
            speed < 1.35f -> CommandButton.ICON_PLAYBACK_SPEED_1_2
            speed < 1.65f -> CommandButton.ICON_PLAYBACK_SPEED_1_5
            speed < 1.9f -> CommandButton.ICON_PLAYBACK_SPEED_1_8
            else -> CommandButton.ICON_PLAYBACK_SPEED_2_0
        }

        fun skipBackIcon(seconds: Int) = when (seconds) {
            5 -> CommandButton.ICON_SKIP_BACK_5
            10 -> CommandButton.ICON_SKIP_BACK_10
            15 -> CommandButton.ICON_SKIP_BACK_15
            30 -> CommandButton.ICON_SKIP_BACK_30
            else -> CommandButton.ICON_SKIP_BACK
        }

        fun skipForwardIcon(seconds: Int) = when (seconds) {
            5 -> CommandButton.ICON_SKIP_FORWARD_5
            10 -> CommandButton.ICON_SKIP_FORWARD_10
            15 -> CommandButton.ICON_SKIP_FORWARD_15
            30 -> CommandButton.ICON_SKIP_FORWARD_30
            else -> CommandButton.ICON_SKIP_FORWARD
        }
    }
}

