package org.terminalkeyboard.app

object DoubleSpace {
    /** Whether a second space after [before] should become a full stop: only after a word, once. */
    fun applies(before: CharSequence): Boolean {
        if (before.length < 2 || before.last() != ' ') return false
        val last = before[before.length - 2]
        return last.isLetterOrDigit() || last in ")]}\"'”’»%" || last.isSurrogate() ||
            Character.getType(last) in listOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt())
    }
}
