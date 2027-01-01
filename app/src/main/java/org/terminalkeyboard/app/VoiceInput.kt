package org.terminalkeyboard.app

import android.content.Context
import android.view.inputmethod.InputMethodInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype

/** Voice typing is done by a separate input method, such as Google's or FUTO's. */
class VoiceInput(val method: InputMethodInfo, val subtype: InputMethodSubtype) {
    companion object {
        /** The ones turned on in Android's settings. */
        fun enabled(context: Context): List<VoiceInput> {
            val manager = context.getSystemService(InputMethodManager::class.java)
            return manager.enabledInputMethodList.filter { it.packageName != context.packageName }.mapNotNull { method ->
                manager.getEnabledInputMethodSubtypeList(method, true).firstOrNull { it.mode == "voice" }
                    ?.let { VoiceInput(method, it) }
            }
        }

        /** The one with the chosen [id], or else the first. */
        fun List<VoiceInput>.choose(id: String?) = firstOrNull { it.method.id == id } ?: firstOrNull()
    }
}
