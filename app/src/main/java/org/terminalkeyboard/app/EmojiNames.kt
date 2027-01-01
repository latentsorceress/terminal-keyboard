package org.terminalkeyboard.app

import java.text.Normalizer

/** Finds emoji by their names and search words. Each of [files] is one language, as lines from assets/emoji_names. */
class EmojiNames(files: List<List<String>>) {
    private class Entry(val emoji: String, val name: String, val nameWords: List<String>, val otherWords: List<String>)

    private val languages = files.map { lines ->
        lines.filter { it.isNotEmpty() }.map { line ->
            val parts = line.split('\t')
            val name = split(parts[1])
            Entry(parts[0], name.joinToString(" "), name, parts.drop(2).flatMap(::split).distinct())
        }
    }

    /** Every typed word must be the start of a word of the emoji. The best matches come first. */
    fun search(typed: String): List<String> {
        val words = split(typed)
        if (words.isEmpty()) return emptyList()
        val query = words.joinToString(" ")
        val scores = LinkedHashMap<String, Int>()
        for (entries in languages) for (entry in entries) {
            val score = score(entry, query, words) ?: continue
            scores[entry.emoji] = minOf(score, scores[entry.emoji] ?: score)
        }
        return scores.entries.sortedBy { it.value }.map { it.key }
    }

    /** Lower is better, null is no match. */
    private fun score(entry: Entry, query: String, words: List<String>): Int? {
        if (entry.name == query) return -1
        var worst = 0
        for (word in words) {
            val score = when {
                word in entry.nameWords -> 0
                word in entry.otherWords -> 1
                entry.nameWords.any { it.startsWith(word) } -> 2
                entry.otherWords.any { it.startsWith(word) } -> 3
                else -> return null
            }
            worst = maxOf(worst, score)
        }
        // "red heart" before "smiling face with heart-eyes"
        return worst * 100 + entry.nameWords.size.coerceAtMost(99)
    }

    companion object {
        private val MARKS = Regex("\\p{Mn}+")
        private val BETWEEN_WORDS = Regex("[^\\p{L}\\p{M}\\p{N}]+")

        /** Lowercase words without accents, so that "fete" finds "fête". */
        fun split(text: String): List<String> =
            Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")
                .split(BETWEEN_WORDS).filter { it.isNotEmpty() }
    }
}
