package com.tobiasschuerg.shelfdrive.playback

import android.os.Bundle
import androidx.media3.session.SessionCommand

/** Custom session commands, used by the car buttons and the phone UI. */
object PlayerCommands {
    /** Steps through [SPEEDS]. */
    val CYCLE_SPEED = SessionCommand("shelfdrive.CYCLE_SPEED", Bundle.EMPTY)

    /** Steps through the sleep timer presets and off. */
    val CYCLE_SLEEP = SessionCommand("shelfdrive.CYCLE_SLEEP", Bundle.EMPTY)

    /** Starts the sleep timer with [ARG_MINUTES], 0 turns it off. */
    val SET_SLEEP = SessionCommand("shelfdrive.SET_SLEEP", Bundle.EMPTY)

    /** Bookmarks the current position of a book. */
    val ADD_BOOKMARK = SessionCommand("shelfdrive.ADD_BOOKMARK", Bundle.EMPTY)

    /** Jumps to the next chapter, next / previous of the player skip seconds since steering wheel buttons send those. */
    val NEXT_CHAPTER = SessionCommand("shelfdrive.NEXT_CHAPTER", Bundle.EMPTY)

    /** Restarts the chapter or jumps to the previous one. */
    val PREVIOUS_CHAPTER = SessionCommand("shelfdrive.PREVIOUS_CHAPTER", Bundle.EMPTY)

    const val ARG_MINUTES = "minutes"

    /** Session extra with the [android.os.SystemClock.elapsedRealtime] the sleep timer ends at, absent when off. */
    const val EXTRA_SLEEP_ENDS_AT = "sleep_ends_at"

    val SPEEDS = listOf(0.8f, 1.0f, 1.2f, 1.5f, 1.8f, 2.0f)
    val SLEEP_PRESETS_MINUTES = listOf(15, 30, 45, 60)
}
