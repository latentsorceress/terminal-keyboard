package org.terminalkeyboard.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.random.asJavaRandom

class LogicTest {
    private val assets = File("src/main/assets")
    private fun map(tag: String) = KeyMap(tag, File(assets, "layouts/$tag.tsv").readText())
    private fun words(name: String) = File(assets, "words/$name.tsv").useLines { lines ->
        WordList(WordList.parse(lines), Locale.forLanguageTag(name))
    }

    private fun emojiNames(vararg languages: String) = EmojiNames(languages.map { File(assets, "emoji_names/$it.tsv").readLines() })

    @Test fun findsEmoji() {
        val english = emojiNames("en")
        for ((typed, emoji) in listOf("fire" to "🔥", "Dog" to "🐕", "red heart" to "❤️", "thumbs u" to "👍", "germ" to "🇩🇪", "pizz" to "🍕")) {
            assertTrue("$typed: ${english.search(typed).take(5)}", emoji in english.search(typed).take(3))
        }
        // Search words that aren't in the name, in any order
        assertTrue("🔥" in english.search("lit"))
        assertEquals(english.search("cat face").toSet(), english.search("face cat").toSet())
        assertTrue(english.search("heart").indexOf("❤️") < english.search("heart").indexOf("😍"))
        assertEquals(emptyList<String>(), english.search("qqzz"))
        assertEquals(emptyList<String>(), english.search(" "))
    }

    @Test fun findsEmojiInOtherLanguages() {
        val german = emojiNames("de", "en")
        assertTrue("❤️" in german.search("herz"))
        assertTrue("🔥" in german.search("fire"))
        assertEquals(german.search("herz").distinct(), german.search("herz"))
        // Without the accents
        assertTrue("🎂" in emojiNames("fr").search("gateau"))
    }

    @Test fun everyLayoutHasEmojiNames() {
        for (file in File(assets, "layouts").list()!!) {
            val language = map(file.removeSuffix(".tsv")).locale.language
            assertTrue(language, File(assets, "emoji_names/$language.tsv").exists())
        }
    }

    @Test fun everyLayoutFillsEveryRow() {
        val files = File(assets, "layouts").list()!!
        assertEquals(42, files.size)
        for (file in files) for (functionRow in listOf(true, false)) {
            val map = map(file.removeSuffix(".tsv"))
            val main = Layouts.main(map, functionRow)
            val fn = Layouts.fn(map, functionRow)
            assertEquals(main.size, fn.size)
            for (row in main + fn) assertEquals("$file ${row.map { it.main }}", 100f, row.sumOf { it.width.toDouble() }.toFloat(), 0.05f)
        }
    }

    @Test fun phoneLayoutHasEveryKeyOfThePcLayout() {
        fun id(key: Key) = if (key.type == KeyType.TEXT) key.main + key.shifted else "${key.type} ${key.keyCode} ${key.modifier}"
        for (file in File(assets, "layouts").list()!!) for (functionRow in listOf(true, false)) {
            val map = map(file.removeSuffix(".tsv"))
            val phone = listOf(false, true).map { Layouts.rows(map, LayoutStyle.FULL, functionRow, it, wide = false) }
            assertEquals(phone[0].size, phone[1].size)
            for (row in phone.flatten()) assertEquals("$file ${row.map { it.main }}", 100f, row.sumOf { it.width.toDouble() }.toFloat(), 0.05f)
            val main = phone[0].flatten().map(::id).toSet()
            for (key in Layouts.main(map, false).flatten()) assertTrue("$file ${id(key)}", key.main.isEmpty() && key.type == KeyType.TEXT || id(key) in main)
            val all = main + phone[1].flatten().map(::id)
            for (key in Layouts.fn(map, false).flatten()) assertTrue("$file ${id(key)}", id(key) in all)
        }
    }

    @Test fun keysAreInTheirPlaces() {
        fun rows(language: String, wide: Boolean = false) =
            Layouts.rows(map(language), LayoutStyle.FULL, false, false, wide).map { row -> row.joinToString(" ") { it.description } }
        assertEquals(
            listOf(
                "Esc Tab Ctrl Alt Meta ` Home End Left Down Up Right", "1 2 3 4 5 6 7 8 9 0 - =", "q w e r t y u i o p",
                "a s d f g h j k l ;", "Shift z x c v b n m / Backspace", "Fn [ ] , Space . ' \\ Enter",
            ), rows("en"),
        )
        assertEquals(
            listOf(
                "` 1 2 3 4 5 6 7 8 9 0 - = Backspace", "Tab q w e r t y u i o p [ ] \\", "Ctrl a s d f g h j k l ; ' Enter",
                "Shift z x c v b n m , . / Up Shift", "Esc Alt Meta Space Fn Left Down Right",
            ), rows("en", wide = true),
        )
        assertEquals("Fn \\ [ ] , Space . ' # Enter", rows("en-GB").last())
        // Letters need the space
        assertEquals("q w e r t z u i o p ü", rows("de")[2])
    }

    @Test fun switchesOnlyBetweenChosenLayouts() {
        assertEquals(LayoutStyle.entries.toList(), LayoutStyle.list(null))
        assertEquals(LayoutStyle.entries.toList(), LayoutStyle.list("unknown"))
        val two = LayoutStyle.list("compact full")
        assertEquals(listOf(LayoutStyle.FULL, LayoutStyle.COMPACT), two)
        assertEquals(LayoutStyle.COMPACT, LayoutStyle.FULL.next(two))
        assertEquals(LayoutStyle.FULL, LayoutStyle.COMPACT.next(two))
        assertEquals(null, LayoutStyle.COMPACT_PC.next(LayoutStyle.list("compact_pc")))
    }

    @Test fun findsWordsToAdd() {
        fun find(text: String, isEnglish: Boolean = true) = NewWord.find(text, isEnglish)?.let { "${it.word} ${it.isFinished}" }
        assertEquals("Zofiq false", find("ask Zofiq"))
        assertEquals("Zofiq true", find("ask Zofiq "))
        assertEquals("Zofiq true", find("(ask Zofiq). "))
        assertEquals("Zofiq false", find("Zofiq's"))
        assertEquals("amour false", find("l'amour", isEnglish = false))
        for (other in listOf("", " ", "a", "src/blorp", "x86", "--blorp", "me@blorp", "blorp  ")) assertEquals(other, null, find(other))
        val words = words("en-US")
        assertTrue(words.hasStart("keybo"))
        assertTrue(words.hasStart("keyboard"))
        assertFalse(words.hasStart("keyblorp"))
    }

    @Test fun offersToPasteOnlyWhatFits() {
        val clip = ClipboardHistory.Clip(" https://example.com\n next ", 1_000_000, false)
        assertEquals("https://example.com next", ClipboardHistory.preview(clip))
        assertEquals("••••••••", ClipboardHistory.preview(clip.copy(text = "hunter2", isPassword = true)))
        assertEquals("•••••••• GitLab", ClipboardHistory.preview(clip.copy(text = "hunter2", isPassword = true, name = "GitLab")))
        assertTrue(ClipboardHistory.isRecent(clip, 1_000_000 + 170_000))
        assertFalse(ClipboardHistory.isRecent(clip, 1_000_000 + 180_000))
        for (number in listOf("123456", "+49 (30) 1234", "12:30", "2026-12-27")) assertTrue(ClipboardHistory.isNumber(number))
        for (other in listOf("a1", "", "-", "hello")) assertFalse(ClipboardHistory.isNumber(other))
    }

    @Test fun personalDictionaryTakesWordsOnly() {
        assertEquals("GitHub", Settings.dictionaryWord(" GitHub "))
        assertEquals("y'all", Settings.dictionaryWord("y’all"))
        for (bad in listOf("", " ", "two words", "a1", "'", "x\ny")) assertEquals(null, Settings.dictionaryWord(bad))
    }

    @Test fun longPressStartsWithTheShiftCharacter() {
        val m = Modifiers()
        val keys = Layouts.rows(map("en"), LayoutStyle.FULL, false, false, wide = false).flatten()
        fun hold(main: String, from: List<Key> = keys) = from.first { it.main == main }.choices(m, Locale.US)
        for (key in Layouts.main(map("en"), false).flatten()) if (key.type == KeyType.TEXT && key.main.isNotEmpty()) {
            assertEquals(key.shifted, key.choices(m, Locale.US).first())
        }
        assertEquals(listOf("!", "¡", "¹"), hold("1").take(3))
        assertEquals(listOf("E", "é"), hold("e").take(2))
        // The compact layout shows a digit in the corner, so that comes first
        assertEquals(listOf("3", "E", "é"), hold("e", Layouts.rows(map("en"), LayoutStyle.COMPACT, false, false, wide = false).flatten()).take(3))
        m.autoShift = true
        assertEquals("!", hold("1").first())
        assertEquals(listOf("e", "É"), hold("e").take(2))
        m.press(Modifier.SHIFT)
        assertEquals("1", hold("1").first())
    }

    @Test fun compactLayoutsAreCompleteAndFillEveryRow() {
        val ascii = ('!'..'~').filter { !it.isLetterOrDigit() }.map { it.toString() }
        for (file in File(assets, "layouts").list()!!) for (style in listOf(LayoutStyle.COMPACT, LayoutStyle.COMPACT_PC)) {
            val map = map(file.removeSuffix(".tsv"))
            val main = Layouts.rows(map, style, false, fn = false, wide = false)
            val fn = Layouts.rows(map, style, false, fn = true, wide = false)
            val second = Layouts.rows(map, style, false, fn = true, wide = false, secondPage = true)
            assertEquals(file, main.size, fn.size)
            assertEquals(file, main.size, second.size)
            val codes = second.flatten().map { it.keyCode to it.modifier }
            for (key in (Layouts.main(map, true) + Layouts.fn(map, false)).flatten()) if (key.type == KeyType.KEY_EVENT || key.type == KeyType.MODIFIER) {
                assertTrue("$file ${key.description}", key.keyCode to key.modifier in codes)
            }
            for (row in main + fn + second) assertEquals("$file ${row.map { it.main }}", 100f, row.sumOf { it.width.toDouble() }.toFloat(), 0.05f)
            fun typed(rows: List<List<Key>>) = rows.flatten().filter { it.type == KeyType.TEXT }
                .flatMap { it.alternates + it.main + it.shifted }.toSet()
            for (entry in map.entries.values) if (entry.main.isNotEmpty() && entry.main[0].isLetter()) {
                assertTrue("$file ${entry.main}", entry.main in typed(main))
                if (entry.shifted.isNotEmpty() && entry.shifted[0].isLetter()) {
                    assertTrue("$file ${entry.shifted}", entry.shifted in typed(main))
                }
            }
            for (symbol in ascii) assertTrue("$file $symbol", symbol in typed(fn))
            for (digit in 0..9) assertTrue("$file $digit", digit.toString() in typed(main))
        }
    }

    @Test fun automaticCapitalsOnlyAffectLetters() {
        val m = Modifiers().apply { autoShift = true }
        fun type(tag: String, main: String) = Layouts.main(map(tag), false).flatten().first { it.main == main }
            .text(m, Locale.forLanguageTag(tag))
        assertEquals("A", type("en", "a"))
        assertEquals("1", type("en", "1"))
        assertEquals("'", type("en", "'"))
        assertEquals("É", type("fr", "é"))
        assertEquals("ß", type("de", "ß"))
        assertEquals("İ", type("tr", "i"))
        assertEquals("ش", type("ar", "ش"))
    }

    @Test fun secondPageStaysForCtrlAndEndsWithTheLayer() {
        val m = Modifiers().apply { layerKey = true }
        fun tap(modifier: Modifier) { m.press(modifier); m.release(modifier, 1000) }
        tap(Modifier.FN)
        assertFalse(m.secondPage)
        m.turnPage()
        tap(Modifier.CTRL)
        assertTrue(m.secondPage && m.isActive(Modifier.CTRL))
        m.keyUsed()
        assertTrue(m.secondPage)
        assertFalse(m.isActive(Modifier.CTRL))
        tap(Modifier.FN)
        assertFalse(m.secondPage || m.isActive(Modifier.FN))
        tap(Modifier.FN) // starts with the symbols again
        assertFalse(m.secondPage)
        // Holding ?123 while using the page goes back to the letters
        tap(Modifier.FN)
        m.press(Modifier.FN); m.turnPage()
        assertTrue(m.secondPage)
        m.release(Modifier.FN, 2000)
        assertFalse(m.secondPage || m.isActive(Modifier.FN))
    }

    @Test fun symbolLayerStaysUntilTappedAgain() {
        val m = Modifiers().apply { layerKey = true }
        fun tap(modifier: Modifier) { m.press(modifier); m.release(modifier, 1000) }
        tap(Modifier.FN)
        m.keyUsed(); m.keyUsed()
        assertTrue(m.isActive(Modifier.FN))
        tap(Modifier.CTRL)
        assertFalse(m.isActive(Modifier.FN))
        assertTrue(m.isActive(Modifier.CTRL))
        tap(Modifier.FN); tap(Modifier.FN)
        assertFalse(m.isActive(Modifier.FN))
    }

    @Test fun doubleSpace() {
        assertTrue(DoubleSpace.applies("lo "))
        assertTrue(DoubleSpace.applies("a) "))
        for (text in listOf("", " ", "o. ", "a, ", "a  ", "ab", "\n ")) assertFalse(text, DoubleSpace.applies(text))
    }

    @Test fun englishFixes() {
        fun fix(text: String) = EnglishFixes.find(text)?.let { text.removeSuffix(it.old) + it.new } ?: text
        for ((typed, fixed) in mapOf(
            "Ok now i" to "Ok now I", "i" to "I", "so do i." to "so do I.", "(i" to "(I", "i'm" to "I'm", "im" to "I'm",
            "this isnt" to "this isn't", "Isnt" to "Isn't", "DONT" to "DON'T", "ive" to "I've", "Im" to "I'm", "cant!" to "can't!",
            "at 5 oclock" to "at 5 o'clock", "Alot" to "A lot",
        )) assertEquals(fixed, fix(typed))
        for (text in listOf("its", "well", "were", "lets", "i.e.", "wi-fi", "and/i", "x.i", "IM", "I", "isn't", "", " ", "hi", "i ")) {
            assertEquals(text, fix(text))
        }
    }

    @Test fun typos() {
        fun fixer(words: String, layout: String) =
            TypoFixer(words(words), KnownWords(File(assets, "known/$words.bin").readBytes()), map(layout))
        val english = fixer("en-US", "en")
        fun fix(text: String, fixer: TypoFixer = english, kept: String = "") =
            fixer.find(text) { it == kept }?.let { text.removeSuffix(it.old) + it.new } ?: text
        for ((typed, fixed) in mapOf(
            "teh" to "the", "Teh" to "The", "and wehn" to "and when", "becuase" to "because", "recieve!" to "receive!",
            "the keybord" to "the keyboard", "so realy" to "so really", "definately" to "definitely", "(freind)" to "(friend)", "hte" to "the", "crytpo" to "crypto", "githbu" to "GitHub",
        )) assertEquals(fixed, fix(typed))
        for (text in listOf(
            "qwe", "cdd", "selfie", "app", "covid", "careen", "senna", "json", "backend", "hehe", "with Zofiq", "with Jhon", "iPhoen", "TEH", "~/teh", "teh.txt", "--teh",
            "x_teh", "teh ", "teh1", "@teh", "word's", "qwrtzx", "", "ls", "cd",
        )) assertEquals(text, fix(text))
        assertEquals("teh", fix("teh", kept = "teh"))
        assertEquals("nicht", fix("nihct", fixer("de", "de")))
        assertEquals("который", fix("котоырй", fixer("ru", "ru")))
        for (file in File(assets, "words").list()!!) assertTrue(file, File(assets, "known/" + file.replace("tsv", "bin")).exists())
    }

    /** Simulated fingers that often hit the key beside the right one. */
    @Test fun slipsAreCorrected() {
        val words = words("en-US")
        val known = KnownWords(File(assets, "known/en-US.bin").readBytes())
        val fixer = TypoFixer(words, known, map("en"))
        val centers = centers("en")
        fun touch(word: String, sigma: Double, random: java.util.Random): Pair<String, Aim?> {
            val keys = TypedKeys()
            val text = word.map { letter ->
                val center = centers.getValue(letter)
                val x = center.x + (random.nextGaussian() * sigma).toFloat()
                val y = center.y + (random.nextGaussian() * sigma * 0.8).toFloat()
                val hit = centers.minBy { (_, c) -> hypot(c.x - x, c.y - y) }.key
                keys.add(hit.toString(), SwipeDecoder.Point(x, y))
                hit
            }.joinToString("")
            return text to keys.aim(text, "", centers, Locale.ENGLISH)
        }
        val random = java.util.Random(5)
        val common = (0 until words.size).filter { words.word(it).length > 2 && words.word(it).all { c -> c in 'a'..'z' } }
            .sortedByDescending { words.frequency(it) }.take(3000).map { words.word(it) }
        val slips = common.map { it to touch(it, 0.32, random) }.filter { (word, typed) -> typed.first != word && !words.contains(typed.first) && typed.first !in known }
        val fixed = slips.map { (word, typed) -> word to fixer.find(typed.first, { _, _ -> typed.second }) { false }?.new }
        val right = fixed.count { it.first == it.second } * 100 / slips.size
        val wrong = fixed.count { it.second != null && it.first != it.second } * 100 / slips.size
        println("slips: ${slips.size}, right $right%, wrong $wrong%")
        assertTrue("right $right%", right > 60)
        assertTrue("wrong $wrong%", wrong < 12)

        // K near O and E near R
        val keys = TypedKeys()
        fun between(hit: Char, meant: Char) = centers.getValue(hit).let { a -> centers.getValue(meant).let { b -> SwipeDecoder.Point(a.x * 0.7f + b.x * 0.3f, a.y * 0.7f + b.y * 0.3f) } }
        keys.add("f", centers['f']); keys.add("k", between('k', 'o')); keys.add("e", between('e', 'r'))
        assertEquals("for", fixer.find("fke", { word, end -> keys.aim(word, end, centers, Locale.ENGLISH) }) { false }?.new)
        assertEquals("for", fixer.suggest("fke", null, 3).first())
        assertEquals(null, keys.aim("fk", "", centers, Locale.ENGLISH))
        keys.removeLast()
        assertTrue(keys.aim("fk", "", centers, Locale.ENGLISH) != null)
    }

    @Test fun passwordsAreNamedAfterTheirLabel() {
        fun name(label: String?) = ClipboardHistory.nameFrom(label, "hunter2")
        assertEquals("GitHub", name(" GitHub "))
        assertEquals("Home router admin", name("Home\nrouter  admin"))
        for (label in listOf(null, "", " ", "Password", "TEXT", "•••", "it is hunter2", "HUNTER2")) assertEquals(null, name(label))
    }

    @Test fun clipboardExpires() {
        val now = 1_000_000_000L
        fun clip(age: Long, pinned: Boolean = false) = ClipboardHistory.Clip("$age", now - age, pinned)
        val fresh = listOf(clip(0), clip(59_999), clip(-1_000))
        val pinned = clip(90_000_000, true)
        assertEquals(fresh + pinned, ClipboardHistory.unexpired(fresh + clip(60_000) + pinned + clip(-90_000), now, 60_000, 30_000))
        fun password(age: Long) = clip(age).copy(isPassword = true)
        assertEquals(listOf(password(29_999), clip(30_000)),
            ClipboardHistory.unexpired(listOf(password(29_999), password(30_000), clip(30_000)), now, 60_000, 30_000))
        assertEquals(listOf(30, 60, 90), Settings.PASSWORD_SECONDS)
        assertTrue(Settings.CLIPBOARD_MINUTES.all { it > 0 })
        assertEquals(listOf("1 minute", "30 minutes", "1 hour", "24 hours"), listOf(1, 30, 60, 1440).map(Settings::duration))
    }

    @Test fun resizing() {
        val limits = KeyboardSize.limits(landscape = false, screen = 800f, rows = 5)
        val start = KeyboardSize(50f)
        fun drag(from: KeyboardSize, edge: KeyboardSize.Edge, x: Float, y: Float) = from.drag(edge, x, y, 5, limits)
        assertEquals(60f, drag(start, KeyboardSize.Edge.TOP, 0f, -50f).rowHeight)
        assertEquals(34f, drag(start, KeyboardSize.Edge.TOP, 0f, 900f).rowHeight)
        assertEquals(80f, drag(start, KeyboardSize.Edge.TOP, 0f, -900f).rowHeight)
        val narrow = drag(start, KeyboardSize.Edge.LEFT, 0.3f, 0f)
        assertEquals(0.3f, narrow.left)
        assertEquals(0.15f, drag(narrow, KeyboardSize.Edge.RIGHT, -0.9f, 0f).right, 0.001f)
        assertEquals(0f, drag(narrow, KeyboardSize.Edge.LEFT, -0.29f, 0f).left)
        // The highest keyboard leaves room for the app, also with every row on a small landscape screen
        for (rows in 4..7) for (landscape in listOf(true, false)) {
            val range = KeyboardSize.limits(landscape, 360f, rows)
            assertTrue(range.start <= range.endInclusive)
        }
    }

    @Test fun shiftAndCapsLock() {
        val keys = Layouts.main(map("en"), false).flatten()
        val one = keys.first { it.main == "1" }
        val a = keys.first { it.main == "a" }
        assertEquals("!", one.text(shift = true, capsLock = false, Locale.US))
        assertEquals("1", one.text(shift = false, capsLock = true, Locale.US))
        assertEquals("A", a.text(shift = false, capsLock = true, Locale.US))
    }

    @Test fun modifiersApplyOnceLockAndChord() {
        val m = Modifiers()
        fun tap(time: Long) { m.press(Modifier.CTRL); m.release(Modifier.CTRL, time) }
        tap(1000)
        assertTrue(m.isActive(Modifier.CTRL))
        m.keyUsed()
        assertFalse(m.isActive(Modifier.CTRL))
        tap(2000); tap(2200)
        m.keyUsed()
        assertTrue(m.isLocked(Modifier.CTRL))
        tap(2300)
        assertFalse(m.isActive(Modifier.CTRL))
        m.press(Modifier.CTRL)
        m.keyUsed()
        assertTrue(m.isActive(Modifier.CTRL))
        m.release(Modifier.CTRL, 9000)
        assertFalse(m.isActive(Modifier.CTRL))
        // Tapping an automatic shift turns it off, a double tap is caps lock
        m.autoShift = true
        m.press(Modifier.SHIFT); m.release(Modifier.SHIFT, 10000)
        assertFalse(m.isActive(Modifier.SHIFT))
        m.press(Modifier.SHIFT); m.release(Modifier.SHIFT, 10100)
        assertTrue(m.capsLock)
    }

    @Test fun deadKeys() {
        val d = DeadKeys()
        assertEquals("", d.add("\u0301"))
        assertEquals("é", d.add("e"))
        d.add("\u0302")
        assertEquals("^", d.add(" "))
        assertEquals("x", d.add("x"))
    }

    @Test fun suggestions() {
        val words = words("en-US")
        assertTrue("keyboard" in words.suggest("keyb"))
        assertEquals("the", words.suggest("teh").first())
        assertEquals("Hello", words.suggest("Helo").first())
        assertEquals("I", words.suggest("i").first())
        assertTrue(WordList.isOneTypoApart("wrld", "world"))
        assertFalse(WordList.isOneTypoApart("word", "world".reversed()))
    }

    /** Simulated swipes: rounded corners and a finger that misses keys. */
    @Test fun swipesFindCommonWords() {
        swipesFindCommonWords(LayoutStyle.FULL, wide = true)
        swipesFindCommonWords(LayoutStyle.FULL)
        swipesFindCommonWords(LayoutStyle.COMPACT)
    }

    private fun swipesFindCommonWords(style: LayoutStyle, wide: Boolean = false) {
        val words = words("en-US")
        val centers = centers("en", style, wide)
        val decoder = SwipeDecoder(words, centers)
        val common = (0 until words.size).filter { words.word(it).length > 2 && words.word(it).all { c -> c in 'a'..'z' } }
            .sortedByDescending { words.frequency(it) }.take(2000).map { words.word(it) }
        for (noise in listOf(0.0, 0.2, 0.35)) {
            val ranks = common.indices.toList().parallelStream().map { index ->
                val (xs, ys) = swipe(common[index], centers, noise, Random(index))
                decoder.decode(xs, ys).indexOfFirst { it.equals(common[index], true) }
            }.toList()
            val first = ranks.count { it == 0 }
            val listed = ranks.count { it >= 0 }
            println("$style wide=$wide noise $noise: first ${first / 20.0}%, listed ${listed / 20.0}%")
            if (noise < 0.3) assertTrue("listed $listed at $noise", listed > 1800)
        }
    }

    @Test fun backupsKeepOnlyUsableValues() {
        assertEquals("yellow", Backup.valid("theme", "yellow"))
        assertEquals(null, Backup.valid("theme", "pink"))
        assertEquals("manager", Backup.valid("logins", "manager"))
        assertEquals(null, Backup.valid("logins", "none"))
        assertEquals(false, Backup.valid("swipe", false))
        assertEquals(null, Backup.valid("swipe", "no"))
        assertEquals(80, Backup.valid("row_height", 5000))
        assertEquals(0.25f, Backup.valid("space_left_landscape", 0.25))
        assertEquals(10, Backup.valid("key_spacing_compact_landscape", 99))
        assertEquals(60, Backup.valid("clipboard_minutes", 60))
        assertEquals(null, Backup.valid("clipboard_minutes", 100_000))
        assertEquals("don't\nnaïve", Backup.valid("dictionary_en", "don’t\n\ntwo words\nnaïve"))
        assertEquals(null, Backup.valid("recent_emoji", "🎉"))
        assertEquals(null, Backup.valid("something_new", 1))
    }

    @Test fun findsTheButtonOfThePasswordManager() {
        assertEquals(1, Autofill.managerIndex(listOf(false, true, false)))
        assertEquals(2, Autofill.managerIndex(listOf(false, false, false)))
        assertEquals(0, Autofill.managerIndex(listOf(false)))
    }

    /** Straight lines from key to key must give exactly the word, also for long and rare ones. */
    @Test fun cleanSwipesFindLongWords() {
        val centers = centers("en")
        val words = words("en-US")
        val decoder = SwipeDecoder(words, centers)
        for (word in listOf("keyboard", "terminal", "computer", "language", "different", "something", "beautiful")) {
            val points = word.map { centers.getValue(it) }
            val found = decoder.decode(FloatArray(points.size) { points[it].x }, FloatArray(points.size) { points[it].y })
            println("$word: $found")
            assertEquals(word, found.firstOrNull())
        }
    }

    private fun centers(tag: String, style: LayoutStyle = LayoutStyle.FULL, wide: Boolean = false): Map<Char, SwipeDecoder.Point> = buildMap {
        val rows = Layouts.rows(map(tag), style, false, false, wide)
        val unit = rows.flatten().first { it.isLetter }.width
        rows.forEachIndexed { row, keys ->
            var x = 0f
            for (key in keys) {
                if (key.isLetter) put(key.main[0], SwipeDecoder.Point((x + key.width / 2) / unit, row.toFloat()))
                x += key.width
            }
        }
    }

    private fun swipe(word: String, centers: Map<Char, SwipeDecoder.Point>, noise: Double, random: Random): Pair<FloatArray, FloatArray> {
        val gauss = random.asJavaRandom()
        val points = word.map { centers.getValue(it) }.map { floatArrayOf(it.x + (gauss.nextGaussian() * noise).toFloat(), it.y + (gauss.nextGaussian() * noise).toFloat()) }
        val dense = mutableListOf(points[0])
        for (i in 1 until points.size) {
            val (a, b) = points[i - 1] to points[i]
            val steps = (hypot(a[0] - b[0], a[1] - b[1]) * 8).toInt() + 1
            for (s in 1..steps) dense += floatArrayOf(a[0] + (b[0] - a[0]) * s / steps, a[1] + (b[1] - a[1]) * s / steps)
        }
        fun smooth(axis: Int) = FloatArray(dense.size) { i ->
            val radius = minOf(3, i, dense.size - 1 - i)
            dense.subList(i - radius, i + radius + 1).map { it[axis] }.average().toFloat()
        }
        return smooth(0) to smooth(1)
    }
}
