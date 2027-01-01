package org.terminalkeyboard.app

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Remembers copied text, only on this device. What isn't pinned is always cleared after a while, from Android's own
 * clipboard too. Passwords are never written to storage and can't be pinned.
 */
class ClipboardHistory(private val context: Context, private val settings: Settings) {
    /** [name] is what the password manager calls a password, if it says so. */
    data class Clip(
        val text: String, val time: Long, val pinned: Boolean, val isPassword: Boolean = false, val name: String? = null,
    )

    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val file = File(context.filesDir, "clipboard.json")
    private var clips = load()
    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        add(manager.primaryClip, System.currentTimeMillis())
        expire()
        onChange()
    }

    /** The text in Android's own clipboard, if it is in the history. */
    private var current: String? = null

    private val handler = Handler(Looper.getMainLooper())

    // The handler's clock stops while the device sleeps
    private val onScreenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) = expire()
    }
    var onChange: () -> Unit = {}

    fun start() {
        manager.addPrimaryClipChangedListener(listener)
        ContextCompat.registerReceiver(
            context, onScreenOn, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // Passwords are forgotten when the keyboard is restarted, but Android may still have the last one
        val data = manager.primaryClip
        add(data, data?.description?.timestamp?.takeIf { it > 0 } ?: System.currentTimeMillis())
        expire()
    }

    fun stop() {
        manager.removePrimaryClipChangedListener(listener)
        context.unregisterReceiver(onScreenOn)
        handler.removeCallbacksAndMessages(null)
    }

    /** Pinned first, then newest first. */
    fun list(): List<Clip> {
        expire()
        return clips.sortedWith(compareByDescending<Clip> { it.pinned }.thenByDescending { it.time })
    }

    /** Clears what is too old, and comes back when the next one is. */
    fun expire() {
        val keep = settings.clipboardMinutes * 60_000L
        val keepPasswords = settings.passwordSeconds * 1000L
        val now = System.currentTimeMillis()
        val left = unexpired(clips, now, keep, keepPasswords)
        if (left.size < clips.size) update(left)
        handler.removeCallbacksAndMessages(null)
        val next = left.filter { !it.pinned }.minOfOrNull { it.time + (if (it.isPassword) keepPasswords else keep) - now }
        if (next != null) handler.postDelayed(::expire, next.coerceAtLeast(0) + 50)
    }

    /** What was copied so recently that it is probably meant for the text field, until it was used. */
    fun toOffer(): Clip? = clips.find { it.text == current && it != offered && isRecent(it, System.currentTimeMillis()) }

    fun stopOffering() {
        offered = clips.find { it.text == current }
        onChange()
    }

    private var offered: Clip? = null

    fun setPinned(clip: Clip, pinned: Boolean) = update(clips.map { if (it == clip) it.copy(pinned = pinned && !it.isPassword) else it })
    fun delete(clip: Clip) = update(clips - clip)
    fun clear() = update(clips.filter { it.pinned })

    private fun add(data: ClipData?, time: Long) {
        current = null
        if (data == null || data.itemCount == 0 || !settings[Settings.Option.CLIPBOARD]) return
        val hasText = data.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
            data.description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
        // Not coerceToText(): it would open any file or address that another app puts in the clipboard
        val text = if (hasText) data.getItemAt(0).text?.toString() else null
        if (text.isNullOrBlank() || text.length > 20_000) return
        val old = clips.find { it.text == text }
        // Password managers mark what they copy
        val isPassword = data.description.extras?.getBoolean(SENSITIVE) == true || old?.isPassword == true
        current = text
        val name = if (isPassword) nameFrom(data.description.label, text) ?: old?.name else null
        val clip = Clip(text, time, old?.pinned == true && !isPassword, isPassword, name)
        val others = (clips - setOfNotNull(old)).sortedByDescending { it.time }
        update(listOf(clip) + others.filter { it.pinned } + others.filter { !it.pinned }.take(MAX - 1))
    }

    private fun update(new: List<Clip>) {
        clips = new
        if (current != null && clips.none { it.text == current }) {
            current = null
            if (Build.VERSION.SDK_INT >= 28) manager.clearPrimaryClip() else manager.setPrimaryClip(ClipData.newPlainText("", ""))
        }
        val json = JSONArray(
            clips.filter { !it.isPassword }.map {
                JSONObject().put("text", it.text).put("time", it.time).put("pinned", it.pinned)
            },
        )
        val temporary = File(file.path + ".new")
        // Without space for the new file, the old one must not keep what was just cleared
        runCatching {
            temporary.writeText(json.toString())
            check(temporary.renameTo(file))
        }.onFailure {
            temporary.delete()
            file.delete()
        }
        onChange()
    }

    private fun load(): List<Clip> = runCatching {
        val json = JSONArray(file.readText())
        List(json.length()) {
            val clip = json.getJSONObject(it)
            Clip(clip.getString("text"), clip.getLong("time"), clip.getBoolean("pinned"))
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"
        private const val MAX = 50
        const val OFFER_TIME = 3 * 60_000L

        fun isRecent(clip: Clip, now: Long) = clip.time > now - OFFER_TIME && clip.time <= now + 60_000

        /** Whether it makes sense to paste [text] in a field for numbers, phone numbers or dates. */
        fun isNumber(text: String) = text.any(Char::isDigit) && text.trim().all { it.isDigit() || it in " +-.,:/()*#" }

        /** One line that shows what would be pasted, without giving a password away. */
        fun preview(clip: Clip): String =
            if (clip.isPassword) "••••••••" + clip.name?.let { " $it" }.orEmpty()
            else clip.text.trim().take(100).replace(Regex("\\s+"), " ")

        private val GENERIC = setOf(
            "password", "passwords", "passwort", "text", "plain text", "label", "clipboard", "copied text", "copy", "copied",
            "secret", "sensitive", "hidden", "value", "field", "data", "clip", "null",
        )

        /** The label of copied text, unless it says nothing or gives the text away. */
        fun nameFrom(label: CharSequence?, text: String): String? =
            label?.toString()?.replace(Regex("\\s+"), " ")?.trim()?.takeIf {
                it.any(Char::isLetterOrDigit) && it.lowercase() !in GENERIC && !it.contains(text.trim(), ignoreCase = true)
            }?.take(60)

        /** Text from the future is from before the clock was set back. Its age is unknown, so it goes too. */
        fun unexpired(clips: List<Clip>, now: Long, keep: Long, keepPasswords: Long) = clips.filter {
            it.pinned || it.time > now - (if (it.isPassword) keepPasswords else keep) && it.time <= now + 60_000
        }
    }
}
