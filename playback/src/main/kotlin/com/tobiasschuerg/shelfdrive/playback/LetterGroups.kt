package com.tobiasschuerg.shelfdrive.playback

import java.text.Normalizer

/** Splits long lists into alphabetical ranges, because scrolling hundreds of entries is no fun in a car. */
object LetterGroups {

    fun initial(title: String?): Char {
        val first = title?.trim()?.firstOrNull() ?: return '#'
        val base = Normalizer.normalize(first.toString(), Normalizer.Form.NFD).first().uppercaseChar()
        return if (base in 'A'..'Z') base else '#'
    }

    fun inRange(title: String?, from: Char, to: Char): Boolean = initial(title) in from..to

    /** Packs consecutive initials into ranges of at most [maxPerGroup] titles, a single initial may exceed it. */
    fun ranges(titles: List<String?>, maxPerGroup: Int): List<Pair<Char, Char>> {
        val counts = titles.groupingBy { initial(it) }.eachCount().toSortedMap()
        val ranges = mutableListOf<Pair<Char, Char>>()
        var start: Char? = null
        var end = '#'
        var size = 0
        for ((letter, count) in counts) {
            if (start != null && size + count > maxPerGroup) {
                ranges += start to end
                start = null
                size = 0
            }
            if (start == null) start = letter
            end = letter
            size += count
        }
        if (start != null) ranges += start to end
        return ranges
    }
}
