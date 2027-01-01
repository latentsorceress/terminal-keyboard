package org.terminalkeyboard.app

import java.text.Normalizer

/** Accents typed before their letter, as on a PC keyboard. */
class DeadKeys {
    private var pending = ""

    /** Returns what to insert for [text]; empty while waiting for the letter. */
    fun add(text: String): String {
        if (text.length == 1 && text[0] in '\u0300'..'\u036f') {
            if (pending != text) {
                pending += text
                return ""
            }
            return standalone().also { pending = "" } // twice: the accent itself
        }
        if (pending.isEmpty()) return text
        val result = when {
            text == " " -> standalone()
            text.length == 1 && text[0].isLetter() -> Normalizer.normalize(text + pending, Normalizer.Form.NFC)
            else -> standalone() + text
        }
        pending = ""
        return result
    }

    /** Forgets a pending accent and returns whether there was one. */
    fun clear() = pending.isNotEmpty().also { pending = "" }

    private fun standalone() = pending.map { SPACING[it] ?: "\u00a0$it" }.joinToString("")

    private companion object {
        val SPACING = mapOf(
            '\u0300' to "`", '\u0301' to "´", '\u0302' to "^", '\u0303' to "~", '\u0304' to "¯", '\u0306' to "˘",
            '\u0307' to "˙", '\u0308' to "¨", '\u030a' to "˚", '\u030b' to "˝", '\u030c' to "ˇ", '\u0327' to "¸",
            '\u0328' to "˛",
        )
    }
}
