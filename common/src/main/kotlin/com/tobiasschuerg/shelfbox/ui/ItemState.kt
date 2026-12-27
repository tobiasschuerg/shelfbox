package com.tobiasschuerg.shelfbox.ui

import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants

/** How far a title in a list was played. */
class ItemState(val isCurrent: Boolean, val finished: Boolean, val progress: Float?) {
    companion object {
        @OptIn(UnstableApi::class)
        fun of(item: MediaItem, isCurrent: Boolean, liveProgress: Float?): ItemState {
            val extras = item.mediaMetadata.extras
            val status = extras?.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS, -1)
            val saved = extras?.getDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE, 0.0)?.toFloat()
                ?.takeIf { status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED }
            return ItemState(
                isCurrent = isCurrent,
                finished = status == MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_FULLY_PLAYED,
                progress = (liveProgress ?: saved)?.coerceIn(0f, 1f),
            )
        }
    }
}
