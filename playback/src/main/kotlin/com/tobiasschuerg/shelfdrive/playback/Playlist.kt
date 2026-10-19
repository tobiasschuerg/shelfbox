package com.tobiasschuerg.shelfdrive.playback

import android.content.Context
import androidx.core.content.edit

/**
 * The episodes of the list playback was started from, as they were listed then. Finished episodes drop out of
 * lists like "Continue", so the order is kept here to find the neighbours of an episode that just ended.
 */
data class Playlist(val source: MediaId, val episodes: List<MediaId.Episode>) {

    operator fun contains(episode: MediaId.Episode) = episode in episodes

    /** The first episode after [current] that isn't finished yet. */
    fun next(current: MediaId.Episode, isFinished: (MediaId.Episode) -> Boolean): MediaId.Episode? {
        val index = episodes.indexOf(current)
        if (index < 0) return null
        return episodes.drop(index + 1).firstOrNull { !isFinished(it) }
    }

    /** The closest episode before [current] that isn't finished yet. */
    fun previous(current: MediaId.Episode, isFinished: (MediaId.Episode) -> Boolean): MediaId.Episode? {
        val index = episodes.indexOf(current)
        if (index < 0) return null
        return episodes.take(index).lastOrNull { !isFinished(it) }
    }
}

/** The playlist of the title played last, so it continues the same way after the car reconnects. */
class LastPlaylist(context: Context) {
    private val prefs = context.getSharedPreferences("last_playlist", Context.MODE_PRIVATE)

    @Volatile
    private var current: Playlist? = load()

    fun get(): Playlist? = current

    fun save(playlist: Playlist?) {
        if (playlist == current) return
        current = playlist
        prefs.edit {
            if (playlist == null) {
                clear()
            } else {
                putString("source", playlist.source.asString())
                putString("episodes", playlist.episodes.joinToString("\n") { it.asString() })
            }
        }
    }

    private fun load(): Playlist? {
        val source = prefs.getString("source", null)?.let(MediaId::parse) ?: return null
        val episodes = prefs.getString("episodes", null)?.lines()?.mapNotNull { MediaId.parse(it) as? MediaId.Episode }.orEmpty()
        return Playlist(source, episodes).takeIf { episodes.isNotEmpty() }
    }
}
