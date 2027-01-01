package org.terminalkeyboard.app

import android.app.KeyguardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.UserDictionary
import android.text.InputType
import android.text.TextUtils
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.annotation.RequiresApi
import org.terminalkeyboard.app.VoiceInput.Companion.choose
import java.util.concurrent.Executors
import kotlin.math.abs

class KeyboardService : InputMethodService(), KeyboardView.Listener, SharedPreferences.OnSharedPreferenceChangeListener {
    private lateinit var settings: Settings
    private lateinit var clipboard: ClipboardHistory
    private lateinit var map: KeyMap
    private var root: Root? = null
    private val modifiers = Modifiers()
    private val deadKeys = DeadKeys()
    private val main = Handler(Looper.getMainLooper())
    private val background = Executors.newSingleThreadExecutor()
    private val suggesting = Executors.newSingleThreadExecutor()
    @Volatile private var suggestionRequest = 0
    private var words: WordList? = null
    private var typos: TypoFixer? = null
    private var wordsFor: String? = null
    private var decoder: SwipeDecoder? = null
    private var decoderFor: Any? = null
    private var fnShown = false
    private var secondPageShown = false

    /** A swipe made while the words were still loading. */
    private var waitingSwipe: Pair<FloatArray, FloatArray>? = null

    /** The word that was just swiped, while it can still be replaced or removed as a whole. */
    private var swiped: String? = null

    /** A suggestion was picked and followed by a space, which punctuation should replace. */
    private var spaceAdded = false

    /** When the space bar was pressed, if nothing else was since. */
    private var lastSpace = 0L

    /** What was just corrected, and what was typed. Backspace undoes it. */
    private var undo: Fix? = null

    /** A word that isn't corrected again, because its correction was undone. */
    private var keptWord: String? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        settings.preferences.registerOnSharedPreferenceChangeListener(this)
        clipboard = ClipboardHistory(this, settings)
        clipboard.onChange = {
            clipboardPanel?.refresh()
            offerPaste()
        }
        clipboard.start()
        ResizeRequest.onRequest = { if (isInputViewShown) startResizing() }
        loadMap()
    }

    override fun onDestroy() {
        settings.preferences.unregisterOnSharedPreferenceChangeListener(this)
        clipboard.stop()
        ResizeRequest.onRequest = {}
        main.removeCallbacksAndMessages(null)
        background.shutdownNow()
        suggesting.shutdownNow()
        super.onDestroy()
    }

    // Views

    override fun onCreateInputView(): View {
        emojiSearch = null
        val palette = Palette.of(this, settings.theme)
        val keyboard = KeyboardView(this, palette, modifiers, this)
        val toolbar = Toolbar(
            this, palette, ::showClipboard, ::nextLayout, ::startVoice, ::pickSuggestion, ::addWord, ::pasteOffered,
            clipboard::stopOffering,
        )
        root = Root(this, palette, toolbar, keyboard)
        window.window?.let {
            it.navigationBarColor = palette.background
            androidx.core.view.WindowCompat.getInsetsController(it, it.decorView).isAppearanceLightNavigationBars =
                !palette.dark
        }
        keyboard.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> main.post(::prepareSwiping) }
        configure()
        return root!!
    }

    override fun onEvaluateFullscreenMode() = false

    private fun configure() {
        val view = root?.keyboard ?: return
        val metrics = resources.displayMetrics
        val functionRow = settings[Settings.Option.FUNCTION_ROW]
        modifiers.layerKey = settings.style.isCompact
        fnShown = modifiers.isActive(Modifier.FN)
        secondPageShown = modifiers.secondPage
        val rows = Layouts.rows(map, settings.style, functionRow, fnShown, isWide, secondPageShown)
        view.rows = rows
        showSize(size(rows.size))
        view.locale = map.locale
        view.style = settings.style
        view.styles = settings.styles
        view.spacing = settings.keySpacing(settings.style, isLandscape) * metrics.density
        view.vibrate = settings[Settings.Option.VIBRATE]
        view.spaceLabel = Settings.layoutName(map.tag)
        root?.toolbar?.setButtons(settings[Settings.Option.CLIPBOARD], settings.layouts.size > 1)
        updateSwiping()
        view.requestLayout()
    }

    override fun onSharedPreferenceChanged(preferences: SharedPreferences?, key: String?) {
        if (key == "recent_emoji" || key == "voice") return
        if (key != null && key.startsWith(Settings.DICTIONARY)) return readWords()
        if (key == "clipboard_minutes" || key == "password_seconds") return clipboard.expire()
        if (key == "layout" || key == "layouts") loadMap()
        if (root == null) return
        if (key == "theme") setInputView(onCreateInputView()) else configure()
    }

    // Size

    private val isWide get() = resources.configuration.screenWidthDp >= Layouts.WIDE_SCREEN
    private val isLandscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    private val screenHeight get() = resources.displayMetrics.run { heightPixels / density }

    private fun size(rows: Int) = settings.size(isLandscape, KeyboardSize.default(isLandscape, screenHeight, rows)).let {
        it.copy(rowHeight = it.rowHeight.coerceIn(KeyboardSize.limits(isLandscape, screenHeight, rows)))
    }

    private fun showSize(size: KeyboardSize) {
        val root = root ?: return
        root.keyboard.rowHeight = size.rowHeight * resources.displayMetrics.density
        root.emptyLeft = size.left
        root.emptyRight = size.right
        root.updatePadding()
    }

    private fun startResizing() {
        ResizeRequest.clear()
        val root = root ?: return
        if (root.isResizing) return
        closePanel()
        val palette = Palette.of(this, settings.theme)
        val metrics = resources.displayMetrics
        val rows = root.keyboard.rows.size
        var start = size(rows)
        var current = start
        val resizer = Resizer(palette, metrics.density, {
            start = size(rows)
            current = start
        }, { edge, x, y ->
            current = start.drag(
                edge, x / metrics.widthPixels, y / metrics.density, rows,
                KeyboardSize.limits(isLandscape, screenHeight, rows),
            )
            showSize(current)
        }) {
            if (current != start) settings.setSize(isLandscape, current)
        }
        root.startResizing(resizer, resizeBar(this, palette, { settings.setSize(isLandscape, null) }, root::stopResizing))
    }

    private fun openSettings() =
        startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun showEmoji() {
        val root = root ?: return
        closePanel()
        root.show(EmojiPanel(this, Palette.of(this, settings.theme), settings, ::closePanel, ::searchEmoji, {
            forgetWord()
            sendKey(KeyEvent.KEYCODE_DEL)
        }, ::insertEmoji))
    }

    private fun insertEmoji(emoji: String) {
        forgetWord()
        currentInputConnection?.commitText(emoji, 1)
    }

    // Searching emoji

    /** While it is shown, the keys type in it and not in the app. */
    private var emojiSearch: EmojiSearch? = null

    /** With the language that they are in. */
    private var emojiNames: Pair<String, EmojiNames>? = null

    private fun searchEmoji() {
        val root = root ?: return
        val search = EmojiSearch(this, Palette.of(this, settings.theme), settings, ::showEmoji, ::closePanel, ::insertEmoji)
        root.showSearch(search)
        emojiSearch = search
        forgetWord()
        typedKeys.clear()
        deadKeys.clear()
        modifiers.reset()
        onModifiersChanged()
        loadEmojiNames()
    }

    /** In the language of the keys, and always in English. */
    private fun loadEmojiNames() {
        val search = emojiSearch ?: return
        val language = map.locale.language
        emojiNames?.takeIf { it.first == language }?.let {
            search.names = it.second
            return
        }
        suggesting.execute {
            val files = listOf(language, "en").distinct().mapNotNull { name ->
                runCatching { assets.open("emoji_names/$name.tsv").bufferedReader().use { it.readLines() } }.getOrNull()
            }
            val names = EmojiNames(files)
            main.post {
                emojiNames = language to names
                if (search === emojiSearch && language == map.locale.language) search.names = names
            }
        }
    }

    private fun onSearchKey(search: EmojiSearch, key: Key) {
        when (key.type) {
            KeyType.EMOJI -> return showEmoji()
            KeyType.SETTINGS -> openSettings()
            KeyType.LAYOUT -> return key.style?.let { settings.style = it } ?: Unit
            KeyType.TEXT, KeyType.SPACE -> {
                val command = listOf(Modifier.CTRL, Modifier.ALT, Modifier.META).any { modifiers.isActive(it) }
                if (!command) search.type(deadKeys.add(key.text(modifiers, map.locale)))
            }
            KeyType.BACKSPACE -> if (!deadKeys.clear()) search.backspace()
            KeyType.ENTER -> if (search.pickFirst()) closePanel()
            KeyType.KEY_EVENT -> if (key.keyCode == KeyEvent.KEYCODE_ESCAPE) closePanel()
            KeyType.MODIFIER, KeyType.PAGE -> Unit
        }
        if (key.type == KeyType.SPACE) modifiers.leaveLayer()
        keyUsed()
    }

    private fun showClipboard() {
        if (getSystemService(KeyguardManager::class.java).isDeviceLocked) {
            toast("Unlock the device to see copied text")
            return
        }
        val panel = ClipboardPanel(this, Palette.of(this, settings.theme), clipboard, settings.clipboardMinutes, ::closePanel) { text ->
            forgetWord()
            currentInputConnection?.commitText(text, 1)
            closePanel()
            if (text == clipboard.toOffer()?.text) clipboard.stopOffering()
        }
        clipboardPanel = panel
        root?.show(panel)
    }

    private var clipboardPanel: ClipboardPanel? = null

    /** Shows what was just copied above the keys, for a few minutes. */
    private fun offerPaste() {
        main.removeCallbacks(offerAgain)
        val clip = if (settings[Settings.Option.PASTE] && settings[Settings.Option.CLIPBOARD]) clipboard.toOffer() else null
        val kind = inputType and InputType.TYPE_MASK_CLASS
        val fits = clip != null && (isText || isRaw || kind == 0 || ClipboardHistory.isNumber(clip.text)) &&
            !getSystemService(KeyguardManager::class.java).isDeviceLocked
        if (clip != null && clip != lastOffered) root?.toolbar?.pasteFirst = true
        lastOffered = clip
        root?.toolbar?.offerPaste(if (fits) ClipboardHistory.preview(clip!!) else null)
        if (clip != null) {
            main.postDelayed(offerAgain, (clip.time + ClipboardHistory.OFFER_TIME - System.currentTimeMillis()).coerceAtLeast(0) + 50)
        }
    }

    private var lastOffered: ClipboardHistory.Clip? = null
    private val offerAgain = Runnable { offerPaste() }

    private fun pasteOffered() {
        val clip = clipboard.toOffer() ?: return offerPaste()
        forgetWord()
        currentInputConnection?.commitText(clip.text, 1)
        clipboard.stopOffering()
        updateFromText()
    }

    // Logins from a password manager

    private var autofillRequest = 0

    // Until the keyboard was first shown, Android has no window to draw logins on and would drop them. With null it
    // lists them next to the text field instead.
    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle) =
        if (window.window?.decorView?.isAttachedToWindow != true) null
        else Autofill.request(this, Palette.of(this, settings.theme))

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        val request = ++autofillRequest
        Autofill.inflate(this, response, settings.logins) { pinned, others ->
            if (request == autofillRequest) root?.toolbar?.setAutofill(pinned, others)
        }
        return true
    }

    override fun onFinishInput() {
        autofillRequest++
        root?.toolbar?.setAutofill(null, emptyList())
        super.onFinishInput()
    }

    private fun closePanel() {
        clipboardPanel = null
        if (emojiSearch != null) {
            emojiSearch = null
            deadKeys.clear()
            updateFromText()
        }
        root?.show(null)
    }

    // Text field events

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting) {
            closePanel()
            modifiers.reset()
            deadKeys.clear()
            typedKeys.clear()
            forgetWord()
            keptWord = null
            root?.toolbar?.pasteFirst = true
        }
        if (isOtherLayer) configure()
        updateSwiping()
        showSuggestions(emptyList())
        offerPaste()
        updateFromText()
        if (ResizeRequest.pending) main.post(::startResizing)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        root?.keyboard?.cancelTouches()
        root?.stopResizing()
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        updateFromText()
    }

    private val inputType get() = currentInputEditorInfo?.inputType ?: 0
    private val isText get() = inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
    private val variation get() = inputType and InputType.TYPE_MASK_VARIATION

    /** Terminals and games, which want plain key presses. */
    private val isRaw get() = inputType == InputType.TYPE_NULL

    private val isPassword
        get() = isText && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        ) || inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER

    private val isAddress
        get() = isText && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
        )

    private val wantsSuggestions
        get() = settings[Settings.Option.SUGGESTIONS] && isText && !isPassword &&
            inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0

    /** Updates automatic capitals and suggestions a moment after the text or cursor changed. */
    private fun updateFromText() {
        main.removeCallbacks(readText)
        main.postDelayed(readText, 40)
    }

    private val readText = Runnable {
        if (emojiSearch != null) return@Runnable
        val connection = currentInputConnection ?: return@Runnable
        val root = root ?: return@Runnable
        // Read once: the keyboard waits for the app to answer
        val before = connection.getTextBeforeCursor(TEXT_READ, 0)?.toString()
        updateCapitals(connection, before)
        swiped?.let {
            if (before == null || before.endsWith(it)) return@Runnable
            swiped = null
        }
        val typed = if (wantsSuggestions && before != null) lastWord(before) else ""
        val words = words
        val new = if (wantsSuggestions && !isAddress && before != null) newWord(before) else null
        if (typed.isEmpty() && new == null || words == null || isInsideWord(connection)) {
            showSuggestions(emptyList())
            return@Runnable
        }
        if (typed.isEmpty()) return@Runnable showSuggestions(emptyList(), new?.word)
        val request = ++suggestionRequest
        val locale = map.locale
        val fixer = typos
        val aim = typedKeys.aim(typed, "", letterCenters, locale)
        suggesting.execute {
            if (request != suggestionRequest) return@execute
            // What auto-correct would choose from, if it can't become a known word
            val fixes = if (words.hasStart(typed.lowercase(locale))) emptyList() else fixer?.suggest(typed, aim, 3).orEmpty()
            val found = fixes.ifEmpty { words.suggest(typed) }
            main.post { if (request == suggestionRequest) root.toolbar.setSuggestions(found, new?.word) }
        }
    }

    private val typedKeys = TypedKeys()
    private var letterCenters = emptyMap<Char, SwipeDecoder.Point>()

    private fun showSuggestions(suggestions: List<String>, newWord: String? = null) {
        suggestionRequest++ // what is still being looked up is outdated
        root?.toolbar?.setSuggestions(suggestions, newWord)
    }

    /** The word at the end of [text] if no dictionary has it. An unfinished one only if it can't become a known word. */
    private fun newWord(text: String): NewWord? {
        val words = words ?: return null
        val known = knownWords ?: return null
        val isEnglish = map.locale.language == "en"
        val new = NewWord.find(text, isEnglish) ?: return null
        val lower = new.word.lowercase(map.locale)
        val isKnown = lower in ownWords || words.contains(lower) || lower in known ||
            isEnglish && (lower in EnglishFixes.newWords || EnglishFixes.find(lower) != null)
        return new.takeIf { !isKnown && (it.isFinished || !words.hasStart(lower)) }
    }

    private fun addWord(word: String) {
        settings.addToDictionary(map.locale.language, word)
        toast("Added to your dictionary: $word")
        updateFromText()
    }

    private fun updateCapitals(connection: InputConnection, before: String? = null) {
        val capitals = capsModes != 0 && needsCapital(connection, before = before)
        if (modifiers.autoShift != capitals) {
            modifiers.autoShift = capitals
            root?.keyboard?.invalidate()
        }
    }

    /** Which words get a capital here, as TextUtils.CAP_MODE_ flags. */
    private val capsModes: Int
        get() {
            if (!settings[Settings.Option.AUTO_CAPS] || !isText || isPassword || isAddress) return 0
            // These have the same values as the CAP_MODE_ flags
            val asked = inputType and (InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_CAP_WORDS or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
            if (asked != 0) return asked
            // Many apps forget to ask. Fields for longer text are safe, a user name isn't.
            val isProse = inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 || variation in setOf(
                InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE, InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE,
                InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT,
            )
            val isPlain = inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
            return if (isProse && !isPlain) TextUtils.CAP_MODE_SENTENCES else 0
        }

    /** Whether the next letter is a capital, once [typed] was added to the text. */
    private fun needsCapital(connection: InputConnection, typed: String = "", before: String? = null): Boolean {
        val text = before ?: connection.getTextBeforeCursor(TEXT_READ, 0)
            ?: return typed.isEmpty() && connection.getCursorCapsMode(inputType) != 0
        return TextUtils.getCapsMode("$text$typed", text.length + typed.length, capsModes) != 0
    }

    private fun wordAtCursor(connection: InputConnection): String {
        if (isInsideWord(connection)) return ""
        return lastWord(connection.getTextBeforeCursor(TEXT_READ, 0)?.toString().orEmpty())
    }

    private fun isInsideWord(connection: InputConnection) =
        connection.getTextAfterCursor(1, 0)?.firstOrNull()?.isLetter() == true

    private fun lastWord(text: String) = text.takeLast(40)
        .takeLastWhile { it.isLetter() || it == '\'' || Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
        .trimStart('\'')

    private fun forgetWord() {
        if (swiped != null) showSuggestions(emptyList())
        swiped = null
        spaceAdded = false
        lastSpace = 0
        undo = null
        waitingSwipe = null
    }

    // Keys

    override fun onKey(key: Key, point: SwipeDecoder.Point?) {
        if (key.type == KeyType.PAGE) {
            // Ctrl and Shift go on waiting for a key
            modifiers.turnPage()
            return onModifiersChanged()
        }
        emojiSearch?.let { return onSearchKey(it, key) }
        when (key.type) {
            KeyType.EMOJI -> showEmoji()
            KeyType.SETTINGS -> openSettings()
            KeyType.LAYOUT -> return key.style?.let { settings.style = it } ?: Unit
            KeyType.TEXT, KeyType.SPACE -> {
                val command = listOf(Modifier.CTRL, Modifier.ALT, Modifier.META).any { modifiers.isActive(it) }
                val text = key.text(modifiers, map.locale)
                if (command) shortcut(key) else type(text)
                if (command || key.type == KeyType.SPACE || isPassword) typedKeys.clear() else typedKeys.add(text, point)
            }
            KeyType.BACKSPACE -> {
                backspace()
                typedKeys.removeLast()
            }
            KeyType.ENTER -> {
                enter()
                typedKeys.clear()
            }
            KeyType.KEY_EVENT -> {
                deadKeys.clear()
                forgetWord()
                sendKey(key.keyCode)
            }
            KeyType.MODIFIER, KeyType.PAGE -> Unit
        }
        if (key.type == KeyType.SPACE) modifiers.leaveLayer()
        keyUsed()
        // At once, because the next letter may come quickly
        if (key.type == KeyType.SPACE) currentInputConnection?.let(::updateCapitals)
    }

    override fun onText(text: String) {
        emojiSearch?.let {
            it.type(deadKeys.add(text))
            return keyUsed()
        }
        type(text)
        if (isPassword) typedKeys.clear() else typedKeys.add(text, null)
        keyUsed()
    }

    private val isOtherLayer
        get() = fnShown != modifiers.isActive(Modifier.FN) || secondPageShown != modifiers.secondPage

    override fun onModifiersChanged() {
        if (isOtherLayer) {
            // Not while the touch is being handled
            main.post { if (isOtherLayer) configure() }
        }
        root?.keyboard?.invalidate()
    }

    private fun keyUsed() {
        root?.toolbar?.pasteFirst = false
        modifiers.keyUsed()
        onModifiersChanged()
        updateFromText()
    }

    private fun type(text: String) {
        val connection = currentInputConnection ?: return
        val insert = deadKeys.add(text)
        if (insert.isEmpty()) return
        if (insert == " " && typeSpace(connection)) return
        connection.beginBatchEdit()
        val first = insert[0]
        if (spaceAdded && first in ".,!?;:)" && connection.getTextBeforeCursor(1, 0)?.toString() == " ") {
            connection.deleteSurroundingText(1, 0)
        } else if (swiped != null && first.isLetterOrDigit()) {
            connection.commitText(" ", 1)
        }
        connection.commitText(insert, 1)
        connection.endBatchEdit()
        forgetWord()
        if (insert == " ") lastSpace = SystemClock.uptimeMillis()
    }

    /** Handles a space that isn't just a space. */
    private fun typeSpace(connection: InputConnection): Boolean {
        val time = SystemClock.uptimeMillis()
        if (spaceAdded) {
            // The suggestion already came with this one
            forgetWord()
            lastSpace = time
            return true
        }
        val isDouble = time - lastSpace < DOUBLE_SPACE && settings[Settings.Option.DOUBLE_SPACE] && isText &&
            !isPassword && !isAddress && inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0
        if (isDouble && DoubleSpace.applies(connection.getTextBeforeCursor(3, 0) ?: "")) {
            replace(connection, " ", ". ")
            forgetWord()
            undo = Fix("  ", ". ")
            return true
        }
        val fix = findFix(connection) ?: return false
        replace(connection, fix.old, fix.new + " ")
        forgetWord()
        undo = Fix(fix.old + " ", fix.new + " ")
        lastSpace = time
        return true
    }

    /** [certainOnly] is for when it can't be undone, such as in a message that is being sent. */
    private fun findFix(connection: InputConnection, certainOnly: Boolean = false): Fix? {
        if (!settings[Settings.Option.AUTO_CORRECT] || !isText || isPassword || isAddress ||
            inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0
        ) return null
        val text = connection.getTextBeforeCursor(TEXT_READ, 0) ?: return null
        val fix = if (map.locale.language == "en") EnglishFixes.find(text) else null
        if (fix != null) return fix.takeIf { it.old != keptWord && it.old.trim().lowercase(map.locale) !in ownWords }
        if (certainOnly) return null
        val aim = { word: String, end: String -> typedKeys.aim(word, end, letterCenters, map.locale) }
        return typos?.find(text, aim) { it in ownWords }?.takeIf { it.old != keptWord }
    }

    /** Remembers a word that auto-correct doesn't know. "i" and "isnt" may come back, those were probably an exception. */
    private fun keepWord(undone: Fix) {
        // Private tabs and chats ask keyboards not to learn from them
        val options = currentInputEditorInfo?.imeOptions ?: 0
        if (options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0) return
        val word = undone.old.trim().trimEnd { !it.isLetter() }.lowercase(map.locale)
        if (word.isEmpty() || map.locale.language == "en" && EnglishFixes.find(word) != null) return
        Settings.dictionaryWord(word)?.let { settings.addToDictionary(map.locale.language, it) }
    }

    private fun replace(connection: InputConnection, old: String, new: String) {
        connection.beginBatchEdit()
        connection.deleteSurroundingText(old.length, 0)
        connection.commitText(new, 1)
        connection.endBatchEdit()
    }

    private fun backspace() {
        if (deadKeys.clear()) return
        undo?.let {
            forgetWord()
            val connection = currentInputConnection
            if (connection?.getTextBeforeCursor(it.new.length, 0)?.toString() == it.new) {
                replace(connection, it.new, it.old)
                keptWord = it.old.trim()
                keepWord(it)
                return
            }
        }
        val word = swiped
        val connection = currentInputConnection
        val plain = modifiers.shift.not() && !modifiers.isActive(Modifier.CTRL) && !modifiers.isActive(Modifier.ALT)
        forgetWord()
        if (word != null && plain && connection?.getTextBeforeCursor(word.length, 0)?.toString() == word) {
            connection.deleteSurroundingText(word.length, 0)
        } else {
            sendKey(KeyEvent.KEYCODE_DEL)
        }
    }

    private fun enter() {
        deadKeys.clear()
        forgetWord()
        currentInputConnection?.let { connection -> findFix(connection, certainOnly = true)?.let { replace(connection, it.old, it.new) } }
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val hasAction = action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED &&
            options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0
        val modified = modifiers.shift || modifiers.capsLock ||
            listOf(Modifier.CTRL, Modifier.ALT, Modifier.META).any { modifiers.isActive(it) }
        val multiLine = isText && inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        when {
            modified || isRaw -> sendKey(KeyEvent.KEYCODE_ENTER)
            hasAction -> currentInputConnection?.performEditorAction(action)
            multiLine -> currentInputConnection?.commitText("\n", 1)
            else -> sendKey(KeyEvent.KEYCODE_ENTER)
        }
    }

    /** Ctrl, Alt or Meta with a character. */
    private fun shortcut(key: Key) {
        deadKeys.clear()
        forgetWord()
        val text = key.text(modifiers, map.locale)
        // Layouts without Latin letters still need Ctrl+C: use the key in the same place
        val candidates = listOf(key.main, text) + listOfNotNull(latinAt(key))
        val characters = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        for (candidate in candidates) {
            val event = characters.getEvents(candidate.toCharArray())?.firstOrNull {
                it.action == KeyEvent.ACTION_DOWN && !KeyEvent.isModifierKey(it.keyCode)
            } ?: continue
            sendKey(event.keyCode, event.metaState and KeyEvent.META_SHIFT_MASK)
            return
        }
        currentInputConnection?.commitText(text, 1)
    }

    private val latin by lazy { readMap("en") }
    private fun latinAt(key: Key): String? {
        val name = map.entries.entries.firstOrNull { it.value.main == key.main && key.main.isNotEmpty() }?.key
        return latin.entries[name]?.main?.takeIf { it.isNotEmpty() }
    }

    /** Presses a key together with the active modifiers, like a real keyboard does. */
    private fun sendKey(code: Int, extraMeta: Int = 0) {
        val connection = currentInputConnection ?: return
        val active = listOf(
            Triple(Modifier.CTRL, KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON),
            Triple(Modifier.ALT, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON),
            Triple(Modifier.META, KeyEvent.KEYCODE_META_LEFT, KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON),
            Triple(Modifier.SHIFT, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON),
        ).filter { (modifier) ->
            // An automatic capital isn't meant for the arrow keys, nor is caps lock
            if (modifier == Modifier.SHIFT) modifiers.shift else modifiers.isActive(modifier)
        }
        val time = SystemClock.uptimeMillis()
        fun send(action: Int, key: Int, meta: Int) = connection.sendKeyEvent(
            KeyEvent(
                time, SystemClock.uptimeMillis(), action, key, 0, meta, KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
            ),
        )
        var meta = 0
        for ((_, key, flag) in active) {
            meta = meta or flag
            send(KeyEvent.ACTION_DOWN, key, meta)
        }
        send(KeyEvent.ACTION_DOWN, code, meta or extraMeta)
        send(KeyEvent.ACTION_UP, code, meta or extraMeta)
        for ((_, key, flag) in active.reversed()) {
            meta = meta and flag.inv()
            send(KeyEvent.ACTION_UP, key, meta)
        }
    }

    override fun onSpaceSlide(steps: Int) {
        if (emojiSearch != null) return
        forgetWord()
        repeat(abs(steps)) { sendKey(if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) }
    }

    // Swiping and suggestions

    override fun onSwipe(xs: FloatArray, ys: FloatArray) {
        val decoder = decoder
        if (decoder == null) {
            waitingSwipe = xs to ys
            return
        }
        val found = decoder.decode(xs, ys)
        emojiSearch?.let { search ->
            found.firstOrNull()?.let(search::typeWord)
            return keyUsed()
        }
        val connection = currentInputConnection
        if (found.isEmpty() || connection == null) {
            keyUsed()
            return
        }
        val before = connection.getTextBeforeCursor(1, 0)?.lastOrNull()
        val needsSpace = !isAddress &&
            if (before == null) swiped != null else before.isLetterOrDigit() || before in ".,!?;:)"
        // "Hello.|" is only the start of a sentence with the space
        if (needsSpace && capsModes != 0 && needsCapital(connection, " ")) modifiers.autoShift = true
        val fix = if (needsSpace && swiped == null) findFix(connection) else null
        connection.beginBatchEdit()
        if (fix != null) {
            connection.deleteSurroundingText(fix.old.length, 0)
            connection.commitText(fix.new, 1)
        }
        if (needsSpace) connection.commitText(" ", 1)
        val cased = found.map { word ->
            when {
                modifiers.capsLock -> word.uppercase(map.locale)
                modifiers.shift || modifiers.autoShift -> word.replaceFirstChar { it.titlecase(map.locale) }
                else -> word
            }
        }.distinct()
        connection.commitText(cased.first(), 1)
        connection.endBatchEdit()
        root?.toolbar?.pasteFirst = false
        modifiers.keyUsed()
        onModifiersChanged()
        forgetWord()
        swiped = cased.first()
        showSuggestions(cased.drop(1).take(3))
        updateFromText()
    }

    private fun pickSuggestion(word: String) {
        val connection = currentInputConnection ?: return
        val old = swiped
        connection.beginBatchEdit()
        if (old != null) {
            if (connection.getTextBeforeCursor(old.length, 0)?.toString() == old) {
                connection.deleteSurroundingText(old.length, 0)
                connection.commitText(word, 1)
                swiped = word
            }
            showSuggestions(emptyList())
        } else {
            connection.deleteSurroundingText(wordAtCursor(connection).length, 0)
            connection.commitText("$word ", 1)
            spaceAdded = true
        }
        connection.endBatchEdit()
        updateFromText()
    }

    private fun updateSwiping() {
        root?.keyboard?.swipeEnabled = settings[Settings.Option.SWIPE] && wordsFor != null && !isPassword && !fnShown
    }

    private fun readMap(tag: String) =
        KeyMap(tag, assets.open("layouts/$tag.tsv").bufferedReader().use { it.readText() })

    private fun loadMap() {
        map = readMap(settings.currentLayout)
        loadEmojiNames()
        decoder = null
        decoderFor = null
        typos = null
        val available = assets.list("words")!!.map { it.removeSuffix(".tsv") }
        val language = map.locale.language
        val name = when (map.tag) {
            "en-GB" -> "en-GB"
            else -> available.firstOrNull { it == language } ?: available.lastOrNull { it.startsWith("$language-") }
        }
        if (name == wordsFor) {
            prepareTypos()
            return prepareSwiping()
        }
        wordsFor = name
        words = null
        ownWords = emptySet()
        wordsRequest++
        updateSwiping()
        readWords()
    }

    /** Also after a change of the personal dictionary. Until it is done, the old words are used. */
    private fun readWords() {
        val name = wordsFor ?: return
        val locale = map.locale
        val personal = settings.dictionary(locale.language)
        ownWords = personal.mapTo(HashSet()) { it.lowercase(locale) }
        val request = ++wordsRequest
        background.execute {
            if (request != wordsRequest) return@execute
            val own = runCatching { userWords() }.getOrDefault(emptyList())
            val list = assets.open("words/$name.tsv").bufferedReader().useLines { lines ->
                WordList((personal + own).asSequence().map { it to 170 } + WordList.parse(lines), locale)
            }
            val rare = KnownWords(assets.open("known/$name.bin").use { it.readBytes() })
            main.post {
                if (request == wordsRequest) {
                    words = list
                    knownWords = rare
                    prepareTypos()
                    prepareSwiping()
                }
            }
        }
    }

    private var knownWords: KnownWords? = null

    /** The personal dictionary in lowercase. */
    private var ownWords: Set<String> = emptySet()
    @Volatile private var wordsRequest = 0

    private fun prepareTypos() {
        typos = TypoFixer(words ?: return, knownWords ?: return, map)
    }

    /** Words the user added to Android's personal dictionary. */
    private fun userWords(): List<String> = buildList {
        contentResolver.query(
            UserDictionary.Words.CONTENT_URI, arrayOf(UserDictionary.Words.WORD), null, null, null,
        )?.use { while (it.moveToNext()) it.getString(0)?.let(::add) }
    }

    /** Swiping needs both the words and the final positions of the keys. */
    private fun prepareSwiping() {
        val view = root?.keyboard ?: return
        val list = words ?: return
        if (fnShown || view.width == 0 || view.height == 0) return
        val wanted = listOf(list, map.tag, settings.style, settings[Settings.Option.FUNCTION_ROW], isWide)
        if (wanted == decoderFor) return
        decoderFor = wanted
        val centers = view.letterCenters()
        letterCenters = centers
        background.execute {
            val new = SwipeDecoder(list, centers)
            main.post {
                if (decoderFor == wanted) {
                    decoder = new
                    waitingSwipe?.let { (xs, ys) -> onSwipe(xs, ys) }
                    waitingSwipe = null
                }
            }
        }
    }

    private fun nextLayout() {
        val layouts = settings.layouts
        settings.currentLayout = layouts[(layouts.indexOf(settings.currentLayout) + 1) % layouts.size]
    }

    private fun startVoice() {
        val voice = VoiceInput.enabled(this).choose(settings.voice)
            ?: return toast("Turn on Google voice typing or another voice input app under Android's on-screen keyboards first")
        if (Build.VERSION.SDK_INT >= 28) {
            switchInputMethod(voice.method.id, voice.subtype)
        } else {
            @Suppress("DEPRECATION")
            getSystemService(InputMethodManager::class.java)
                .setInputMethodAndSubtype(window.window!!.attributes.token, voice.method.id, voice.subtype)
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val DOUBLE_SPACE = 1000L
        const val TEXT_READ = 100
    }
}
