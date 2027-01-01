package org.terminalkeyboard.app

import android.content.Context
import android.content.res.Configuration
import android.os.Build

/** How the keys look, apart from their colors. */
class KeyLook(
    /** Corners, in dp. */
    val radius: Float = 6f,
    /** How much lighter the top and darker the bottom of a key is, from 0 to 1. */
    val shine: Float = 0f, val shade: Float = 0f,
    /** A dark outline with a light line along the top. */
    val outline: Boolean = false,
    /** The cap is smaller than the key and stands above its sides, as on a PC keyboard. */
    val raised: Boolean = false,
    val bold: Boolean = false,
    /** Size of the letters. */
    val scale: Float = 1f,
    /** Whether Enter always has the accent color. */
    val accentEnter: Boolean = true,
)

/** Keyboard colors: the wallpaper-based system colors where there are any. */
class Palette(
    val background: Int, val key: Int, val specialKey: Int, val pressed: Int, val accent: Int, val onAccent: Int,
    /** On the background, such as in the toolbar. */
    val text: Int, val hint: Int, val dark: Boolean,
    /** On the keys. */
    val keyText: Int = text, val keyHint: Int = hint, val look: KeyLook = KeyLook(),
) {
    companion object {
        private fun rgb(color: Int) = color or (0xff shl 24)

        /** Themes that look like older keyboards. The Android ones have the colors of the original Hacker's Keyboard. */
        private val RETRO = mapOf(
            "holo" to Palette(
                rgb(0x000000), rgb(0x474747), rgb(0x222222), rgb(0x0c5a7e), rgb(0x33b5e5), rgb(0x000000),
                rgb(0xffffff), rgb(0xcccccc), true, look = KeyLook(radius = 2f, bold = true, accentEnter = false),
            ),
            "gingerbread" to Palette(
                rgb(0x000000), rgb(0x7c7c7c), rgb(0x3e3f3f), rgb(0xbbbbbb), rgb(0xfcae00), rgb(0x000000),
                rgb(0xffffff), rgb(0xcccccc), true, keyHint = rgb(0xffffff),
                look = KeyLook(radius = 3f, shine = 0.22f, shade = 0.12f, outline = true, bold = true, accentEnter = false),
            ),
            "stone" to Palette(
                rgb(0x272727), rgb(0xcccccc), rgb(0xa8a8a8), rgb(0x8a8a8a), rgb(0xfcae00), rgb(0x000000),
                rgb(0xffffff), rgb(0xbbbbbb), true, keyText = rgb(0x000000), keyHint = rgb(0x333333),
                look = KeyLook(radius = 4f, shine = 0.55f, shade = 0.2f, outline = true, accentEnter = false),
            ),
            "classic" to Palette(
                rgb(0xb4b1a8), rgb(0xe6e3da), rgb(0xc2beb3), rgb(0xa9a599), rgb(0x3d5a80), rgb(0xffffff),
                rgb(0x26251f), rgb(0x4d4b43), false, keyHint = rgb(0x55534a),
                look = KeyLook(radius = 4f, shine = 0.25f, raised = true, accentEnter = false),
            ),
            "yellow" to Palette(
                rgb(0x1c1c1c), rgb(0xffdd00), rgb(0xffdd00), rgb(0xffffff), rgb(0xe65100), rgb(0x000000),
                rgb(0xffffff), rgb(0xcccccc), true, keyText = rgb(0x000000), keyHint = rgb(0x000000),
                look = KeyLook(radius = 4f, bold = true, scale = 1.35f, accentEnter = false),
            ),
        )

        fun of(context: Context, theme: String): Palette {
            RETRO[theme]?.let { return it }
            val dark = when (theme) {
                "light" -> false
                "dark", "black" -> true
                else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
            }
            val palette = if (Build.VERSION.SDK_INT >= 31) {
                fun color(id: Int) = context.getColor(id)
                if (dark) Palette(
                    color(android.R.color.system_neutral1_900), color(android.R.color.system_neutral1_800),
                    color(android.R.color.system_neutral2_700), color(android.R.color.system_neutral2_600),
                    color(android.R.color.system_accent1_200), color(android.R.color.system_accent1_800),
                    color(android.R.color.system_neutral1_50), color(android.R.color.system_neutral2_300), true,
                ) else Palette(
                    color(android.R.color.system_neutral1_100), color(android.R.color.system_neutral1_0),
                    color(android.R.color.system_neutral2_200), color(android.R.color.system_neutral2_300),
                    color(android.R.color.system_accent1_600), color(android.R.color.system_accent1_0),
                    color(android.R.color.system_neutral1_900), color(android.R.color.system_neutral2_600), false,
                )
            } else if (dark) Palette(
                0xff1b1b1f.toInt(), 0xff303034.toInt(), 0xff45464f.toInt(), 0xff5d5e67.toInt(), 0xffb6c4ff.toInt(),
                0xff1d2d61.toInt(), 0xfff2f0f4.toInt(), 0xffaaabb4.toInt(), true,
            ) else Palette(
                0xffe9e9f0.toInt(), 0xffffffff.toInt(), 0xffd2d3dd.toInt(), 0xffb9bac5.toInt(), 0xff4d5c92.toInt(),
                0xffffffff.toInt(), 0xff1b1b1f.toInt(), 0xff5d5e67.toInt(), false,
            )
            if (theme != "black") return palette
            return with(palette) { Palette(0xff000000.toInt(), background, key, pressed, accent, onAccent, text, hint, true) }
        }
    }
}
