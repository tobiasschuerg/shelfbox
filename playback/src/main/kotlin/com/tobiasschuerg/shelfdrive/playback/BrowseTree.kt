package com.tobiasschuerg.shelfdrive.playback

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.session.MediaConstants
import com.tobiasschuerg.shelfdrive.api.Library
import com.tobiasschuerg.shelfdrive.api.LibraryItem
import com.tobiasschuerg.shelfdrive.api.PlaybackSession
import com.tobiasschuerg.shelfdrive.data.DataGraph
import com.tobiasschuerg.shelfdrive.data.EpisodeEntry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** The tree Android Auto (and the phone UI) browses. */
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

    suspend fun children(id: MediaId, maxRootTabs: Int = DEFAULT_ROOT_TABS): List<MediaItem> {
        downloads.awaitStates()
        return loadChildren(id, maxRootTabs)
    }

    private suspend fun loadChildren(id: MediaId, maxRootTabs: Int): List<MediaItem> = when (id) {
        MediaId.Root -> rootTabs(maxRootTabs)
        MediaId.ContinueListening -> {
            repo.refreshProgress()
            repo.continueListening().also(::prefetch).map { items.inProgress(it, repo::progressOf) }
        }

        MediaId.NewEpisodes -> repo.newEpisodes(hideFinished).map { episode(it, showShowTitle = true) }
        MediaId.Libraries -> repo.libraries().map(::libraryFolder)
        MediaId.Downloads -> downloads.completed().map { download(it.session, it.title, it.author) }
        is MediaId.Library -> libraryChildren(id.libraryId)
        is MediaId.Group -> titled(id.parent).filter { (title, _) -> LetterGroups.inRange(title, id.from, id.to) }.map { it.second }
        is MediaId.LibraryShows, is MediaId.LibrarySeries, is MediaId.LibraryAuthors, is MediaId.LibraryTitles ->
            grouped(id, titled(id))

        is MediaId.LibraryCollections -> repo.collections(id.libraryId).map { collection ->
            items.folder(
                MediaId.Collection(id.libraryId, collection.id),
                collection.name,
                subtitle = context.getString(R.string.browse_books_count, collection.books.size),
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
                runCatching { repo.search(library.id, query) }.getOrNull()?.let { result ->
                    result.book.map { book(it.libraryItem) } +
                        result.podcast.map { showFolder(it.libraryItem) } +
                        result.series.map { seriesFolder(library.id, it.series.id, it.series.name, it.books) }
                }.orEmpty()
            }
        }.awaitAll().flatten()
    }

    /** What to play for a voice request like "play <query>": the best matching book, or the newest open episode of a show. */
    suspend fun playableFor(query: String): MediaId.Playable? {
        if (query.isBlank()) return null
        val results = coroutineScope {
            repo.libraries().map { library -> async { runCatching { repo.search(library.id, query) }.getOrNull() } }.awaitAll()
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

    /** Loads the details of the titles most likely played next, so playback can start without waiting for the server. */
    private fun prefetch(items: List<LibraryItem>) {
        items.take(PREFETCH).forEach { item ->
            data.scope.launch { runCatching { repo.item(item.id) } }
        }
    }

    /** The next older unfinished episode in "New episodes" after [finished], or the newest one. */
    suspend fun nextEpisode(finished: MediaId.Episode): MediaId.Episode? {
        // The server leaves finished episodes out of the recent ones, so find the position by date
        val finishedEpisode = runCatching { repo.item(finished.itemId) }.getOrNull()
            ?.media?.episodes?.firstOrNull { it.id == finished.episodeId }
        val finishedDate = finishedEpisode?.let { it.publishedAt ?: it.addedAt }
        val candidates = repo.newEpisodes(hideFinished = true)
            .filterNot { it.itemId == finished.itemId && it.episode.id == finished.episodeId }
        val next = finishedDate?.let { date -> candidates.firstOrNull { (it.episode.publishedAt ?: it.episode.addedAt ?: 0) < date } }
            ?: candidates.firstOrNull()
        return next?.let { MediaId.Episode(it.itemId, it.episode.id) }
    }

    private suspend fun rootTabs(max: Int): List<MediaItem> {
        val libraries = runCatching { repo.libraries() }.getOrDefault(emptyList())
        val tabs = buildList {
            add(items.folder(MediaId.ContinueListening, context.getString(R.string.browse_continue)))
            if (libraries.any { it.isPodcast }) {
                add(items.folder(MediaId.NewEpisodes, context.getString(R.string.browse_new_episodes)))
            }
            when (libraries.size) {
                0 -> Unit
                1 -> add(libraryFolder(libraries.single()))
                else -> add(items.folder(MediaId.Libraries, context.getString(R.string.browse_libraries)))
            }
            add(items.folder(MediaId.Downloads, context.getString(R.string.browse_downloads)))
        }
        return tabs.take(max.coerceAtLeast(1))
    }

    private fun libraryFolder(library: Library): MediaItem = items.folder(
        MediaId.Library(library.id),
        library.name,
        childStyle = if (library.isPodcast) GRID else LIST,
    )

    private suspend fun libraryChildren(libraryId: String): List<MediaItem> {
        val library = repo.libraries().firstOrNull { it.id == libraryId } ?: return emptyList()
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
                subtitle = author.numBooks?.let { context.getString(R.string.browse_books_count, it) },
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
        subtitle = context.getString(R.string.browse_books_count, books.size),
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
