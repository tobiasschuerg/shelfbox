package com.tobiasschuerg.shelfdrive.data

import com.tobiasschuerg.shelfdrive.api.AbsApi
import com.tobiasschuerg.shelfdrive.api.Author
import com.tobiasschuerg.shelfdrive.api.Bookmark
import com.tobiasschuerg.shelfdrive.api.Collection
import com.tobiasschuerg.shelfdrive.api.Library
import com.tobiasschuerg.shelfdrive.api.LibraryItem
import com.tobiasschuerg.shelfdrive.api.MediaProgress
import com.tobiasschuerg.shelfdrive.api.PodcastEpisode
import com.tobiasschuerg.shelfdrive.api.ProgressUpdate
import com.tobiasschuerg.shelfdrive.api.SearchResponse
import com.tobiasschuerg.shelfdrive.api.Series
import com.tobiasschuerg.shelfdrive.data.db.CacheEntry
import com.tobiasschuerg.shelfdrive.data.db.PendingProgress
import com.tobiasschuerg.shelfdrive.data.db.ShelfDatabase
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import java.io.IOException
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
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val json get() = api.json
    private val _progress = MutableStateFlow<Map<ProgressKey, MediaProgress>>(emptyMap())

    /** Progress of every item the user has started, kept up to date while playing. */
    val progress: StateFlow<Map<ProgressKey, MediaProgress>> = _progress.asStateFlow()

    private val _bookmarks = MutableStateFlow<List<Bookmark>>(emptyList())

    /** Bookmarks of all books, refreshed together with the progress. */
    val bookmarks: StateFlow<List<Bookmark>> = _bookmarks.asStateFlow()

    suspend fun libraries(maxAge: Duration = 1.hours): List<Library> = cached("libraries", maxAge) { api.libraries() }

    suspend fun continueListening(): List<LibraryItem> = cached("in-progress", VOLATILE) { api.itemsInProgress() }

    /** Latest episodes over all podcast libraries, newest first. */
    suspend fun newEpisodes(hideFinished: Boolean, limit: Int = 50): List<EpisodeEntry> = coroutineScope {
        refreshProgress()
        val podcastLibraries = libraries().filter { it.isPodcast }
        podcastLibraries.map { library ->
            async {
                cached("recent-episodes:${library.id}", VOLATILE) { api.recentEpisodes(library.id, RECENT_EPISODES) }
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

    suspend fun item(itemId: String, maxAge: Duration = 10.minutes): LibraryItem = cached("item:$itemId", maxAge) { api.item(itemId) }

    /** Episodes of a show, newest first. */
    suspend fun episodes(itemId: String, hideFinished: Boolean): List<EpisodeEntry> {
        refreshProgress()
        val item = item(itemId, maxAge = 5.minutes)
        return item.media.episodes
            .sortedByDescending { it.publishedAt ?: it.addedAt ?: 0 }
            .filter { !hideFinished || !isFinished(itemId, it.id) }
            .map { EpisodeEntry(itemId, item.libraryId, it, item.media.metadata.title, item.media.metadata.displayAuthor) }
    }

    suspend fun search(libraryId: String, query: String): SearchResponse = api.search(libraryId, query)

    suspend fun refreshProgress(maxAge: Duration = 30.seconds) {
        val me = runCatching { cached("me", maxAge) { api.me().copy(token = null, accessToken = null, refreshToken = null) } }.getOrNull() ?: return
        _bookmarks.value = me.bookmarks
        val list = me.mediaProgress
        val pending = db.pendingProgress().all()
        _progress.value = buildMap {
            list.forEach { put(ProgressKey(it.libraryItemId, it.episodeId), it) }
            // Local progress that didn't reach the server yet wins over what the server knows
            pending.forEach { local ->
                val key = ProgressKey(local.itemId, local.episodeId.ifEmpty { null })
                val remote = get(key)
                if (remote == null || remote.lastUpdate < local.updatedAt) put(key, local.toMediaProgress())
            }
        }
    }

    fun progressOf(itemId: String, episodeId: String?): MediaProgress? = _progress.value[ProgressKey(itemId, episodeId)]

    fun isFinished(itemId: String, episodeId: String?) = progressOf(itemId, episodeId)?.isFinished == true

    /** Remembers progress locally, the playback session syncs it to the server. */
    fun updateLocalProgress(itemId: String, episodeId: String?, currentTime: Double, duration: Double, isFinished: Boolean) {
        val key = ProgressKey(itemId, episodeId)
        _progress.update { map ->
            val now = clock()
            val finishedAt = if (isFinished) map[key]?.finishedAt?.takeIf { map[key]?.isFinished == true } ?: now else null
            map + (key to MediaProgress(
                libraryItemId = itemId,
                episodeId = episodeId,
                duration = duration,
                progress = if (duration > 0) currentTime / duration else 0.0,
                currentTime = currentTime,
                isFinished = isFinished,
                lastUpdate = now,
                finishedAt = finishedAt,
            ))
        }
    }

    /** Stores progress to be sent by [flushPendingProgress], used while the server can't be reached. */
    suspend fun queueProgress(itemId: String, episodeId: String?, currentTime: Double, duration: Double, isFinished: Boolean) {
        updateLocalProgress(itemId, episodeId, currentTime, duration, isFinished)
        db.pendingProgress().put(PendingProgress(itemId, episodeId.orEmpty(), currentTime, duration, isFinished, clock()))
    }

    /** Last progress for an item that hasn't reached the server yet. */
    suspend fun pendingProgress(itemId: String, episodeId: String?): PendingProgress? = db.pendingProgress().get(itemId, episodeId.orEmpty())

    /** @return true if nothing is left to send */
    suspend fun flushPendingProgress(): Boolean {
        for (pending in db.pendingProgress().all()) {
            val update = ProgressUpdate(
                currentTime = pending.currentTime,
                duration = pending.duration,
                progress = if (pending.duration > 0) pending.currentTime / pending.duration else 0.0,
                isFinished = pending.isFinished,
            )
            try {
                api.updateProgress(pending.itemId, pending.episodeId.ifEmpty { null }, update)
            } catch (_: IOException) {
                return false
            }
            db.pendingProgress().delete(pending.itemId, pending.episodeId, pending.updatedAt)
        }
        return true
    }

    suspend fun markFinished(itemId: String, episodeId: String?, finished: Boolean) {
        val duration = progressOf(itemId, episodeId)?.duration ?: 0.0
        val currentTime = if (finished) duration else 0.0
        try {
            api.setFinished(itemId, episodeId, finished)
            updateLocalProgress(itemId, episodeId, currentTime, duration, finished)
        } catch (_: IOException) {
            queueProgress(itemId, episodeId, currentTime, duration, finished)
        }
    }

    suspend fun addBookmark(itemId: String, time: Double, title: String) {
        val bookmark = api.addBookmark(itemId, time, title)
        _bookmarks.update { list -> list.filterNot { it.libraryItemId == itemId && it.time == bookmark.time } + bookmark }
    }

    suspend fun deleteBookmark(bookmark: Bookmark) {
        api.deleteBookmark(bookmark.libraryItemId, bookmark.time)
        _bookmarks.update { list -> list - bookmark }
    }

    suspend fun expireCache() = db.cache().expireAll()

    suspend fun clear() {
        db.cache().clear()
        db.pendingProgress().clear()
        _progress.value = emptyMap()
        _bookmarks.value = emptyList()
    }

    private suspend inline fun <reified T> cached(key: String, maxAge: Duration, crossinline fetch: suspend () -> T): T {
        val cached = db.cache().get(key)
        if (cached != null && clock() - cached.fetchedAt < maxAge.inWholeMilliseconds) {
            runCatching { return json.decodeFromString<T>(cached.json) }
        }
        return try {
            val fresh = withTimeout(NETWORK_TIMEOUT) { fetch() }
            db.cache().put(CacheEntry(key, json.encodeToString(fresh), clock()))
            fresh
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            if (cached == null) throw e
            json.decodeFromString<T>(cached.json)
        }
    }

    private fun PendingProgress.toMediaProgress() = MediaProgress(
        libraryItemId = itemId,
        episodeId = episodeId.ifEmpty { null },
        duration = duration,
        progress = if (duration > 0) currentTime / duration else 0.0,
        currentTime = currentTime,
        isFinished = isFinished,
        lastUpdate = updatedAt,
        finishedAt = if (isFinished) updatedAt else null,
    )

    private companion object {
        /** Lists that change while listening, always asked for unless offline. */
        val VOLATILE = Duration.ZERO

        /** Fetched per library, enough to still fill the list after hiding finished ones. */
        const val RECENT_EPISODES = 50
        val NETWORK_TIMEOUT = 8.seconds
    }
}
