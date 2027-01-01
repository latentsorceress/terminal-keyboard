package org.terminalkeyboard.app

/** Asks the keyboard to show its resize handles, as soon as it is on the screen. */
object ResizeRequest {
    var pending = false
        private set
    var onRequest: () -> Unit = {}

    fun send() {
        pending = true
        onRequest()
    }

    fun clear() {
        pending = false
    }
}

/** Size of the keys: [rowHeight] in dp, and the empty space beside them as a part of the screen width. */
data class KeyboardSize(val rowHeight: Float, val left: Float = 0f, val right: Float = 0f) {
    enum class Edge { TOP, LEFT, RIGHT }

    /** Moves an edge. [x] is a part of the screen width, [y] is in dp, down and right are positive. */
    fun drag(edge: Edge, x: Float, y: Float, rows: Int, limits: ClosedFloatingPointRange<Float>) = when (edge) {
        Edge.TOP -> copy(rowHeight = (rowHeight - y / rows).coerceIn(limits))
        Edge.LEFT -> copy(left = snap((left + x).coerceIn(0f, MAX_EMPTY - right)))
        Edge.RIGHT -> copy(right = snap((right - x).coerceIn(0f, MAX_EMPTY - left)))
    }

    /** Full width is easy to get back to. */
    private fun snap(value: Float) = if (value < 0.02f) 0f else value

    companion object {
        const val DEFAULT_HEIGHT = 50f
        const val MIN_HEIGHT = 34f
        const val MAX_HEIGHT = 80f
        const val MAX_EMPTY = 0.45f

        /** Lowest and highest row, so that the app above stays visible. [screen] is the screen height in dp. */
        fun limits(landscape: Boolean, screen: Float, rows: Int): ClosedFloatingPointRange<Float> {
            val min = if (landscape) 22f else MIN_HEIGHT
            return min..minOf(MAX_HEIGHT, screen * 0.6f / rows).coerceAtLeast(min)
        }

        fun default(landscape: Boolean, screen: Float, rows: Int) =
            KeyboardSize(if (landscape) minOf(DEFAULT_HEIGHT, screen * 0.38f / rows) else DEFAULT_HEIGHT)
    }
}
