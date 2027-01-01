package org.terminalkeyboard.app

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Size
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi

/**
 * Logins from a password manager, shown above the keys. Android draws them in a separate process, so the keyboard
 * can't read them. It only says how they should look.
 */
@RequiresApi(Build.VERSION_CODES.R)
object Autofill {
    fun request(context: Context, palette: Palette): InlineSuggestionsRequest {
        val metrics = context.resources.displayMetrics
        val height = (HEIGHT * metrics.density).toInt()
        val spec = InlinePresentationSpec.Builder(
            Size((40 * metrics.density).toInt(), height),
            Size((metrics.widthPixels * 0.75f).toInt().coerceAtMost((340 * metrics.density).toInt()), height),
        ).setStyle(styles(context, palette)).build()
        return InlineSuggestionsRequest.Builder(listOf(spec))
            .setMaxSuggestionCount(InlineSuggestionsRequest.SUGGESTION_COUNT_UNLIMITED).build()
    }

    /** Calls [onReady] once, with the button to pin, if any, and the other views in order. [show] is one of [Settings.LOGINS]. */
    fun inflate(context: Context, response: InlineSuggestionsResponse, show: String, onReady: (View?, List<View>) -> Unit) {
        var suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) return onReady(null, emptyList())
        val manager = managerIndex(suggestions.map { it.info.isPinned })
        if (show == "manager") suggestions = listOf(suggestions[manager])
        // Two usually fit without scrolling
        val pinned = if (show == "pin" && suggestions.size > 2) manager else -1
        val views = arrayOfNulls<View>(suggestions.size)
        var waiting = suggestions.size
        suggestions.forEachIndexed { index, suggestion ->
            suggestion.inflate(context, Size(WRAP_CONTENT, WRAP_CONTENT), context.mainExecutor) { view ->
                views[index] = view
                if (--waiting == 0) onReady(views.getOrNull(pinned), views.filterIndexed { i, _ -> i != pinned }.filterNotNull())
            }
        }
    }

    /**
     * Which suggestion opens the password manager. Some mark it as [pinned]. Others, such as Bitwarden, don't, but put
     * it last.
     */
    fun managerIndex(pinned: List<Boolean>): Int = pinned.indexOf(true).takeIf { it >= 0 } ?: pinned.lastIndex

    // The format of androidx.autofill.inline, version 1

    private fun styles(context: Context, palette: Palette): Bundle {
        val density = context.resources.displayMetrics.density
        fun dp(vararg values: Int) = IntArray(values.size) { (values[it] * density).toInt() }
        fun style(key: String, fill: Bundle.() -> Unit) = Bundle().apply {
            putBoolean(key, true)
            fill()
        }
        fun chip(padding: IntArray) = style("view_style") {
            putParcelable("background", Icon.createWithResource(context, R.drawable.chip).setTint(palette.key))
            putIntArray("padding", padding)
        }
        fun text(color: Int, size: Float) = style("text_view_style") {
            putInt("text_color", color)
            putInt("text_size_unit", TypedValue.COMPLEX_UNIT_SP)
            putFloat("text_size", size)
            putIntArray("padding", dp(4, 0, 4, 0))
        }
        // Icons keep their default size: with another one they would take space from the text
        val chips = style("style_v1") {
            putBundle("chip_style", chip(dp(10, 0, 10, 0)))
            putBundle("title_style", text(palette.keyText, 14f))
            putBundle("subtitle_style", text(palette.keyHint, 12f))
            putBundle("single_icon_chip_style", chip(dp(10, 0, 10, 0)))
        }
        return Bundle().apply {
            putStringArrayList("androidx.autofill.inline.ui.version:key", arrayListOf(VERSION))
            putBundle(VERSION, chips)
        }
    }

    private const val VERSION = "androidx.autofill.inline.ui.version:v1"
    private const val HEIGHT = 34
}
