package org.terminalkeyboard.app

/** Rare words that aren't in the [WordList], as a Bloom filter. Made by tools/convert_known_words.py. */
class KnownWords(private val bits: ByteArray) {
    operator fun contains(word: String): Boolean {
        if (bits.isEmpty()) return false
        val first = hash(word, 2166136261L)
        val step = hash(word, 84696351L)
        return (0 until HASHES).all { i ->
            val place = (first + i * step) % (bits.size * 8L)
            bits[(place shr 3).toInt()].toInt() shr (place and 7).toInt() and 1 == 1
        }
    }

    private fun hash(word: String, seed: Long): Long {
        var hash = seed
        for (char in word) hash = ((hash xor char.code.toLong()) * 16777619L) and 0xffffffffL
        return hash xor (hash shr 15)
    }

    private companion object {
        const val HASHES = 8
    }
}
