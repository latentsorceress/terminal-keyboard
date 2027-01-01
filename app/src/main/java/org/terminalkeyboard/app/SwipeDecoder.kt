package org.terminalkeyboard.app

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/**
 * Finds the words whose path over the keys looks most like a swipe. Based on the idea of SHARK²
 * (Kristensson & Zhai, 2004): compare both where the paths are and what shape they have.
 *
 * All coordinates are in keys: the distance between neighboring keys is 1 in both directions.
 */
class SwipeDecoder(private val words: WordList, private val keys: Map<Char, Point>) {
    class Point(val x: Float, val y: Float)

    /** Keys to visit per word, with word indices grouped by first and last key. */
    private val paths = arrayOfNulls<String>(words.size)
    private val groups = HashMap<String, MutableList<Int>>()

    init {
        for (index in 0 until words.size) {
            val path = keyPath(words.word(index)) ?: continue
            paths[index] = path
            groups.getOrPut("${path.first()}${path.last()}") { mutableListOf() } += index
        }
    }

    private fun keyPath(word: String): String? = buildString {
        for (char in word.lowercase()) {
            if (!char.isLetter()) continue // apostrophes and hyphens are not swiped
            val key = if (char in keys) char else WordList.withoutAccents(char.toString()).firstOrNull()
            if (key == null || key !in keys) return null
            if (lastOrNull() != key) append(key)
        }
    }.takeIf { it.isNotEmpty() }

    fun decode(xs: FloatArray, ys: FloatArray, limit: Int = 4): List<String> {
        if (xs.size < 2) return emptyList()
        val length = length(xs, ys)
        val swipeX = FloatArray(SAMPLES)
        val swipeY = FloatArray(SAMPLES)
        resample(xs, ys, xs.size, length, swipeX, swipeY)
        val wordX = FloatArray(SAMPLES)
        val wordY = FloatArray(SAMPLES)
        val starts = near(xs.first(), ys.first())
        val ends = near(xs.last(), ys.last())
        val best = mutableListOf<Pair<Float, String>>()
        var keyX = FloatArray(64)
        var keyY = FloatArray(64)
        for (start in starts) for (end in ends) for (index in groups["$start$end"] ?: continue) {
            val path = paths[index]!!
            if (path.length < 2) continue
            if (path.length > keyX.size) {
                keyX = FloatArray(path.length)
                keyY = FloatArray(path.length)
            }
            path.forEachIndexed { i, char ->
                keyX[i] = keys.getValue(char).x
                keyY[i] = keys.getValue(char).y
            }
            var wordLength = 0f
            for (i in 1 until path.length) wordLength += hypot(keyX[i] - keyX[i - 1], keyY[i] - keyY[i - 1])
            val lengthError = abs(wordLength - length)
            if (lengthError > max(2f, length * 0.35f)) continue
            resample(keyX, keyY, path.length, wordLength, wordX, wordY)
            val cost = 4f * locationError(swipeX, swipeY, wordX, wordY) + 3f * shapeError(swipeX, swipeY, wordX, wordY) +
                1.5f * lengthError / max(2f, length) - words.frequency(index) * FREQUENCY_WEIGHT
            best += cost to words.word(index)
        }
        return best.sortedBy { it.first }.map { it.second }.distinct().take(limit)
    }

    private fun near(x: Float, y: Float) =
        keys.entries.filter { hypot(it.value.x - x, it.value.y - y) < 1.5f }.map { it.key }

    private fun locationError(ax: FloatArray, ay: FloatArray, bx: FloatArray, by: FloatArray): Float {
        var sum = 0f
        for (i in 0 until SAMPLES) sum += hypot(ax[i] - bx[i], ay[i] - by[i])
        // People aim most carefully at the first and last letter
        val ends = hypot(ax[0] - bx[0], ay[0] - by[0]) + hypot(ax.last() - bx.last(), ay.last() - by.last())
        return sum / SAMPLES + ends * 0.15f
    }

    /** The error that is left when both paths are moved on top of each other. */
    private fun shapeError(ax: FloatArray, ay: FloatArray, bx: FloatArray, by: FloatArray): Float {
        val dx = (ax.sum() - bx.sum()) / SAMPLES
        val dy = (ay.sum() - by.sum()) / SAMPLES
        var sum = 0f
        for (i in 0 until SAMPLES) sum += hypot(ax[i] - bx[i] - dx, ay[i] - by[i] - dy)
        return sum / SAMPLES
    }

    companion object {
        private const val SAMPLES = 40
        private const val FREQUENCY_WEIGHT = 0.02f

        fun length(xs: FloatArray, ys: FloatArray): Float {
            var sum = 0f
            for (i in 1 until xs.size) sum += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            return sum
        }

        /** Picks evenly spaced points along a path. */
        private fun resample(
            xs: FloatArray, ys: FloatArray, count: Int, length: Float, outX: FloatArray, outY: FloatArray,
        ) {
            val step = length / (SAMPLES - 1)
            var segment = 1
            var passed = 0f
            var segmentLength = hypot(xs[1] - xs[0], ys[1] - ys[0])
            for (i in 0 until SAMPLES) {
                val target = step * i
                while (segment < count - 1 && passed + segmentLength < target) {
                    passed += segmentLength
                    segment++
                    segmentLength = hypot(xs[segment] - xs[segment - 1], ys[segment] - ys[segment - 1])
                }
                val part = if (segmentLength == 0f) 0f else ((target - passed) / segmentLength).coerceIn(0f, 1f)
                outX[i] = xs[segment - 1] + (xs[segment] - xs[segment - 1]) * part
                outY[i] = ys[segment - 1] + (ys[segment] - ys[segment - 1]) * part
            }
        }
    }
}
