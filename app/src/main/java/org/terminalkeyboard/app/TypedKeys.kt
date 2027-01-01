package org.terminalkeyboard.app

import java.util.Locale

/** Where the finger was for what was typed last, so that auto-correct knows which keys were nearly hit. */
class TypedKeys {
    private val text = StringBuilder()
    private val points = ArrayList<SwipeDecoder.Point?>()

    /** [point] is in keys, like the centers in [aim]. Null if it isn't known. */
    fun add(typed: String, point: SwipeDecoder.Point?) {
        if (typed.length != 1) return clear()
        if (points.size == 60) clear()
        text.append(typed)
        points.add(point)
    }

    fun removeLast() {
        if (points.isEmpty()) return
        text.setLength(text.length - 1)
        points.removeAt(points.lastIndex)
    }

    fun clear() {
        text.setLength(0)
        points.clear()
    }

    /** For [word], which is followed by [end]. Null if it wasn't typed just now. */
    fun aim(word: String, end: String, centers: Map<Char, SwipeDecoder.Point>, locale: Locale): Aim? {
        if (!text.endsWith(word + end)) return null
        val from = text.length - end.length - word.length
        val touched = points.subList(from, from + word.length).toList()
        val hit = word.map { centers[it.lowercase(locale).singleOrNull()] }
        return Aim { index, letter ->
            val point = touched.getOrNull(index)
            val key = hit.getOrNull(index)
            val other = centers[letter]
            if (point == null || key == null || other == null) null
            else (distance(point, other) - distance(point, key)).coerceAtLeast(0f)
        }
    }

    private fun distance(a: SwipeDecoder.Point, b: SwipeDecoder.Point) = (a.x - b.x) * (a.x - b.x) + (a.y - b.y) * (a.y - b.y)
}
