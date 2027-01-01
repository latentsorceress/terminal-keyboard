package org.terminalkeyboard.app

import org.json.JSONException
import org.json.JSONObject

/** Settings and personal dictionaries as a JSON file. Clipboard history and recent emoji are left out. */
object Backup {
    private const val APP = "terminal-keyboard"

    fun write(settings: Settings): String {
        val values = JSONObject()
        for ((key, value) in settings.preferences.all.toSortedMap()) valid(key, value)?.let { values.put(key, it) }
        return JSONObject().put("app", APP).put("settings", values).toString(2)
    }

    /** False if [text] isn't a backup. */
    fun restore(settings: Settings, text: String): Boolean {
        val values = try {
            val json = JSONObject(text)
            if (json.optString("app") != APP) return false
            json.getJSONObject("settings")
        } catch (_: JSONException) {
            return false
        }
        settings.replace(values.keys().asSequence().mapNotNull { key -> valid(key, values[key])?.let { key to it } }.toMap())
        return true
    }

    /** The value to store, or null if it can't be used. A backup may have been edited or come from another version. */
    fun valid(key: String, value: Any?): Any? {
        val name = key.removeSuffix("_landscape")
        return when {
            Settings.Option.entries.any { it.key == key } -> value as? Boolean
            key == "theme" -> value.takeIf { it in Settings.THEMES }
            key == "logins" -> value.takeIf { it in Settings.LOGINS }
            key in TEXTS -> value as? String
            key == "clipboard_minutes" -> value.takeIf { it in Settings.CLIPBOARD_MINUTES }
            key == "password_seconds" -> value.takeIf { it in Settings.PASSWORD_SECONDS }
            name == "row_height" -> (value as? Number)?.toInt()?.coerceIn(22, KeyboardSize.MAX_HEIGHT.toInt())
            name in SPACES -> (value as? Number)?.toFloat()?.coerceIn(0f, KeyboardSize.MAX_EMPTY)
            name in SPACINGS -> (value as? Number)?.toInt()?.coerceIn(1, 10)
            DICTIONARY.matches(key) ->
                (value as? String)?.split('\n')?.mapNotNull(Settings::dictionaryWord)?.joinToString("\n")
            else -> null
        }
    }

    private val TEXTS = setOf("layouts", "layout", "styles", "style", "voice")
    private val SPACES = setOf("space_left", "space_right")
    private val SPACINGS = LayoutStyle.entries.map { "key_spacing_${it.key}" } + "key_spacing"
    private val DICTIONARY = Regex(Settings.DICTIONARY + "[a-z]{2,3}")
}
