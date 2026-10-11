package com.tobiasschuerg.shelfdrive.playback

import android.os.SystemClock
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Pauses playback after a while, fading out over the last seconds. */
class SleepTimer(
    private val player: Player,
    private val scope: CoroutineScope,
) {

    private var job: Job? = null
    private val _endsAt = MutableStateFlow<Long?>(null)

    /** [SystemClock.elapsedRealtime] at which playback pauses, null when off. */
    val endsAt: StateFlow<Long?> = _endsAt.asStateFlow()

    val remainingMs: Long? get() = _endsAt.value?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(0) }

    fun start(minutes: Int) {
        cancel()
        val endsAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        _endsAt.value = endsAt
        job = scope.launch {
            delay((endsAt - SystemClock.elapsedRealtime() - FADE_MS).coerceAtLeast(0))
            val volume = player.volume
            val steps = 20
            try {
                repeat(steps) { step ->
                    player.volume = volume * (steps - step - 1) / steps
                    delay(FADE_MS / steps)
                }
                player.pause()
                _endsAt.value = null
            } finally {
                player.volume = volume
            }
        }
    }

    /** Off, then the presets, then off again: one button in the car is enough to set it. */
    fun cycle(presetsMinutes: List<Int>) {
        val remaining = remainingMs
        val next = if (remaining == null) presetsMinutes.first() else presetsMinutes.firstOrNull { it * 60_000L > remaining + 60_000L }
        if (next == null) cancel() else start(next)
    }

    fun cancel() {
        job?.cancel()
        job = null
        _endsAt.value = null
    }

    private companion object {
        const val FADE_MS = 10_000L
    }
}
