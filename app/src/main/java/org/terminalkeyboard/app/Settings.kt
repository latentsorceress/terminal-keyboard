package org.terminalkeyboard.app

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.Locale
import kotlin.math.roundToInt

class Settings(context: Context) {
    val preferences: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val assets = context.applicationContext.assets

    val allLayouts: List<String> by lazy {
        assets.list("layouts")!!.map { it.removeSuffix(".tsv") }.sortedBy { layoutName(it).lowercase() }
    }

    var layouts: List<String>
        get() = preferences.getString("layouts", null)?.split(' ')?.filter { it in allLayouts }?.ifEmpty { null }
            ?: listOf(defaultLayout())
        set(value) = preferences.edit { putString("layouts", value.joinToString(" ")) }

    var currentLayout: String
        get() = preferences.getString("layout", null).takeIf { it in layouts } ?: layouts.first()
        set(value) = preferences.edit { putString("layout", value) }

    private fun defaultLayout(): String {
        val locale = Locale.getDefault()
        return listOf("${locale.language}-${locale.country}", locale.language).firstOrNull { it in allLayouts } ?: "en"
    }

    /** Space between the keys in dp. Every layout has its own, upright and sideways. */
    fun keySpacing(style: LayoutStyle, landscape: Boolean) =
        preferences.getInt("key_spacing_${style.key}${suffix(landscape)}", preferences.getInt("key_spacing", 4))

    fun setKeySpacing(style: LayoutStyle, landscape: Boolean, value: Int) =
        preferences.edit { putInt("key_spacing_${style.key}${suffix(landscape)}", value) }

    /** How long copied text is kept. It can't be turned off. */
    var clipboardMinutes: Int
        get() = preferences.getInt("clipboard_minutes", 0).takeIf { it in CLIPBOARD_MINUTES } ?: 60
        set(value) = preferences.edit { putInt("clipboard_minutes", value) }

    /** The same for passwords. */
    var passwordSeconds: Int
        get() = preferences.getInt("password_seconds", 0).takeIf { it in PASSWORD_SECONDS } ?: 90
        set(value) = preferences.edit { putInt("password_seconds", value) }

    /** The user's own words in a language such as "en", newest first. They are suggested and never corrected. */
    fun dictionary(language: String): List<String> =
        preferences.getString(DICTIONARY + language, "")!!.split('\n').filter { it.isNotEmpty() }

    fun setDictionary(language: String, words: List<String>) =
        preferences.edit { putString(DICTIONARY + language, words.distinct().take(5000).joinToString("\n")) }

    fun addToDictionary(language: String, word: String) = setDictionary(language, listOf(word) + dictionary(language))

    /** Languages of the chosen layouts that have suggestions. */
    fun dictionaryLanguages(): List<String> {
        val available = assets.list("words")!!.map { it.removeSuffix(".tsv").substringBefore('-') }
        return layouts.map { Locale.forLanguageTag(it).language }.distinct().filter { it in available }
    }

    /** Id of the chosen voice input app, or null for the first one. */
    var voice: String?
        get() = preferences.getString("voice", null)
        set(value) = preferences.edit { putString("voice", value) }

    /** Which suggestions of a password manager to show, from [LOGINS]. */
    var logins: String
        get() = preferences.getString("logins", null).takeIf { it in LOGINS } ?: "all"
        set(value) = preferences.edit { putString("logins", value) }

    /** Restores a backup. Words that are already in a dictionary stay, and so do the recent emoji. */
    fun replace(values: Map<String, Any>) {
        val old = preferences.all.keys.filter { it != "recent_emoji" && !it.startsWith(DICTIONARY) }
        preferences.edit {
            for (key in old - values.keys) remove(key)
            for ((key, value) in values) when (value) {
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is Float -> putFloat(key, value)
                is String -> if (!key.startsWith(DICTIONARY)) putString(key, value)
            }
        }
        for ((key, value) in values) if (key.startsWith(DICTIONARY)) {
            val language = key.removePrefix(DICTIONARY)
            setDictionary(language, dictionary(language) + value.toString().split('\n').filter { it.isNotEmpty() })
        }
    }

    init {
        // Before there were dictionaries, this was a list for all languages
        preferences.getString("kept_words", null)?.let { old ->
            val language = Locale.forLanguageTag(currentLayout).language
            setDictionary(language, dictionary(language) + old.split(' ').filter { it.isNotEmpty() })
            preferences.edit { remove("kept_words") }
        }
    }

    /** Newest first. */
    val recentEmoji get() = preferences.getString("recent_emoji", "")!!.split(' ').filter { it.isNotEmpty() }

    fun addRecentEmoji(emoji: String) =
        preferences.edit { putString("recent_emoji", (listOf(emoji) + recentEmoji).distinct().take(48).joinToString(" ")) }

    var theme: String
        get() = preferences.getString("theme", null) ?: "system"
        set(value) = preferences.edit { putString("theme", value) }

    /** The layouts to choose from when holding the space bar. At least one. */
    var styles: List<LayoutStyle>
        get() = LayoutStyle.list(preferences.getString("styles", null))
        set(value) = preferences.edit { putString("styles", value.joinToString(" ") { it.key }) }

    /** Always one of [styles]. */
    var style: LayoutStyle
        get() = styles.let { on -> on.firstOrNull { it.key == preferences.getString("style", null) } ?: on.first() }
        set(value) = preferences.edit { putString("style", value.key) }

    /** Row height in dp when the screen is upright. */
    var rowHeight: Int
        get() = preferences.getInt("row_height", KeyboardSize.DEFAULT_HEIGHT.toInt())
        set(value) = preferences.edit { putInt("row_height", value) }

    fun size(landscape: Boolean, default: KeyboardSize): KeyboardSize {
        val suffix = suffix(landscape)
        val height = preferences.getInt("row_height$suffix", 0)
        return KeyboardSize(
            if (height > 0) height.toFloat() else default.rowHeight,
            preferences.getFloat("space_left$suffix", 0f), preferences.getFloat("space_right$suffix", 0f),
        )
    }

    /** Null is the default size. */
    fun setSize(landscape: Boolean, size: KeyboardSize?) = preferences.edit {
        val suffix = suffix(landscape)
        if (size == null) {
            for (key in listOf("row_height", "space_left", "space_right")) remove(key + suffix)
        } else {
            putInt("row_height$suffix", size.rowHeight.roundToInt())
            putFloat("space_left$suffix", size.left)
            putFloat("space_right$suffix", size.right)
        }
    }

    private fun suffix(landscape: Boolean) = if (landscape) "_landscape" else ""

    operator fun get(option: Option) = preferences.getBoolean(option.key, option.default)
    operator fun set(option: Option, value: Boolean) = preferences.edit { putBoolean(option.key, value) }

    enum class Option(val key: String, val default: Boolean) {
        FUNCTION_ROW("function_row", false),
        SWIPE("swipe", true),
        SUGGESTIONS("suggestions", true),
        AUTO_CAPS("auto_caps", true),
        DOUBLE_SPACE("double_space", true),
        AUTO_CORRECT("fix_english", true),
        VIBRATE("vibrate", true),
        CLIPBOARD("clipboard", true),
        PASTE("offer_paste", true),
    }

    companion object {
        const val DICTIONARY = "dictionary_"

        /** What can be added to a dictionary, or null. */
        fun dictionaryWord(typed: String): String? = typed.trim().replace('’', '\'').takeIf { word ->
            word.length in 1..40 && word.any { it.isLetter() } &&
                word.all { it.isLetter() || it == '\'' || Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
        }

        val THEMES = linkedMapOf(
            "system" to "Same as system", "light" to "Light", "dark" to "Dark", "black" to "Black",
            "holo" to "Holo (Android 4)", "gingerbread" to "Gingerbread (Android 2.3)", "stone" to "Stone (before Gingerbread)",
            "classic" to "Classic grey PC keyboard", "yellow" to "Big yellow",
        )
        val LOGINS = linkedMapOf(
            "all" to "All suggestions",
            "pin" to "All, with the password manager's button on the left if there are more than two",
            "manager" to "Only the password manager's button",
        )
        val PASSWORD_SECONDS = listOf(30, 60, 90)
        val CLIPBOARD_MINUTES = listOf(1, 5, 15, 30, 60, 4 * 60, 8 * 60, 24 * 60)

        fun duration(minutes: Int): String {
            val (count, unit) = if (minutes < 60) minutes to "minute" else minutes / 60 to "hour"
            return if (count == 1) "1 $unit" else "$count ${unit}s"
        }

        private val VARIANTS = mapOf(
            "bg-ST" to "Bulgarian (standard)", "cs-QY" to "Czech (QWERTY)", "de-NE" to "German (Neo 2)",
            "en-CX" to "English (Carpalx)", "en-DV" to "English (Dvorak)", "es-LA" to "Spanish (Latin America)",
            "hu-QY" to "Hungarian (QWERTY)", "ru-PH" to "Russian (phonetic)", "sk-QY" to "Slovak (QWERTY)",
            "en" to "English (US)",
        )

        fun layoutName(tag: String, plain: Boolean = false): String =
            VARIANTS[tag].takeIf { !plain } ?: Locale.forLanguageTag(tag).getDisplayName(Locale.ENGLISH)
    }
}
