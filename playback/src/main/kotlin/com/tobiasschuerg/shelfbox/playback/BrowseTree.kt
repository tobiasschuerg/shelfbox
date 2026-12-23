package com.tobiasschuerg.shelfbox.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.tobiasschuerg.shelfbox.api.Library
import com.tobiasschuerg.shelfbox.api.LibraryItem
import com.tobiasschuerg.shelfbox.api.PlaybackSession
import com.tobiasschuerg.shelfbox.api.catching
import com.tobiasschuerg.shelfbox.data.DataGraph
import com.tobiasschuerg.shelfbox.data.EpisodeEntry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** The tree Android Auto (and the phone UI) browses. */
@OptIn(UnstableApi::class)
class BrowseTree(
    private val context: Context,
    private val data: DataGraph,
    private val downloads: Downloads,
) {

    val items = MediaItems(
        context,
        isDownloaded = { downloads.state(it) == DownloadState.Completed },
        speed = { data.settings.playback.value.speed },
    )

    private val repo get() = data.repository
    private val hideFinished get() = data.settings.playback.value.hideFinishedEpisodes

    fun root(): MediaItem = items.folder(MediaId.Root, context.getString(R.string.browse_libraries))

    /** With [shortTabs] the root tabs get titles that fit on a car display, which cuts them off after about nine letters. */
    suspend fun children(id: MediaId, maxRootTabs: Int = DEFAULT_ROOT_TABS, shortTabs: Boolean = false): List<MediaItem> {
        downloads.awaitStates()
        val children = if (id == MediaId.Root) rootTabs(maxRootTabs, shortTabs) else loadChildren(id)
        children.forEach { child ->
            if (child.mediaMetadata.isBrowsable == true) {
                folderTitles[child.mediaId] = child.mediaMetadata.title.toString() to child.mediaMetadata.artworkUri?.toString()
            } else if (isInsideLibrary(id)) {
                parentFolders[child.mediaId] = id
            }
        }
        if (!isPlaylist(id)) return children
        // Episodes carry the list they are in, so playback continues along it
        return children.map { child ->
            val episode = MediaId.parse(child.mediaId) as? MediaId.Episode ?: return@map child
            child.buildUpon().setMediaId(episode.listedIn(id)).build()
        }
    }

    /** The episodes of [list] in their order, to continue along it. Null for lists that aren't one. */
    suspend fun playlist(list: MediaId): Playlist? {
        if (!isPlaylist(list)) return null
        val episodes = catching { loadChildren(list) }.getOrNull()
            ?.mapNotNull { MediaId.parse(it.mediaId) as? MediaId.Episode }
        return episodes?.takeIf { it.isNotEmpty() }?.let { Playlist(list, it) }
    }

    private fun isPlaylist(id: MediaId) =
        id == MediaId.ContinueListening || id == MediaId.NewEpisodes || id == MediaId.Downloads || id is MediaId.Show

    /**
     * Remembers the library folder [played] was started from, offered as "last opened" shortcut. Browsing alone
     * doesn't count, going back up through the parents would otherwise replace it.
     */
    suspend fun onPlay(played: MediaId.Playable) {
        val folder = parentFolders[played.asString()] ?: return
        if (lastFolder.get()?.first == folder) return
        // Android Auto may show the parent list from its own cache, then the title has to be looked up
        val (title, artwork) = folderTitles[folder.asString()] ?: (catching { titleOf(folder) }.getOrNull() to null)
        if (title == null) return
        lastFolder.save(folder, title, artwork)
        _lastFolderChanged.tryEmit(Unit)
    }

    private suspend fun loadChildren(id: MediaId): List<MediaItem> = when (id) {
        MediaId.Root -> rootTabs(DEFAULT_ROOT_TABS, short = false)
        MediaId.ContinueListening -> {
            repo.refreshProgress()
            repo.continueListening().also(::prefetch).map { items.inProgress(it, repo::progressOf) }
        }

        MediaId.NewEpisodes -> repo.newEpisodes(hideFinished).map { episode(it, showShowTitle = true) }
        MediaId.Libraries -> listOfNotNull(lastFolderShortcut()) + repo.libraries().map(::libraryFolder)
        MediaId.Downloads -> downloads.completed().map { download(it.session, it.title, it.author) }
        is MediaId.Library -> libraryChildren(id.libraryId)
        is MediaId.Group -> titled(id.parent).filter { (title, _) -> LetterGroups.inRange(title, id.from, id.to) }.map { it.second }
        is MediaId.LibraryShows, is MediaId.LibrarySeries, is MediaId.LibraryAuthors, is MediaId.LibraryTitles ->
            grouped(id, titled(id))

        is MediaId.LibraryCollections -> repo.collections(id.libraryId).map { collection ->
            items.folder(
                MediaId.Collection(id.libraryId, collection.id),
                collection.name,
                subtitle = booksCount(collection.books.size),
                artworkItemId = collection.books.firstOrNull()?.id,
            )
        }

        is MediaId.LibraryRecentlyAdded -> repo.recentlyAdded(id.libraryId).map(::book)
        is MediaId.Series -> repo.seriesBooks(id.libraryId, id.seriesId).map(::book)
        is MediaId.Author -> repo.authorBooks(id.libraryId, id.authorId).map(::book)
        is MediaId.Collection -> repo.collections(id.libraryId).firstOrNull { it.id == id.collectionId }?.books.orEmpty().map(::book)
        is MediaId.Show -> repo.episodes(id.itemId, hideFinished).map { episode(it, showShowTitle = false) }
        is MediaId.Playable -> emptyList()
    }

    suspend fun item(id: MediaId): MediaItem? = when (id) {
        is MediaId.Book -> book(repo.item(id.itemId))
        is MediaId.Episode -> {
            val item = repo.item(id.itemId)
            item.media.episodes.firstOrNull { it.id == id.episodeId }?.let { episode ->
                episode(EpisodeEntry(item.id, item.libraryId, episode, item.media.metadata.title, item.media.metadata.displayAuthor), true)
            }
        }

        MediaId.Root -> root()
        else -> null
    }

    /** Books and shows over all libraries matching [query]. */
    suspend fun search(query: String): List<MediaItem> = coroutineScope {
        repo.libraries().map { library ->
            async {
                catching { repo.search(library.id, query) }.getOrNull()?.let { result ->
                    result.book.map { book(it.libraryItem) } +
                        result.podcast.map { showFolder(it.libraryItem) } +
                        result.series.map { seriesFolder(library.id, it.series.id, it.series.name, it.books) }
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }

    /** What to play for a voice request like "play <query>": the best matching book, or the first open episode of a show. */
    suspend fun playableFor(query: String): MediaId.Playable? {
        if (query.isBlank()) return null
        val results = coroutineScope {
            repo.libraries().map { library -> async { catching { repo.search(library.id, query) }.getOrNull() } }.awaitAll()
        }.filterNotNull()
        results.firstNotNullOfOrNull { it.book.firstOrNull() }?.let { return MediaId.Book(it.libraryItem.id) }
        results.firstNotNullOfOrNull { it.series.firstOrNull() }?.let { series ->
            val next = series.books.firstOrNull { !repo.isFinished(it.id, null) } ?: series.books.firstOrNull()
            if (next != null) return MediaId.Book(next.id)
        }
        val show = results.firstNotNullOfOrNull { it.podcast.firstOrNull() }?.libraryItem ?: return null
        val episode = repo.episodes(show.id, hideFinished = true).firstOrNull() ?: repo.episodes(show.id, hideFinished = false).firstOrNull()
        return episode?.let { MediaId.Episode(show.id, it.episode.id) }
    }

    /** Titles and artwork of folders handed out, to label the "last opened" shortcut. */
    private val folderTitles = ConcurrentHashMap<String, Pair<String, String?>>()

    /** The library folder each playable title was last listed in. */
    private val parentFolders = ConcurrentHashMap<String, MediaId>()

    private val lastFolder = LastFolder(context)
    private val _lastFolderChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The "last opened" shortcut points somewhere else now, lists showing it should reload. */
    val lastFolderChanged: SharedFlow<Unit> = _lastFolderChanged.asSharedFlow()

    fun clearHistory() {
        lastFolder.clear()
        folderTitles.clear()
        parentFolders.clear()
    }

    private fun booksCount(count: Int) = context.resources.getQuantityString(R.plurals.browse_books_count, count, count)

    private suspend fun titleOf(id: MediaId): String? = when (id) {
        is MediaId.LibraryShows -> context.getString(R.string.browse_shows)
        is MediaId.LibrarySeries -> context.getString(R.string.browse_series)
        is MediaId.LibraryAuthors -> context.getString(R.string.browse_authors)
        is MediaId.LibraryCollections -> context.getString(R.string.browse_collections)
        is MediaId.LibraryTitles -> context.getString(R.string.browse_titles)
        is MediaId.LibraryRecentlyAdded -> context.getString(R.string.browse_recently_added)
        is MediaId.Series -> repo.series(id.libraryId).firstOrNull { it.id == id.seriesId }?.name
        is MediaId.Author -> repo.authors(id.libraryId).firstOrNull { it.id == id.authorId }?.name
        is MediaId.Collection -> repo.collections(id.libraryId).firstOrNull { it.id == id.collectionId }?.name
        is MediaId.Show -> repo.item(id.itemId).media.metadata.title
        is MediaId.Group -> titleOf(id.parent)?.let { "$it ${id.from}–${id.to}" }
        else -> null
    }

    private fun libraryIdOf(id: MediaId): String? = when (id) {
        is MediaId.LibraryShows -> id.libraryId
        is MediaId.LibrarySeries -> id.libraryId
        is MediaId.LibraryAuthors -> id.libraryId
        is MediaId.LibraryCollections -> id.libraryId
        is MediaId.LibraryTitles -> id.libraryId
        is MediaId.LibraryRecentlyAdded -> id.libraryId
        is MediaId.Series -> id.libraryId
        is MediaId.Author -> id.libraryId
        is MediaId.Collection -> id.libraryId
        is MediaId.Library -> id.libraryId
        is MediaId.Group -> libraryIdOf(id.parent)
        else -> null // shows only know their item
    }

    /** Folders below the library level, worth jumping back into. */
    private fun isInsideLibrary(id: MediaId): Boolean = when (id) {
        MediaId.Root, MediaId.ContinueListening, MediaId.NewEpisodes, MediaId.Libraries, MediaId.Downloads -> false
        is MediaId.Library, is MediaId.Playable -> false
        is MediaId.Group -> isInsideLibrary(id.parent) || id.parent is MediaId.Library
        else -> true
    }

    /** Jumps back to the folder something was played from last, Android Auto always starts browsing at the top. */
    private suspend fun lastFolderShortcut(): MediaItem? {
        val (id, title, artwork) = lastFolder.get() ?: return null
        val libraries = repo.libraries()
        val library = libraryIdOf(id)?.let { libraryId -> libraries.firstOrNull { it.id == libraryId } }?.takeIf { libraries.size > 1 }
        return items.folder(
            id,
            title,
            subtitle = listOfNotNull(context.getString(R.string.browse_last_opened), library?.name).joinToString(" · "),
            artworkUri = artwork,
            childStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
        )
    }

    /** Loads the details of the titles most likely played next, so playback can start without waiting for the server. */
    private fun prefetch(items: List<LibraryItem>) {
        items.take(PREFETCH).forEach { item ->
            data.scope.launch { catching { repo.item(item.id) } }
        }
    }

    /** The closest newer unfinished episode in "New episodes" before [current]. */
    suspend fun previousEpisode(current: MediaId.Episode): MediaId.Episode? {
        val episodes = repo.newEpisodes(hideFinished = false)
        val index = episodes.indexOfFirst { it.itemId == current.itemId && it.episode.id == current.episodeId }
        if (index < 0) return null
        return episodes.take(index).lastOrNull { !repo.isFinished(it.itemId, it.episode.id) }
            ?.let { MediaId.Episode(it.itemId, it.episode.id) }
    }

    /** The next older unfinished episode in "New episodes" after [finished], or the newest one. */
    suspend fun nextEpisode(finished: MediaId.Episode): MediaId.Episode? {
        // The server leaves finished episodes out of the recent ones, so find the position by date
        val finishedEpisode = catching { repo.item(finished.itemId) }.getOrNull()
            ?.media?.episodes?.firstOrNull { it.id == finished.episodeId }
        val finishedDate = finishedEpisode?.let { it.publishedAt ?: it.addedAt }
        val candidates = repo.newEpisodes(hideFinished = true)
            .filterNot { it.itemId == finished.itemId && it.episode.id == finished.episodeId }
        val next = finishedDate?.let { date -> candidates.firstOrNull { (it.episode.publishedAt ?: it.episode.addedAt ?: 0) < date } }
            ?: candidates.firstOrNull()
        return next?.let { MediaId.Episode(it.itemId, it.episode.id) }
    }

    private suspend fun rootTabs(max: Int, short: Boolean): List<MediaItem> {
        val libraries = catching { repo.libraries() }.getOrDefault(emptyList())
        val tabs = buildList {
            val continueTitle = if (short) {
                context.getString(R.string.tab_continue)
            } else {
                val inProgress = catching { repo.continueListening().size }.getOrDefault(0)
                withCount(R.string.browse_continue, inProgress.takeIf { it > 1 })
            }
            add(items.folder(MediaId.ContinueListening, continueTitle))
            if (libraries.any { it.isPodcast }) {
                val newTitle = if (short) {
                    context.getString(R.string.tab_new_episodes)
                } else {
                    // Episodes not started yet, the ones in progress are counted in "Continue"
                    val unplayed = catching {
                        repo.newEpisodes(hideFinished = true).count { (repo.progressOf(it.itemId, it.episode.id)?.currentTime ?: 0.0) <= 0.0 }
                    }.getOrDefault(0)
                    withCount(R.string.browse_new_episodes, unplayed.takeIf { it > 0 })
                }
                add(items.folder(MediaId.NewEpisodes, newTitle))
            }
            when (libraries.size) {
                0 -> Unit
                1 -> add(libraryFolder(libraries.single()))
                else -> add(items.folder(MediaId.Libraries, context.getString(if (short) R.string.tab_libraries else R.string.browse_libraries)))
            }
            add(items.folder(MediaId.Downloads, context.getString(if (short) R.string.tab_downloads else R.string.browse_downloads)))
        }
        return tabs.take(max.coerceAtLeast(1))
    }

    private fun withCount(title: Int, count: Int?) = context.getString(title) + (count?.let { " ($it)" } ?: "")

    private fun libraryFolder(library: Library): MediaItem = items.folder(
        MediaId.Library(library.id),
        library.name,
        childStyle = if (library.isPodcast) GRID else LIST,
    )

    private suspend fun libraryChildren(libraryId: String): List<MediaItem> {
        val libraries = repo.libraries()
        val library = libraries.firstOrNull { it.id == libraryId } ?: return emptyList()
        // With a single library its folder is the tab itself, so the shortcut goes here
        if (libraries.size == 1) return listOfNotNull(lastFolderShortcut()) + libraryChildrenOf(library)
        return libraryChildrenOf(library)
    }

    private suspend fun libraryChildrenOf(library: Library): List<MediaItem> {
        val libraryId = library.id
        if (library.isPodcast) return grouped(MediaId.LibraryShows(libraryId), titled(MediaId.LibraryShows(libraryId)))
        return listOf(
            items.folder(MediaId.LibraryRecentlyAdded(libraryId), context.getString(R.string.browse_recently_added), childStyle = GRID),
            items.folder(MediaId.LibrarySeries(libraryId), context.getString(R.string.browse_series), childStyle = GRID),
            items.folder(MediaId.LibraryAuthors(libraryId), context.getString(R.string.browse_authors)),
            items.folder(MediaId.LibraryCollections(libraryId), context.getString(R.string.browse_collections), childStyle = GRID),
            items.folder(MediaId.LibraryTitles(libraryId), context.getString(R.string.browse_titles), childStyle = GRID),
        )
    }

    /** Children of the long lists, each with the title used for alphabetical grouping. */
    private suspend fun titled(id: MediaId): List<Pair<String?, MediaItem>> = when (id) {
        is MediaId.LibraryShows -> repo.items(id.libraryId).map { it.media.metadata.title to showFolder(it) }
        is MediaId.LibraryTitles -> repo.items(id.libraryId).map { it.media.metadata.title to book(it) }
        is MediaId.LibrarySeries -> repo.series(id.libraryId).map { series ->
            series.name to seriesFolder(id.libraryId, series.id, series.name, series.books)
        }

        is MediaId.LibraryAuthors -> repo.authors(id.libraryId).sortedBy { it.name.lowercase() }.map { author ->
            author.name to items.folder(
                MediaId.Author(id.libraryId, author.id),
                author.name,
                subtitle = author.numBooks?.let { booksCount(it) },
                childStyle = GRID,
                mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
            )
        }

        else -> emptyList()
    }

    private fun grouped(parent: MediaId, entries: List<Pair<String?, MediaItem>>): List<MediaItem> {
        if (entries.size <= GROUP_THRESHOLD) return entries.map { it.second }
        return LetterGroups.ranges(entries.map { it.first }, GROUP_SIZE).map { (from, to) ->
            val title = if (from == to) from.toString() else context.getString(R.string.browse_group, from.toString(), to.toString())
            items.folder(MediaId.Group(parent, from, to), title, childStyle = GRID)
        }
    }

    private fun showFolder(item: LibraryItem) = items.folder(
        MediaId.Show(item.id),
        item.media.metadata.title.orEmpty(),
        subtitle = item.media.metadata.displayAuthor,
        artworkItemId = item.id,
        mediaType = MediaMetadata.MEDIA_TYPE_PODCAST,
    )

    private fun seriesFolder(libraryId: String, seriesId: String, name: String, books: List<LibraryItem>) = items.folder(
        MediaId.Series(libraryId, seriesId),
        name,
        subtitle = booksCount(books.size),
        artworkItemId = books.firstOrNull()?.id,
        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_AUDIO_BOOKS,
    )

    private fun book(item: LibraryItem) = items.book(item, repo.progressOf(item.id, null))

    private fun episode(entry: EpisodeEntry, showShowTitle: Boolean) =
        items.episode(entry, repo.progressOf(entry.itemId, entry.episode.id), showShowTitle)

    private fun download(session: PlaybackSession, title: String, author: String?): MediaItem {
        val id = MediaId.playable(session.libraryItemId, session.episodeId)
        val progress = repo.progressOf(session.libraryItemId, session.episodeId)
        return items.downloaded(id, title, author, session.duration, progress)
    }

    companion object {
        const val DEFAULT_ROOT_TABS = 4
        private const val PREFETCH = 5
        private const val GROUP_THRESHOLD = 60
        private const val GROUP_SIZE = 40
        private const val GRID = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM
        private const val LIST = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM
    }
}
