package com.tobiasschuerg.shelfbox.ui

/**
 * Keys for a list with these ids. A folder can be listed twice, as the "last opened" shortcut and in its usual place,
 * and a lazy list crashes on duplicate keys.
 */
fun uniqueKeys(ids: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return ids.map { id ->
        val count = seen.merge(id, 1, Int::plus) ?: 1
        if (count == 1) id else "$id ($count)"
    }
}

fun formatMegabytes(megabytes: Int): String = if (megabytes >= 1000) "${megabytes / 1000.0}".removeSuffix(".0") + " GB" else "$megabytes MB"

fun formatTime(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
