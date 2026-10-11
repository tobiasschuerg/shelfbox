package com.tobiasschuerg.shelfdrive.playback

/**
 * Ids of the nodes in the browse tree. They travel through Android Auto and back, so everything needed to load
 * a node is encoded in the id itself.
 */
sealed interface MediaId {

    data object Root : MediaId
    data object ContinueListening : MediaId
    data object NewEpisodes : MediaId
    data object Libraries : MediaId
    data object Downloads : MediaId

    data class Library(val libraryId: String) : MediaId
    data class LibraryShows(val libraryId: String) : MediaId
    data class LibrarySeries(val libraryId: String) : MediaId
    data class LibraryAuthors(val libraryId: String) : MediaId
    data class LibraryCollections(val libraryId: String) : MediaId
    data class LibraryTitles(val libraryId: String) : MediaId
    data class LibraryRecentlyAdded(val libraryId: String) : MediaId
    data class Series(val libraryId: String, val seriesId: String) : MediaId
    data class Author(val libraryId: String, val authorId: String) : MediaId
    data class Collection(val libraryId: String, val collectionId: String) : MediaId
    data class Show(val itemId: String) : MediaId

    /** A slice of a long list, by first letter of the title, e.g. "A-F". */
    data class Group(val parent: MediaId, val from: Char, val to: Char) : MediaId

    sealed interface Playable : MediaId {
        val itemId: String
        val episodeId: String?
    }

    data class Book(override val itemId: String) : Playable {
        override val episodeId: String? get() = null
    }

    data class Episode(override val itemId: String, override val episodeId: String) : Playable

    companion object {
        fun playable(itemId: String, episodeId: String?): Playable = if (episodeId == null) Book(itemId) else Episode(itemId, episodeId)

        fun parse(value: String): MediaId? {
            if ('@' in value) {
                val parent = parse(value.substringBefore('@')) ?: return null
                val range = value.substringAfter('@')
                if (range.length != 3 || range[1] != '-') return null
                return Group(parent, range[0], range[2])
            }
            val parts = value.split('/')
            return when (parts.size) {
                1 -> when (parts[0]) {
                    "root" -> Root
                    "continue" -> ContinueListening
                    "new" -> NewEpisodes
                    "libraries" -> Libraries
                    "downloads" -> Downloads
                    else -> null
                }

                2 -> when (parts[0]) {
                    "lib" -> Library(parts[1])
                    "show" -> Show(parts[1])
                    "book" -> Book(parts[1])
                    else -> null
                }

                3 -> when (parts[0]) {
                    "lib" -> when (parts[2]) {
                        "shows" -> LibraryShows(parts[1])
                        "series" -> LibrarySeries(parts[1])
                        "authors" -> LibraryAuthors(parts[1])
                        "collections" -> LibraryCollections(parts[1])
                        "titles" -> LibraryTitles(parts[1])
                        "added" -> LibraryRecentlyAdded(parts[1])
                        else -> null
                    }

                    "series" -> Series(parts[1], parts[2])
                    "author" -> Author(parts[1], parts[2])
                    "collection" -> Collection(parts[1], parts[2])
                    "episode" -> Episode(parts[1], parts[2])
                    else -> null
                }

                else -> null
            }
        }
    }
}

fun MediaId.asString(): String = when (this) {
    MediaId.Root -> "root"
    MediaId.ContinueListening -> "continue"
    MediaId.NewEpisodes -> "new"
    MediaId.Libraries -> "libraries"
    MediaId.Downloads -> "downloads"
    is MediaId.Library -> "lib/$libraryId"
    is MediaId.LibraryShows -> "lib/$libraryId/shows"
    is MediaId.LibrarySeries -> "lib/$libraryId/series"
    is MediaId.LibraryAuthors -> "lib/$libraryId/authors"
    is MediaId.LibraryCollections -> "lib/$libraryId/collections"
    is MediaId.LibraryTitles -> "lib/$libraryId/titles"
    is MediaId.LibraryRecentlyAdded -> "lib/$libraryId/added"
    is MediaId.Series -> "series/$libraryId/$seriesId"
    is MediaId.Author -> "author/$libraryId/$authorId"
    is MediaId.Collection -> "collection/$libraryId/$collectionId"
    is MediaId.Show -> "show/$itemId"
    is MediaId.Group -> "${parent.asString()}@$from-$to"
    is MediaId.Book -> "book/$itemId"
    is MediaId.Episode -> "episode/$itemId/$episodeId"
}
