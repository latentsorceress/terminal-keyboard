package org.terminalkeyboard.app

import android.view.KeyEvent
import java.util.Locale

enum class KeyType { TEXT, SPACE, ENTER, BACKSPACE, KEY_EVENT, MODIFIER, PAGE, EMOJI, SETTINGS, LAYOUT }

/** One key. [width] is in percent of the keyboard width. */
class Key(
    val type: KeyType,
    val width: Float,
    val main: String = "",
    val shifted: String = "",
    val alternates: List<String> = emptyList(),
    val keyCode: Int = 0,
    val modifier: Modifier? = null,
    val icon: Int = 0,
    /** Spoken by screen readers when [main] is not enough. */
    val description: String = main,
    /** Small character in the corner, if not the one that Shift gives. */
    val hint: String? = null,
    val style: LayoutStyle? = null,
) {
    val isLetter = type == KeyType.TEXT && main.isNotEmpty() && Character.isLetter(main.codePointAt(0))
    val repeats = type == KeyType.BACKSPACE || type == KeyType.KEY_EVENT && keyCode in REPEATING

    /** What the key types. Caps lock affects letters only, like on a PC. */
    fun text(shift: Boolean, capsLock: Boolean, locale: Locale): String = when {
        !shift && !(capsLock && isLetter) -> main
        shifted.isNotEmpty() -> shifted
        else -> main.uppercase(locale)
    }

    fun text(modifiers: Modifiers, locale: Locale): String {
        if (!modifiers.autoShift || !isLetter || modifiers.shift || modifiers.capsLock) {
            return text(modifiers.shift, modifiers.capsLock, locale)
        }
        // Not [shifted]: on some layouts that is a different letter or a digit
        return main.uppercase(locale).takeIf { it.length == main.length } ?: main
    }

    /** What a long press offers, the most likely one first: what Shift would give, or what the corner of the key shows. */
    fun choices(modifiers: Modifiers, locale: Locale): List<String> {
        val typed = text(modifiers, locale)
        val upper = isLetter && (modifiers.shift || modifiers.autoShift || modifiers.capsLock)
        val others = alternates.map { if (upper) it.uppercase(locale).takeIf { up -> up.length == it.length } ?: it else it }
        val shifted = if (typed == main) text(shift = true, capsLock = false, locale) else main
        val first = if (hint.isNullOrEmpty()) listOf(shifted) else listOf(hint, shifted)
        return (first + others).filter { it.isNotEmpty() && it != typed }.distinct()
    }

    private companion object {
        val REPEATING = setOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN,
            KeyEvent.KEYCODE_FORWARD_DEL,
        )
    }
}

/** The characters of one language, from assets/layouts. */
class KeyMap(val tag: String, tsv: String) {
    class Entry(val main: String, val shifted: String, val alternates: String)

    val entries: Map<String, Entry> = tsv.lineSequence().filter { it.isNotEmpty() }.associate { line ->
        val fields = line.split('\t')
        fields[0] to Entry(fields[1], fields[2], fields[3])
    }
    val locale: Locale = Locale.forLanguageTag(tag)
}

enum class LayoutStyle(val key: String) {
    FULL("full"), COMPACT("compact"), COMPACT_PC("compact_pc");

    /** The one after this in [styles], or null if there is no other. */
    fun next(styles: List<LayoutStyle>) = styles.getOrNull((styles.indexOf(this) + 1) % styles.size).takeIf { it != this }

    companion object {
        /** From a list of keys. All of them if it has none. */
        fun list(keys: String?): List<LayoutStyle> =
            entries.filter { it.key in keys.orEmpty().split(' ') }.ifEmpty { entries.toList() }
    }

    val isCompact get() = this != FULL
}

/**
 * Builds the 5-row PC layout, inspired by Hacker's Keyboard, the same keys in 6 rows for upright phones, a compact
 * one, and their Fn layers.
 */
object Layouts {
    /** Shown when Enter is held. The last one is under the finger. */
    val enterMenu = listOf(
        Key(KeyType.SETTINGS, 0f, icon = R.drawable.ic_settings, description = "Settings"),
        Key(KeyType.EMOJI, 0f, icon = R.drawable.ic_emoji, description = "Emoji"),
    )

    /** Shown when the space bar is held. */
    val layoutMenu = listOf(LayoutStyle.FULL to "Full", LayoutStyle.COMPACT to "Compact", LayoutStyle.COMPACT_PC to "Compact PC")
        .map { (style, name) -> Key(KeyType.LAYOUT, 0f, name, style = style) }

    /** From this screen width in dp, 14 keys fit beside each other. */
    const val WIDE_SCREEN = 600

    fun rows(
        map: KeyMap, style: LayoutStyle, functionRow: Boolean, fn: Boolean, wide: Boolean, secondPage: Boolean = false,
    ): List<List<Key>> = when {
        style.isCompact -> compact(map, style == LayoutStyle.COMPACT_PC, functionRow, fn, fn && secondPage)
        !wide -> phone(map, functionRow, fn)
        fn -> fn(map, functionRow)
        else -> main(map, functionRow)
    }

    private const val UNIT = 100f / 14
    private const val WIDE = UNIT * 1.5f
    private const val FN_KEY = 100f * 0.08035714f

    fun main(map: KeyMap, functionRow: Boolean): List<List<Key>> = buildList {
        if (functionRow) add(
            (1..12).map { functionKey(it, UNIT) } + event("Home", KeyEvent.KEYCODE_MOVE_HOME) +
                event("End", KeyEvent.KEYCODE_MOVE_END)
        )
        add(listOf(map.key("tlde", 4.5714f)) + map.keys("ae", 12, UNIT) + backspace(9.7143f))
        add(listOf(tab(UNIT)) + map.keys("ad", 12, UNIT) + map.key("bksl"))
        add(listOf(modifier("Ctrl", Modifier.CTRL, WIDE)) + map.keys("ac", 11, UNIT) + enter(WIDE))
        val extra = map.entries.getValue("lsgt").main.isNotEmpty()
        add(
            listOf(shift(if (extra) UNIT else UNIT * 2)) +
                (if (extra) listOf(map.key("lsgt")) else emptyList()) +
                map.keys("ab", 10, UNIT) + arrow(KeyEvent.KEYCODE_DPAD_UP) + shift(UNIT)
        )
        add(bottomRow(map))
    }

    fun fn(map: KeyMap, functionRow: Boolean): List<List<Key>> = buildList {
        // The same number of rows as the main layer, so that keys don't move when switching
        if (functionRow) add(
            (1..12).map { functionKey(it, UNIT) } + event("Home", KeyEvent.KEYCODE_MOVE_HOME) +
                event("End", KeyEvent.KEYCODE_MOVE_END)
        )
        add(
            listOf(event("Menu", KeyEvent.KEYCODE_MENU, WIDE)) +
                (1..4).map { functionKey(it, FN_KEY) } + pad("789/") +
                event("Home", KeyEvent.KEYCODE_MOVE_HOME, WIDE) + backspace(UNIT * 2)
        )
        add(
            listOf(tab(WIDE)) + (5..8).map { functionKey(it, FN_KEY) } + pad("456*") +
                event("End", KeyEvent.KEYCODE_MOVE_END, WIDE) + event("Ins", KeyEvent.KEYCODE_INSERT) +
                event("Del", KeyEvent.KEYCODE_FORWARD_DEL)
        )
        add(
            listOf(modifier("Ctrl", Modifier.CTRL, WIDE)) + (9..12).map { functionKey(it, FN_KEY) } +
                pad("123-") + event("PgUp", KeyEvent.KEYCODE_PAGE_UP, WIDE) + enter(UNIT * 2)
        )
        add(
            listOf(
                shift(WIDE),
                event("SyRq", KeyEvent.KEYCODE_SYSRQ, FN_KEY),
                event("ScrL", KeyEvent.KEYCODE_SCROLL_LOCK, FN_KEY),
                event("Brk", KeyEvent.KEYCODE_BREAK, FN_KEY),
                event("NumL", KeyEvent.KEYCODE_NUM_LOCK, FN_KEY),
            ) + pad("0,.+") + event("PgDn", KeyEvent.KEYCODE_PAGE_DOWN, WIDE) +
                arrow(KeyEvent.KEYCODE_DPAD_UP) + shift(UNIT)
        )
        add(bottomRow(map))
    }

    // Upright phones

    private const val PHONE = 100f / 12

    /** Every key of the PC layout, but at most 12 instead of 14 beside each other, and usually 10 or 11 letters. */
    private fun phone(map: KeyMap, functionRow: Boolean, fn: Boolean): List<List<Key>> = buildList {
        if (functionRow) add((1..12).map { functionKey(it, PHONE) })
        add(
            listOf(
                event("Esc", KeyEvent.KEYCODE_ESCAPE, PHONE), tab(PHONE), modifier("Ctrl", Modifier.CTRL, PHONE),
                modifier("Alt", Modifier.ALT, PHONE), meta(PHONE),
                if (fn) event("Menu", KeyEvent.KEYCODE_MENU, PHONE) else map.key("tlde", PHONE),
                if (fn) event("PgUp", KeyEvent.KEYCODE_PAGE_UP, PHONE) else event("Home", KeyEvent.KEYCODE_MOVE_HOME, PHONE),
                if (fn) event("PgDn", KeyEvent.KEYCODE_PAGE_DOWN, PHONE) else event("End", KeyEvent.KEYCODE_MOVE_END, PHONE),
                arrow(KeyEvent.KEYCODE_DPAD_LEFT, PHONE), arrow(KeyEvent.KEYCODE_DPAD_DOWN, PHONE),
                arrow(KeyEvent.KEYCODE_DPAD_UP, PHONE), arrow(KeyEvent.KEYCODE_DPAD_RIGHT, PHONE),
            )
        )
        val layer = modifier("Fn", Modifier.FN, PHONE * 1.5f)
        if (fn) {
            val wide = PHONE * 2
            val pad = PHONE * 1.5f
            add((1..12).map { functionKey(it, PHONE) })
            add(
                listOf(
                    event("Ins", KeyEvent.KEYCODE_INSERT, wide), event("Del", KeyEvent.KEYCODE_FORWARD_DEL, wide),
                    event("SysRq", KeyEvent.KEYCODE_SYSRQ, wide),
                ) + pad("789/", pad)
            )
            add(
                listOf(
                    event("ScrLk", KeyEvent.KEYCODE_SCROLL_LOCK, wide), event("Break", KeyEvent.KEYCODE_BREAK, wide),
                    event("NumLk", KeyEvent.KEYCODE_NUM_LOCK, wide),
                ) + pad("456*", pad)
            )
            add(listOf(shift(PHONE)) + pad(",=+-", PHONE * 1.25f) + pad("123", pad) + backspace(pad))
            add(listOf(layer, space(map, PHONE * 4.5f)) + pad("0", PHONE * 2.5f) + pad(".", pad) + enter(wide))
        } else {
            add(map.keys("ae", 12, PHONE))
            val letters = (10..12).firstNotNullOf { phoneLetters(map, it) }
            val width = 100f / letters.columns
            val (top, middle, bottom) = letters.rows.map { row -> row.map { map.key(it, width) } }
            add(top)
            add(middle)
            add(listOf(shift(width)) + bottom + backspace(width))
            val count = letters.left.size + letters.right.size
            val symbol = if (count > 6) 48f / count else 8f
            add(
                listOf(modifier("Fn", Modifier.FN, 10f)) + letters.left.map { map.key(it, symbol) } +
                    space(map, 100f - 10f - 14f - symbol * count) + letters.right.map { map.key(it, symbol) } + enter(14f)
            )
        }
    }

    /** The names of the keys in the three rows of letters, and of the symbols on both sides of the space bar. */
    private class PhoneLetters(val columns: Int, val rows: List<List<String>>, val left: List<String>, val right: List<String>)

    /**
     * The rows of letters with only [columns] keys beside each other, which makes them wider. The symbols that don't
     * fit go beside the space bar. Null if there are too many of them, or too many letters.
     */
    private fun phoneLetters(map: KeyMap, columns: Int): PhoneLetters? {
        fun names(row: String, count: Int) = (1..count).map { row + it.toString().padStart(2, '0') }
        fun main(name: String) = map.entries.getValue(name).main
        val rows = listOf(names("ad", 12), names("ac", 11) + "bksl", names("ab", 10))
        val moved = rows.zip(listOf(columns, columns, columns - 2)) { row, space ->
            // Comma and full stop belong beside the space bar. The semicolon stays beside L
            val symbols = row.filter { !map.isLetter(it) }.reversed()
                .sortedBy { if (main(it) in listOf(",", ".")) 0 else if (main(it) == ";") 2 else 1 }
            if (row.size - space > symbols.size) return null
            symbols.take(row.size - space)
        }
        // The key that European keyboards have beside the left Shift
        val extra = listOf("lsgt").filter { main(it).isNotEmpty() }
        if (moved.sumOf { it.size } + extra.size > 7) return null
        val (comma, others) = moved.flatten().sorted().partition { main(it) == "," }
        val (stop, symbols) = others.partition { main(it) == "." }
        val (top, rest) = symbols.partition { it.startsWith("ad") }
        return PhoneLetters(columns, rows.zip(moved) { row, gone -> row - gone.toSet() }, extra + top + comma, stop + rest)
    }

    // Compact

    /**
     * Only the letters of the PC layout. The digits and symbols are on the Fn layer, which is called "?123" here. Its
     * second page has the arrows and the other keys that don't type anything.
     */
    private fun compact(
        map: KeyMap, pcRow: Boolean, functionRow: Boolean, fn: Boolean, secondPage: Boolean,
    ): List<List<Key>> = buildList {
        if (functionRow) add((1..12).map { functionKey(it, 100f / 12) })
        if (pcRow) add(
            listOf(
                event("Esc", KeyEvent.KEYCODE_ESCAPE, 10f), tab(10f), modifier("Ctrl", Modifier.CTRL, 10f),
                modifier("Alt", Modifier.ALT, 10f), event("Home", KeyEvent.KEYCODE_MOVE_HOME, 10f),
                event("End", KeyEvent.KEYCODE_MOVE_END, 10f), arrow(KeyEvent.KEYCODE_DPAD_LEFT, 10f),
                arrow(KeyEvent.KEYCODE_DPAD_DOWN, 10f), arrow(KeyEvent.KEYCODE_DPAD_UP, 10f),
                arrow(KeyEvent.KEYCODE_DPAD_RIGHT, 10f),
            )
        )
        val letters = compactLetters(map)
        if (secondPage) {
            if (letters.size > 3) add("1234567890".map { symbol(it, "") })
            add((1..12).map { functionKey(it, 100f / 12) })
            add(
                listOf(
                    event("Esc", KeyEvent.KEYCODE_ESCAPE, 10f), tab(10f), modifier("Ctrl", Modifier.CTRL, 10f),
                    modifier("Alt", Modifier.ALT, 10f), meta(10f), event("PgUp", KeyEvent.KEYCODE_PAGE_UP, 10f),
                    event("Home", KeyEvent.KEYCODE_MOVE_HOME, 10f), arrow(KeyEvent.KEYCODE_DPAD_UP, 10f),
                    event("End", KeyEvent.KEYCODE_MOVE_END, 10f), event("Menu", KeyEvent.KEYCODE_MENU, 10f),
                )
            )
            add(
                listOf(
                    Key(KeyType.PAGE, 15f, "?123", description = "Symbols"), shift(15f),
                    event("Ins", KeyEvent.KEYCODE_INSERT, 10f), event("Del", KeyEvent.KEYCODE_FORWARD_DEL, 10f),
                    event("PgDn", KeyEvent.KEYCODE_PAGE_DOWN, 10f), arrow(KeyEvent.KEYCODE_DPAD_LEFT, 10f),
                    arrow(KeyEvent.KEYCODE_DPAD_DOWN, 10f), arrow(KeyEvent.KEYCODE_DPAD_RIGHT, 10f), backspace(10f),
                )
            )
        } else if (fn) {
            // As many rows as the letters have, so that the bottom row stays in place
            if (letters.size > 3) add(FRACTIONS.map { symbol(it, "") })
            add("1234567890".map { symbol(it, "") })
            add(SYMBOLS.map { (main, others) -> symbol(main, others) })
            // Shift isn't needed here: holding a symbol gives the one in its corner
            add(
                listOf(Key(KeyType.PAGE, 15f, "Fn", description = "Arrows and more keys")) +
                    MORE_SYMBOLS.map { (main, others) -> symbol(main, others) } + backspace(15f),
            )
        } else {
            addAll(letters)
        }
        val layer = modifier(if (fn) "ABC" else "?123", Modifier.FN, 15f)
        if (secondPage) add(
            listOf(
                layer, event("SysRq", KeyEvent.KEYCODE_SYSRQ, 10f), event("ScrLk", KeyEvent.KEYCODE_SCROLL_LOCK, 10f),
                space(map, 30f), event("Break", KeyEvent.KEYCODE_BREAK, 10f), event("NumLk", KeyEvent.KEYCODE_NUM_LOCK, 10f),
                enter(15f),
            )
        ) else if (fn && !pcRow) add(
            listOf(
                layer, map.punctuation(',', 10f), tab(10f), modifier("Ctrl", Modifier.CTRL, 10f),
                space(map, 20f), event("Esc", KeyEvent.KEYCODE_ESCAPE, 10f), map.punctuation('.', 10f), enter(15f),
            )
        ) else add(
            listOf(
                layer, map.punctuation(',', 10f), space(map, 50f), map.punctuation('.', 10f), enter(15f),
            )
        )
    }

    private fun compactLetters(map: KeyMap): List<List<Key>> {
        fun isLetter(name: String) = map.isLetter(name)
        fun names(row: String, count: Int, atLeast: Int = 0) =
            (1..count).map { row + it.toString().padStart(2, '0') }.toMutableList().apply {
                while (size > atLeast && !isLetter(last())) removeAt(lastIndex)
            }

        val rows = mutableListOf(names("ad", 12, 10), names("ac", 11), names("ab", 10))
        while (!isLetter(rows[2].first())) rows[2].removeAt(0)
        fun missing(): List<String> {
            val present = rows.flatten().joinToString("") { map.entries.getValue(it).main }
            return map.entries.keys.filter { name ->
                rows.none { name in it } && isLetter(name) && map.entries.getValue(name).main !in present
            }
        }
        // Armenian, Lao and Thai also have letters on the number row
        if (missing().count { it.startsWith("ae") } > 2) rows.add(0, names("ae", 12))
        val top = rows[rows.size - 3]
        val left = missing().filter { it == "tlde" }
        val right = missing() - left.toSet()

        val unit = 100f / maxOf(10f, rows.dropLast(1).maxOf { it.size }.toFloat(), rows.last().size + 2.5f)
        val keys = rows.map { row ->
            row.mapIndexed { index, name ->
                val digit = if (row === top && index < 10) "1234567890"[index].toString() else null
                // Long press for the letters that have no key of their own
                val extra = when {
                    row !== top -> emptyList()
                    index == 0 -> left
                    index == row.lastIndex -> right
                    else -> emptyList()
                }.flatMap { listOf(map.entries.getValue(it).main, map.entries.getValue(it).shifted) }.filter { it.isNotEmpty() }
                val key = map.key(name, unit)
                Key(
                    KeyType.TEXT, unit, key.main, key.shifted,
                    (listOfNotNull(digit) + extra + key.alternates).distinct(), hint = digit ?: "",
                )
            }
        }
        val side = (100f - keys.last().size * unit) / 2
        return keys.dropLast(1).map { row ->
            val margin = (100f - row.size * unit) / 2
            if (margin < 0.01f) row else listOf(Key(KeyType.TEXT, margin)) + row + Key(KeyType.TEXT, margin)
        } + listOf(listOf(shift(side)) + keys.last() + backspace(side))
    }

    /** The comma or full stop of the language. */
    private fun KeyMap.punctuation(character: Char, width: Float): Key {
        val main = if (character == ',' && locale.language in listOf("ar", "fa")) "،" else character.toString()
        val own = entries.values.firstOrNull { it.main == main }?.alternates.orEmpty()
        val others = (if (character == ',') ",;:'\"<" else "?!…>") + own
        return Key(
            KeyType.TEXT, width, main, main,
            others.map { it.toString() }.filter { it != main && !it[0].isDigit() }.distinct(), hint = "",
        )
    }

    private fun symbol(main: Char, others: String) = Key(
        KeyType.TEXT, 10f, main.toString(), others.take(1).ifEmpty { main.toString() }, others.map { it.toString() },
    )

    private const val FRACTIONS = "½¼¾²³°€£¥©"

    /** What is typed plain, then with a long press. Together they have every ASCII symbol. */
    private val SYMBOLS = listOf(
        '@' to "~", '#' to "^№", '$' to "€£¥¢₹₺₽", '%' to "‰", '&' to "|", '-' to "_–—", '+' to "=±×÷≠≈",
        '(' to "[", ')' to "]", '/' to "\\",
    )
    private val MORE_SYMBOLS = listOf(
        '*' to "`•", '"' to "{“”„«»", '\'' to "}‘’‚", ':' to "<", ';' to ">", '!' to "¡", '?' to "¿؟",
    )
    private val MARKS = listOf(Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt())

    private fun space(map: KeyMap, width: Float) = Key(
        KeyType.SPACE, width, " ", map.entries.getValue("space").shifted.ifEmpty { " " }, description = "Space",
    )

    private fun bottomRow(map: KeyMap) = listOf(
        event("Esc", KeyEvent.KEYCODE_ESCAPE, WIDE),
        modifier("Alt", Modifier.ALT, UNIT),
        meta(UNIT),
        space(map, UNIT * 6.5f),
        modifier("Fn", Modifier.FN, UNIT),
        arrow(KeyEvent.KEYCODE_DPAD_LEFT), arrow(KeyEvent.KEYCODE_DPAD_DOWN), arrow(KeyEvent.KEYCODE_DPAD_RIGHT),
    )

    private fun meta(width: Float) =
        Key(KeyType.MODIFIER, width, modifier = Modifier.META, icon = R.drawable.ic_meta, description = "Meta")

    private fun KeyMap.isLetter(name: String) = entries.getValue(name).main.firstOrNull()?.let {
        it.isLetter() || Character.getType(it) in MARKS
    } == true

    private fun KeyMap.keys(row: String, count: Int, width: Float): List<Key> =
        (1..count).map { key(row + it.toString().padStart(2, '0'), width) }

    private fun KeyMap.key(name: String, width: Float = UNIT): Key {
        val entry = entries.getValue(name)
        val letter = entry.main.isNotEmpty() && Character.isLetter(entry.main.codePointAt(0))
        val alternates = entry.alternates.codePoints().toArray().map { String(Character.toChars(it)) }
            // The digits on letters were for layouts without a number row
            .filter { it != entry.main && !(letter && it[0].isDigit()) }.distinct()
        return Key(KeyType.TEXT, width, entry.main, entry.shifted, alternates)
    }

    private fun pad(characters: String, width: Float = FN_KEY) =
        characters.map { Key(KeyType.TEXT, width, it.toString(), it.toString()) }
    private fun functionKey(number: Int, width: Float) = event("F$number", KeyEvent.KEYCODE_F1 + number - 1, width)
    private fun event(label: String, code: Int, width: Float = UNIT) =
        Key(KeyType.KEY_EVENT, width, label, keyCode = code)

    private fun modifier(label: String, modifier: Modifier, width: Float) =
        Key(KeyType.MODIFIER, width, label, modifier = modifier)

    private fun shift(width: Float) =
        Key(KeyType.MODIFIER, width, modifier = Modifier.SHIFT, icon = R.drawable.ic_shift, description = "Shift")

    private fun tab(width: Float) =
        Key(KeyType.KEY_EVENT, width, keyCode = KeyEvent.KEYCODE_TAB, icon = R.drawable.ic_tab, description = "Tab")

    private fun enter(width: Float) =
        Key(KeyType.ENTER, width, icon = R.drawable.ic_enter, description = "Enter")

    private fun backspace(width: Float) =
        Key(KeyType.BACKSPACE, width, icon = R.drawable.ic_backspace, description = "Backspace")

    private fun arrow(code: Int, width: Float = UNIT) = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> R.drawable.ic_up to "Up"
        KeyEvent.KEYCODE_DPAD_DOWN -> R.drawable.ic_down to "Down"
        KeyEvent.KEYCODE_DPAD_LEFT -> R.drawable.ic_left to "Left"
        else -> R.drawable.ic_right to "Right"
    }.let { (icon, name) -> Key(KeyType.KEY_EVENT, width, keyCode = code, icon = icon, description = name) }
}
