package com.tobiasschuerg.shelfbox.data

import android.util.LruCache
import com.tobiasschuerg.shelfbox.api.AbsApi
import com.tobiasschuerg.shelfbox.api.AbsHttpException
import com.tobiasschuerg.shelfbox.api.Author
import com.tobiasschuerg.shelfbox.api.Bookmark
import com.tobiasschuerg.shelfbox.api.Collection
import com.tobiasschuerg.shelfbox.api.Library
import com.tobiasschuerg.shelfbox.api.LibraryItem
import com.tobiasschuerg.shelfbox.api.MediaProgress
import com.tobiasschuerg.shelfbox.api.PodcastEpisode
import com.tobiasschuerg.shelfbox.api.ProgressUpdate
import com.tobiasschuerg.shelfbox.api.SearchResponse
import com.tobiasschuerg.shelfbox.api.Series
import com.tobiasschuerg.shelfbox.api.User
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.data.db.CacheEntry
import com.tobiasschuerg.shelfbox.data.db.PendingProgress
import com.tobiasschuerg.shelfbox.data.db.ShelfDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class ProgressKey(val itemId: String, val episodeId: String?)

/** A podcast episode together with the show it belongs to. */
data class EpisodeEntry(
    val itemId: String,
    val libraryId: String?,
    val episode: PodcastEpisode,
    val showTitle: String?,
    val showAuthor: String?,
)

/**
 * Server data with a JSON response cache in front of it.
 *
 * A fresh enough cache entry is returned without asking the server. Otherwise the server is asked, and if it
 * can't be reached in time the stale entry is used, so browsing keeps working in a tunnel.
 */
class Repository(
    private val api: AbsApi,
    private val db: ShelfDatabase,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val refreshing: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val memory = LruCache<String, Cached>(MEMORY_ENTRIES)
    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** Cache keys whose background refresh brought new data, so lists showing them should reload. */
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    private val json get() = api.json
    private val _progress = MutableStateFlow<Map<ProgressKey, MediaProgress>>(emptyMap())

    /** Progress of every item the user has started, kept up to date while playing. */
    val progress: StateFlow<Map<ProgressKey, MediaProgress>> = _progress.asStateFlow()

    /** What changed here since the server was asked last, its cached answer doesn't know about that. */
    private val localChanges = ConcurrentHashMap<ProgressKey, LocalChange>()

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())

    /** Bookmarks of all books, refreshed together with the progress. */
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()

    suspend fun libraries(maxAge: Duration = 1.hours): List<Library> = cached("libraries", maxAge) { api.libraries() }

    suspend fun continueListening(): List<LibraryItem> = cached(CONTINUE_KEY, VOLATILE) { api.itemsInProgress() }

    /**
     * Latest episodes over all podcast libraries, newest first.
     *
     * @param wait ask the server first instead of using a cached, outdated list
     */
    suspend fun newEpisodes(hideFinished: Boolean, limit: Int = 50, wait: Boolean = false): List<EpisodeEntry> = coroutineScope {
        refreshProgress()
        val podcastLibraries = libraries().filter { it.isPodcast }
        podcastLibraries.map { library ->
            async {
                cached("recent-episodes:${library.id}", VOLATILE, wait) { api.recentEpisodes(library.id, RECENT_EPISODES) }
            }
        }.awaitAll().flatten()
            .sortedByDescending { it.publishedAt ?: it.addedAt ?: 0 }
            .filter { !hideFinished || !isFinished(it.libraryItemId.orEmpty(), it.id) }
            .take(limit)
            .map { episode ->
                EpisodeEntry(
                    itemId = episode.libraryItemId.orEmpty(),
                    libraryId = episode.libraryId,
                    episode = episode,
                    showTitle = episode.podcast?.metadata?.title,
                    showAuthor = episode.podcast?.metadata?.displayAuthor,
                )
            }
    }

    suspend fun items(libraryId: String, filter: String? = null, sort: String = "media.metadata.title"): List<LibraryItem> {
        val key = "items:$libraryId:$sort:${filter.orEmpty()}"
        return cached(key, 1.hours) { api.libraryItems(libraryId, sort = sort, filter = filter).results }
    }

    suspend fun recentlyAdded(libraryId: String): List<LibraryItem> = cached("added:$libraryId", 10.minutes) {
        api.libraryItems(libraryId, sort = "addedAt", desc = true, limit = 50).results
    }

    suspend fun series(libraryId: String): List<Series> = cached("series:$libraryId", 1.hours) { api.series(libraryId) }

    suspend fun seriesBooks(libraryId: String, seriesId: String): List<LibraryItem> {
        val books = items(libraryId, AbsApi.seriesFilter(seriesId))
        return books.sortedWith(
            compareBy<LibraryItem> { item ->
                item.media.metadata.series.firstOrNull { it.id == seriesId }?.sequence?.toDoubleOrNull() ?: Double.MAX_VALUE
            }.thenBy { it.media.metadata.title },
        )
    }

    suspend fun authors(libraryId: String): List<Author> = cached("authors:$libraryId", 1.hours) { api.authors(libraryId) }

    suspend fun authorBooks(libraryId: String, authorId: String): List<LibraryItem> = items(libraryId, AbsApi.authorFilter(authorId))

    suspend fun collections(libraryId: String): List<Collection> =
        cached("collections:$libraryId", 1.hours) { api.collections(libraryId) }

    /** @param wait ask the server first instead of using cached, outdated details */
    suspend fun item(itemId: String, maxAge: Duration = 10.minutes, wait: Boolean = false): LibraryItem =
        cached("item:$itemId", maxAge, wait) { api.item(itemId).withoutDescriptions() }

    /** The item as cached, however old, without asking the server. */
    suspend fun cachedItem(itemId: String): LibraryItem? {
        val key = "item:$itemId"
        memory.get(key)?.let { return it.value as LibraryItem }
        return db.cache().get(key)?.let { runCatching { json.decodeFromString<LibraryItem>(it.json) }.getOrNull() }
    }

    /** Episodes of a show, newest first, or oldest first for serial shows meant to be heard in order. */
    suspend fun episodes(itemId: String, hideFinished: Boolean): List<EpisodeEntry> {
        refreshProgress()
        val item = item(itemId, maxAge = 5.minutes)
        val byDate = compareBy<PodcastEpisode> { it.publishedAt ?: it.addedAt ?: 0 }
        return item.media.episodes
            .sortedWith(if (item.media.metadata.isSerial) byDate else byDate.reversed())
            .filter { !hideFinished || !isFinished(itemId, it.id) }
            .map { EpisodeEntry(itemId, item.libraryId, it, item.media.metadata.title, item.media.metadata.displayAuthor) }
    }

    suspend fun search(libraryId: String, query: String): SearchResponse = api.search(libraryId, query)

    /** @param wait ask the server first instead of using a cached, outdated state */
    suspend fun refreshProgress(maxAge: Duration = 30.seconds, wait: Boolean = false) {
        val loaded = catching {
            load(ME_KEY, maxAge, wait) { api.me().copy(token = null, accessToken = null, refreshToken = null) }
        }.getOrNull() ?: return
        val me = loaded.value as User
        _bookmarks.value = me.bookmarks
        val pending = db.pendingProgress().all()
        localChanges.values.removeIf { it.at < loaded.fetchedAt }
        _progress.update { mergeProgress(me.mediaProgress, pending, localChanges) }
    }

    fun progressOf(itemId: String, episodeId: String?): MediaProgress? = _progress.value[ProgressKey(itemId, episodeId)]

    fun isFinished(itemId: String, episodeId: String?) = progressOf(itemId, episodeId)?.isFinished == true

    /** Remembers progress locally, the playback session syncs it to the server. */
    fun updateLocalProgress(itemId: String, episodeId: String?, currentTime: Double, duration: Double, isFinished: Boolean) {
        val key = ProgressKey(itemId, episodeId)
        val previous = _progress.value[key]
        if (previous == null || previous.isFinished != isFinished) expire(CONTINUE_KEY)
        val now = clock()
        val updated = MediaProgress(
            // Kept so the server's entry can still be deleted, see resetProgress
            id = previous?.id,
            libraryItemId = itemId,
            episodeId = episodeId,
            duration = duration,
            progress = if (duration > 0) currentTime / duration else 0.0,
            currentTime = currentTime,
            isFinished = isFinished,
            lastUpdate = now,
            finishedAt = if (isFinished) previous?.finishedAt?.takeIf { previous.isFinished } ?: now else null,
        )
        localChanges[key] = LocalChange(now, updated)
        _progress.update { it + (key to updated) }
    }

    /** Stores progress to be sent by [flushPendingProgress], used while the server can't be reached. */
    suspend fun queueProgress(itemId: String, episodeId: String?, currentTime: Double, duration: Double, isFinished: Boolean) {
        updateLocalProgress(itemId, episodeId, currentTime, duration, isFinished)
        db.pendingProgress().put(PendingProgress(itemId, episodeId.orEmpty(), currentTime, duration, isFinished, clock()))
    }

    /** Last progress for an item that hasn't reached the server yet. */
    suspend fun pendingProgress(itemId: String, episodeId: String?): PendingProgress? = db.pendingProgress().get(itemId, episodeId.orEmpty())

    /**
     * Runs [send], which gives the server the current progress of a title. Progress queued before then is outdated
     * once that worked, and is dropped so it neither wins over newer progress nor overwrites it on the server later.
     */
    suspend fun <T> sendingProgress(itemId: String, episodeId: String?, send: suspend () -> T): T {
        val startedAt = clock()
        return send().also { db.pendingProgress().delete(itemId, episodeId.orEmpty(), startedAt) }
    }

    /** @return true if nothing is left to send */
    suspend fun flushPendingProgress(): Boolean {
        val queued = db.pendingProgress().all()
        if (queued.isEmpty()) return true
        val known = try {
            api.me().mediaProgress.associateBy { ProgressKey(it.libraryItemId, it.episodeId) }
        } catch (_: IOException) {
            return false
        }
        for (pending in queued) {
            val remote = known[ProgressKey(pending.itemId, pending.episodeId.ifEmpty { null })]
            if (remote != null && remote.lastUpdate > pending.updatedAt) {
                // Listened on another device since then, don't go back to the old position
                db.pendingProgress().delete(pending.itemId, pending.episodeId, pending.updatedAt)
                continue
            }
            val update = ProgressUpdate(
                currentTime = pending.currentTime,
                duration = pending.duration,
                progress = if (pending.duration > 0) pending.currentTime / pending.duration else 0.0,
                isFinished = pending.isFinished,
            )
            try {
                api.updateProgress(pending.itemId, pending.episodeId.ifEmpty { null }, update)
            } catch (e: IOException) {
                // A title that is gone from the server would block everything queued after it forever
                if ((e as? AbsHttpException)?.code != 404) return false
            }
            db.pendingProgress().delete(pending.itemId, pending.episodeId, pending.updatedAt)
        }
        return true
    }

    suspend fun markFinished(itemId: String, episodeId: String?, finished: Boolean) {
        val duration = progressOf(itemId, episodeId)?.duration ?: 0.0
        val currentTime = if (finished) duration else 0.0
        try {
            sendingProgress(itemId, episodeId) { api.setFinished(itemId, episodeId, finished) }
            updateLocalProgress(itemId, episodeId, currentTime, duration, finished)
        } catch (_: IOException) {
            queueProgress(itemId, episodeId, currentTime, duration, finished)
        }
    }

    /** Forgets the progress of a title, so it is unplayed again and leaves "Continue". */
    suspend fun resetProgress(itemId: String, episodeId: String?) {
        val key = ProgressKey(itemId, episodeId)
        try {
            val progressId = _progress.value[key]?.id
                ?: api.me().mediaProgress.firstOrNull { it.libraryItemId == itemId && it.episodeId == episodeId }?.id
            if (progressId != null) api.deleteProgress(progressId)
        } catch (_: IOException) {
            // Offline, progress back at the start goes out later instead
            queueProgress(itemId, episodeId, 0.0, progressOf(itemId, episodeId)?.duration ?: 0.0, false)
            return
        }
        db.pendingProgress().delete(itemId, episodeId.orEmpty(), Long.MAX_VALUE)
        localChanges[key] = LocalChange(clock(), null)
        _progress.update { it - key }
        expire(CONTINUE_KEY)
        expire(ME_KEY)
    }

    suspend fun addBookmark(itemId: String, time: Double, title: String) {
        val bookmark = api.addBookmark(itemId, time, title)
        _bookmarks.update { list -> list.filterNot { it.libraryItemId == itemId && it.time == bookmark.time } + bookmark }
    }

    suspend fun deleteBookmark(bookmark: Bookmark) {
        api.deleteBookmark(bookmark.libraryItemId, bookmark.time)
        _bookmarks.update { list -> list - bookmark }
    }

    suspend fun expireCache() {
        memory.evictAll()
        db.cache().expireAll()
    }

    private fun expire(key: String) {
        memory.remove(key)
        scope.launch { db.cache().expire(key) }
    }

    suspend fun clear() {
        memory.evictAll()
        db.cache().clear()
        db.pendingProgress().clear()
        localChanges.clear()
        _progress.value = emptyMap()
        _bookmarks.value = emptyList()
    }

    private suspend inline fun <reified T> cached(
        key: String,
        maxAge: Duration,
        wait: Boolean = false,
        crossinline fetch: suspend () -> T,
    ): T = load(key, maxAge, wait, fetch).value as T

    /**
     * Returns the cached value right away when there is one, even an outdated one, and refreshes outdated values in
     * the background. [changes] tells when a refresh brought something new. Only without a cached value, or with
     * [wait], the server is asked first.
     */
    private suspend inline fun <reified T> load(
        key: String,
        maxAge: Duration,
        wait: Boolean,
        crossinline fetch: suspend () -> T,
    ): Cached {
        val cached = memory.get(key) ?: db.cache().get(key)?.let { entry ->
            runCatching { Cached(json.decodeFromString<T>(entry.json), entry.json.hashCode(), entry.fetchedAt) }.getOrNull()
                ?.also { memory.put(key, it) }
        }
        if (cached != null && clock() - cached.fetchedAt < maxAge.inWholeMilliseconds) return cached
        if (cached != null && !wait) {
            if (refreshing.add(key)) {
                scope.launch {
                    try {
                        val updated = fetchAndStore(key, fetch)
                        if (updated.hash != cached.hash) _changes.emit(key)
                    } catch (_: Exception) {
                        // Stays outdated, the next load tries again
                        currentCoroutineContext().ensureActive()
                    } finally {
                        refreshing.remove(key)
                    }
                }
            }
            return cached
        }
        return try {
            fetchAndStore(key, fetch)
        } catch (e: IOException) {
            cached ?: throw e
        }
    }

    private suspend inline fun <reified T> fetchAndStore(key: String, crossinline fetch: suspend () -> T): Cached {
        // The time of the question, anything that changed while waiting may be missing in the answer
        val askedAt = clock()
        val value = try {
            withTimeout(NETWORK_TIMEOUT) { fetch() }
        } catch (e: TimeoutCancellationException) {
            // Callers would take it for their own cancellation and stop silently
            currentCoroutineContext().ensureActive()
            throw IOException("The server took too long to answer", e)
        }
        val text = json.encodeToString(value)
        val entry = Cached(value, text.hashCode(), askedAt)
        memory.put(key, entry)
        db.cache().put(CacheEntry(key, text, entry.fetchedAt))
        return entry
    }

    /** A decoded cache entry, so going back and forth between lists doesn't parse the same JSON again. */
    private class Cached(val value: Any?, val hash: Int, val fetchedAt: Long)

    /** Descriptions are never shown, but make up most of the size of a podcast with hundreds of episodes. */
    private fun LibraryItem.withoutDescriptions() = copy(
        media = media.copy(
            metadata = media.metadata.copy(description = null),
            episodes = media.episodes.map { it.copy(description = null, subtitle = null) },
        ),
    )

    private companion object {
        /** Lists that change while listening, refreshed in the background once they are this old. */
        val VOLATILE = 30.seconds
        const val CONTINUE_KEY = "in-progress"
        const val ME_KEY = "me"
        const val MEMORY_ENTRIES = 40

        /** Fetched per library, enough to still fill the list after hiding finished ones. */
        const val RECENT_EPISODES = 50
        val NETWORK_TIMEOUT = 8.seconds
    }
}
