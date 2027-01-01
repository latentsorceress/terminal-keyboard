package org.terminalkeyboard.app

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

/** Words with their frequency (1-255, logarithmic). */
class WordList(source: Sequence<Pair<String, Int>>, private val locale: Locale) {
    private class Entry(val key: String, val word: String, val frequency: Int) {
        val letters = letters(key)
    }

    private val entries = source.map { (word, frequency) -> Entry(word.lowercase(locale), word, frequency) }
        .distinctBy { it.word }.sortedBy { it.key }.toList()

    val size get() = entries.size
    fun word(index: Int) = entries[index].word
    fun frequency(index: Int) = entries[index].frequency

    /** Completions of [typed], or corrections if it isn't the start of any word. */
    fun suggest(typed: String, limit: Int = 3): List<String> {
        val prefix = typed.lowercase(locale)
        if (prefix.isEmpty()) return emptyList()
        var index = entries.binarySearchBy(prefix) { it.key }.let { if (it < 0) -it - 1 else it }
        while (index > 0 && entries[index - 1].key == prefix) index--
        // Only the best few are needed, and short prefixes have thousands of matches
        val best = arrayOfNulls<Entry>(KEPT)
        val scores = IntArray(KEPT) { Int.MIN_VALUE }
        fun add(entry: Entry, score: Int) {
            if (score <= scores[KEPT - 1]) return
            var place = KEPT - 1
            while (place > 0 && scores[place - 1] < score) {
                scores[place] = scores[place - 1]
                best[place] = best[place - 1]
                place--
            }
            scores[place] = score
            best[place] = entry
        }
        while (index < entries.size && entries[index].key.startsWith(prefix)) {
            val entry = entries[index++]
            // The word as typed goes first, e.g. to offer "I" for "i"
            add(entry, entry.frequency + if (entry.key == prefix) 256 else 0)
        }
        val letters = letters(prefix)
        if (scores[0] <= 256 && prefix.length > 2) for (entry in entries) {
            // Comparing the letters first rules out nearly every word
            if (abs(entry.key.length - prefix.length) <= 1 && (entry.letters xor letters).countOneBits() <= 2 &&
                isOneTypoApart(prefix, entry.key)
            ) {
                // A missed, doubled or swapped letter is more likely than a wrong one, and rarely the first
                val wrongLetter = entry.key.length == prefix.length && entry.key.toSet() != prefix.toSet()
                add(
                    entry,
                    entry.frequency - (if (entry.key[0] == prefix[0]) 0 else 60) - (if (wrongLetter) 40 else 0),
                )
            }
        }
        return best.filterNotNull().map { matchCase(it.word, typed) }
            .distinct().filter { it != typed }.take(limit)
    }

    // Side by side in memory, because correcting looks through all of them while someone is typing
    private val letterBits = IntArray(entries.size) { entries[it].letters }

    fun hasStart(prefix: String): Boolean {
        val index = entries.binarySearchBy(prefix) { it.key }
        return index >= 0 || entries.getOrNull(-index - 1)?.key?.startsWith(prefix) == true
    }

    fun contains(key: String) = entries.binarySearchBy(key) { it.key } >= 0

    /** Words that could be [typed] with up to so many [typos], and some that couldn't. */
    fun forEachSimilar(typed: String, typos: Int, action: (key: String, word: String, frequency: Int) -> Unit) {
        val letters = letters(typed)
        for (index in letterBits.indices) {
            if ((letterBits[index] xor letters).countOneBits() > 2 * typos) continue
            val entry = entries[index]
            if (abs(entry.key.length - typed.length) <= typos) action(entry.key, entry.word, entry.frequency)
        }
    }

    /** Capitalizes [word] like [typed]. */
    fun matchCase(word: String, typed: String) = when {
        typed.length > 1 && typed.none { it.isLowerCase() } && typed.any { it.isUpperCase() } -> word.uppercase(locale)
        typed.firstOrNull()?.isUpperCase() == true -> word.replaceFirstChar { it.titlecase(locale) }
        else -> word
    }

    companion object {
        /** More than are shown, because some turn out the same as others or as what was typed. */
        private const val KEPT = 16

        /** One bit per letter that occurs. Words with one typo differ in at most two. */
        private fun letters(word: String) = word.fold(0) { bits, char -> bits or (1 shl (char.code and 31)) }

        fun parse(tsv: Sequence<String>) = tsv.mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab < 0) null else line.substring(0, tab) to line.substring(tab + 1).toInt()
        }

        fun isOneTypoApart(a: String, b: String): Boolean {
            if (a == b || abs(a.length - b.length) > 1) return false
            var start = 0
            while (start < min(a.length, b.length) && a[start] == b[start]) start++
            fun rest(text: String, skip: Int) = text.substring(min(text.length, start + skip))
            return rest(a, 1) == rest(b, 1) && a.length == b.length ||
                rest(a, 1) == rest(b, 0) || rest(a, 0) == rest(b, 1) ||
                start + 1 < min(a.length, b.length) && a[start] == b[start + 1] && a[start + 1] == b[start] &&
                rest(a, 2) == rest(b, 2)
        }

        fun withoutAccents(text: String) =
            Normalizer.normalize(text, Normalizer.Form.NFD).filter { it !in '\u0300'..'\u036f' }
    }
}
