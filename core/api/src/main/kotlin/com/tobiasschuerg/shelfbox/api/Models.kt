package com.tobiasschuerg.shelfbox.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonTransformingSerializer
import okhttp3.HttpUrl

@Serializable
data class ServerStatus(
    val app: String? = null,
    val serverVersion: String? = null,
    val isInit: Boolean = true,
    val authMethods: List<String> = emptyList(),
)

/** A server that answered, and the url it is really at. */
data class FoundServer(val url: HttpUrl, val status: ServerStatus)

/** Where to send the browser for an OpenID login, and the server session cookies that go with it. */
data class OpenIdStart(val authorizationUrl: String, val cookies: String)

@Serializable
data class LoginRequest(val username: String, val password: String)

@Serializable
data class LoginResponse(
    val user: User,
    val userDefaultLibraryId: String? = null,
)

@Serializable
data class User(
    val id: String,
    val username: String,
    val type: String? = null,
    /** Legacy, non-expiring token. Servers before 2.26 only send this one. */
    val token: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val mediaProgress: List<MediaProgress> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
)

@Serializable
data class Bookmark(
    val libraryItemId: String,
    /** Seconds. */
    val time: Double,
    val title: String = "",
    val createdAt: Long = 0,
)

@Serializable
data class MediaProgress(
    val id: String? = null,
    val libraryItemId: String,
    val episodeId: String? = null,
    val duration: Double = 0.0,
    val progress: Double = 0.0,
    val currentTime: Double = 0.0,
    val isFinished: Boolean = false,
    val hideFromContinueListening: Boolean = false,
    val lastUpdate: Long = 0,
    val finishedAt: Long? = null,
)

@Serializable
data class LibrariesResponse(val libraries: List<Library>)

@Serializable
data class Library(
    val id: String,
    val name: String,
    val mediaType: String,
    val displayOrder: Int = 0,
) {
    val isPodcast: Boolean get() = mediaType == "podcast"
}

@Serializable
data class LibraryItem(
    val id: String,
    val libraryId: String? = null,
    val mediaType: String = "book",
    val media: Media,
    val addedAt: Long = 0,
    val updatedAt: Long = 0,
    val recentEpisode: PodcastEpisode? = null,
    val userMediaProgress: MediaProgress? = null,
    val progressLastUpdate: Long? = null,
) {
    val isPodcast: Boolean get() = mediaType == "podcast"
}

@Serializable
data class Media(
    val id: String? = null,
    val metadata: MediaMetadata = MediaMetadata(),
    val coverPath: String? = null,
    val duration: Double = 0.0,
    val numTracks: Int? = null,
    val numChapters: Int? = null,
    val numEpisodes: Int? = null,
    val chapters: List<Chapter> = emptyList(),
    val tracks: List<AudioTrack> = emptyList(),
    val episodes: List<PodcastEpisode> = emptyList(),
)

@Serializable
data class MediaMetadata(
    val title: String? = null,
    val subtitle: String? = null,
    /** Books. */
    val authorName: String? = null,
    /** Podcasts. */
    val author: String? = null,
    val narratorName: String? = null,
    val seriesName: String? = null,
    /** A list on expanded items, a single object when the item list is filtered by series. */
    @Serializable(with = SeriesListSerializer::class)
    val series: List<SeriesSequence> = emptyList(),
    val description: String? = null,
    val publishedYear: String? = null,
    /** Podcasts: "serial" when the episodes are meant to be heard in order, otherwise "episodic". */
    val type: String? = null,
) {
    val displayAuthor: String? get() = authorName?.takeIf { it.isNotBlank() } ?: author?.takeIf { it.isNotBlank() }
    val isSerial: Boolean get() = type == "serial"
}

@Serializable
data class SeriesSequence(val id: String, val name: String? = null, val sequence: String? = null)

internal object SeriesListSerializer :
    JsonTransformingSerializer<List<SeriesSequence>>(ListSerializer(SeriesSequence.serializer())) {
    override fun transformDeserialize(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonArray(listOf(element))
        is JsonNull -> JsonArray(emptyList())
        else -> element
    }
}

@Serializable
data class Chapter(
    val id: Int = 0,
    val start: Double,
    val end: Double,
    val title: String = "",
)

@Serializable
data class AudioTrack(
    val index: Int = 0,
    val startOffset: Double = 0.0,
    val duration: Double = 0.0,
    val title: String? = null,
    val contentUrl: String,
    val mimeType: String? = null,
)

@Serializable
data class PodcastEpisode(
    val id: String,
    val libraryItemId: String? = null,
    val title: String = "",
    val subtitle: String? = null,
    val description: String? = null,
    val season: String? = null,
    val episode: String? = null,
    val publishedAt: Long? = null,
    val addedAt: Long? = null,
    val duration: Double = 0.0,
    val size: Long? = null,
    val chapters: List<Chapter> = emptyList(),
    val audioTrack: AudioTrack? = null,
    /** Only set on the recent-episodes endpoint. */
    val podcast: PodcastRef? = null,
    val libraryId: String? = null,
)

@Serializable
data class PodcastRef(
    val id: String? = null,
    val libraryItemId: String? = null,
    val metadata: MediaMetadata = MediaMetadata(),
    val coverPath: String? = null,
)

@Serializable
data class RecentEpisodesResponse(val episodes: List<PodcastEpisode> = emptyList())

@Serializable
data class ItemsInProgressResponse(val libraryItems: List<LibraryItem> = emptyList())

@Serializable
data class Paged<T>(
    val results: List<T> = emptyList(),
    val total: Int = 0,
    val limit: Int = 0,
    val page: Int = 0,
)

@Serializable
data class Series(
    val id: String,
    val name: String,
    val books: List<LibraryItem> = emptyList(),
)

@Serializable
data class Author(
    val id: String,
    val name: String,
    val numBooks: Int? = null,
)

@Serializable
data class AuthorsResponse(val authors: List<Author> = emptyList())

@Serializable
data class Collection(
    val id: String,
    val name: String,
    val books: List<LibraryItem> = emptyList(),
)

@Serializable
data class SearchResponse(
    val book: List<SearchItem> = emptyList(),
    val podcast: List<SearchItem> = emptyList(),
    val series: List<SearchSeries> = emptyList(),
    val authors: List<Author> = emptyList(),
)

@Serializable
data class SearchItem(val libraryItem: LibraryItem)

@Serializable
data class SearchSeries(val series: Series, val books: List<LibraryItem> = emptyList())

@Serializable
data class DeviceInfo(
    val deviceId: String,
    val clientName: String,
    val clientVersion: String,
    val manufacturer: String,
    val model: String,
    val sdkVersion: Int,
)

@Serializable
data class PlayRequest(
    val deviceInfo: DeviceInfo,
    val supportedMimeTypes: List<String>,
    val forceDirectPlay: Boolean = true,
    val forceTranscode: Boolean = false,
    val mediaPlayer: String = "exoplayer",
)

@Serializable
data class PlaybackSession(
    val id: String,
    val libraryItemId: String,
    val episodeId: String? = null,
    val libraryId: String? = null,
    val mediaType: String = "book",
    val displayTitle: String? = null,
    val displayAuthor: String? = null,
    val coverPath: String? = null,
    val duration: Double = 0.0,
    val currentTime: Double = 0.0,
    val chapters: List<Chapter> = emptyList(),
    val audioTracks: List<AudioTrack> = emptyList(),
)

@Serializable
data class BookmarkRequest(val time: Double, val title: String)

@Serializable
data class SyncRequest(
    val currentTime: Double,
    val timeListened: Double,
    val duration: Double,
)

@Serializable
data class ProgressUpdate(
    val currentTime: Double,
    val duration: Double,
    val progress: Double,
    val isFinished: Boolean,
)
