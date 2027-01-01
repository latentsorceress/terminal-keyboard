package org.terminalkeyboard.app

import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot

/** Where the finger was for each letter of a word. */
fun interface Aim {
    /** How much further the finger was from [letter] than from the key it hit, in squared keys. 0 is on the edge between them. */
    fun miss(index: Int, letter: Char): Float?
}

/** Corrects a word that isn't in the dictionary, but only if there is one clear candidate. */
class TypoFixer(private val words: WordList, private val known: KnownWords, map: KeyMap) {
    private val locale: Locale = map.locale
    private val isEnglish = locale.language == "en"

    /** Where the letters are on the PC layout, in keys. The other layouts have the same neighbors. */
    private val keys = buildMap {
        for ((row, start) in listOf("ad" to 1f, "ac" to 1.5f, "ab" to 2f)) for ((name, entry) in map.entries) {
            if (name.startsWith(row)) entry.main.singleOrNull()?.let {
                put(it, SwipeDecoder.Point(start + name.drop(2).toInt(), listOf("ad", "ac", "ab").indexOf(row).toFloat()))
            }
        }
    }

    /** The end of the text, from the wrong word on, and what it should be. [aim] gets the word and what follows it. */
    fun find(text: CharSequence, aim: (word: String, end: String) -> Aim? = { _, _ -> null }, isKept: (String) -> Boolean): Fix? {
        val match = lastWord.find(text) ?: return null
        val (word, punctuation) = match.destructured
        val lower = word.lowercase(locale)
        val isName = word[0].isUpperCase() && locale.language != "de" &&
            !startOfSentence.containsMatchIn(text.subSequence(0, match.groups[1]!!.range.first))
        // Names, abbreviations and things like "iOS"
        if (isName || word.drop(1).any { it.isUpperCase() } || word.length !in 3..24) return null
        if ('\'' in word && !isEnglish || lower.endsWith("'s") || isKept(lower) || words.contains(lower) || lower in known) return null
        if (isEnglish && lower in EnglishFixes.newWords) return null
        val (first, second) = candidates(lower, aim(word, punctuation)).let { it.firstOrNull() to it.getOrNull(1) }
        if (first == null || first.score < MIN_SCORE || second != null && first.score - second.score < MIN_LEAD) return null
        return Fix(word + punctuation, words.matchCase(first.word, word) + punctuation)
    }

    /** The most likely words for one that no dictionary has, also if none of them is certain. */
    fun suggest(typed: String, aim: Aim?, limit: Int): List<String> =
        candidates(typed.lowercase(locale), aim).take(limit).map { words.matchCase(it.word, typed) }.distinct()

    private class Candidate(val key: String, val word: String, val score: Int)

    /** The best few, best first. */
    private fun candidates(typed: String, aim: Aim?): List<Candidate> {
        val best = ArrayList<Candidate>()
        val typo = Typo(typed, aim)
        words.forEachSimilar(typed, if (typed.length < 3) 1 else 2) { key, word, frequency ->
            // The cheapest typo costs nothing
            if (best.size < KEPT || frequency > best.last().score) {
                val score = frequency - typo.cost(key)
                if (score > LEAST && (best.size < KEPT || score > best.last().score)) {
                    // The same word with and without a capital is one candidate
                    val same = best.indexOfFirst { it.key == key }
                    if (same < 0 || best[same].score < score) {
                        if (same >= 0) best.removeAt(same)
                        best.add(best.indexOfFirst { it.score < score }.let { if (it < 0) best.size else it }, Candidate(key, word, score))
                        if (best.size > KEPT) best.removeAt(KEPT)
                    }
                }
            }
        }
        return best
    }

    /** How unlikely it is that someone who meant a word typed [typed]. About 30 is ten times less likely. */
    private inner class Typo(private val typed: String, private val aim: Aim?) {
        private val accentless = WordList.withoutAccents(typed).takeIf { it.length == typed.length } ?: typed
        private var word = ""
        private var cheapest = 0
        private val short = if (typed.length < 4) 60 else if (typed.length == 4) 15 else 0

        fun cost(word: String): Int {
            this.word = word
            cheapest = TOO_MUCH
            compare(0, 0, 0, 0, false)
            return cheapest
        }

        /** Tries everything that can be wrong from the first difference on. */
        private fun compare(typedFrom: Int, wordFrom: Int, cost: Int, edits: Int, isShort: Boolean) {
            var t = typedFrom
            var w = wordFrom
            while (t < typed.length && w < word.length && typed[t] == word[w]) { t++; w++ }
            if (t == typed.length && w == word.length) {
                cheapest = minOf(cheapest, cost + (if (isShort) short else 0) + (if (edits == 2) SECOND else 0))
                return
            }
            if (edits == 2 || cost >= cheapest || abs((typed.length - t) - (word.length - w)) > 2 - edits) return
            val first = t == 0 && w == 0
            if (t < typed.length && w < word.length) {
                compare(t + 1, w + 1, cost + wrong(t, w, first), edits + 1, true)
                if (t + 1 < typed.length && w + 1 < word.length && typed[t] == word[w + 1] && typed[t + 1] == word[w]) {
                    compare(t + 2, w + 2, cost + if (first) 12 else 0, edits + 1, isShort)
                }
            }
            // A short word with another first letter is rather an abbreviation or a command
            val start = if (!first) 0 else if (typed.length < 4) 100 else 25
            if (w < word.length) {
                val isDouble = w > 0 && word[w] == word[w - 1]
                // "word" for "words" is hardly ever a typo
                val missed = if (isDouble) 0 else if (t == typed.length) 60 else 12 + start
                compare(t, w + 1, cost + missed, edits + 1, true)
            }
            if (t < typed.length) {
                val isDouble = t > 0 && typed[t] == typed[t - 1]
                val extra = if (isDouble) 0 else if (w == word.length) 45 else 12 + start
                compare(t + 1, w, cost + extra, edits + 1, true)
            }
        }

        private fun wrong(t: Int, w: Int, first: Boolean): Int {
            val a = typed[t]
            val b = word[w]
            if (accentless[t] == b || WordList.withoutAccents(b.toString()) == accentless[t].toString()) return 0
            val miss = aim?.miss(t, b)
            val cost = when {
                miss != null -> if (miss < 1.6f) (miss * PER_MISS).toInt() else FAR
                isNear(a, b) -> NEAR
                else -> FAR
            }
            // Spelling mistakes rather than slips
            val vowel = if (a in VOWELS && b in VOWELS) 20 else FAR
            val last = if (t == typed.lastIndex && miss == null) 20 else 0
            return minOf(cost, vowel) + last + if (!first || miss != null) 0 else if (typed.length < 4) 200 else 50
        }
    }

    private fun isNear(a: Char, b: Char): Boolean {
        val first = keys[a] ?: return false
        val second = keys[b] ?: return false
        return hypot(first.x - second.x, first.y - second.y) < 1.3f
    }

    private companion object {
        const val KEPT = 6
        const val TOO_MUCH = 1000
        const val LEAST = 0
        const val VOWELS = "aeiouy"
        // Tuned with simulated fingers, see the test
        const val MIN_SCORE = 75
        const val MIN_LEAD = 8
        const val PER_MISS = 25f
        const val NEAR = 15
        const val FAR = 50
        /** Two typos in one word are less likely than one. */
        const val SECOND = 20

        // Only words between spaces: not file names, addresses or commands with options
        val lastWord = Regex("""(?:^|[\s(\["“‘„«¿¡])([\p{L}\p{M}]+(?:'[\p{L}\p{M}]+)?)([.,!?;:)\]"”»…]*)$""")
        val startOfSentence = Regex("""(?:^|[.!?…\n])["“‘„«¿¡(\s]*$""")
    }
}
