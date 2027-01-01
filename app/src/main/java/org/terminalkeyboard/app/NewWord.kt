package org.terminalkeyboard.app

/** A word at the cursor that could go into the personal dictionary. */
class NewWord(val word: String, /** Followed by a space already. */ val isFinished: Boolean) {
    companion object {
        // Only words between spaces, like TypoFixer: not file names, addresses or commands with options
        private val lastWord = Regex("""(?:^|[\s(\["“‘„«¿¡])([\p{L}\p{M}]+(?:['’][\p{L}\p{M}]+)*)([.,!?;:)\]"”»…]* ?)$""")

        fun find(text: CharSequence, isEnglish: Boolean): NewWord? {
            val (typed, end) = lastWord.find(text)?.destructured ?: return null
            val plain = typed.replace('’', '\'')
            // "Zofia" of "Zofia's", and "amour" of "l'amour"
            val word = if (isEnglish) plain.removeSuffix("'s") else plain.substringAfterLast('\'')
            return if (word.length < 2) null else Settings.dictionaryWord(word)?.let { NewWord(it, end.isNotEmpty()) }
        }
    }
}
