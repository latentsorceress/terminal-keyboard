package org.terminalkeyboard.app

import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier as UiModifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import org.terminalkeyboard.app.VoiceInput.Companion.choose
import java.io.IOException
import kotlin.concurrent.thread
import kotlin.math.roundToInt

class SettingsActivity : ComponentActivity() {
    private var enabled by mutableStateOf(false)
    private var selected by mutableStateOf(false)
    private var voices by mutableStateOf(emptyList<VoiceInput>())

    private val saveBackup = registerForActivityResult(CreateDocument("application/json")) { uri ->
        if (uri != null) inBackground {
            val text = Backup.write(Settings(this))
            // "wt" also shortens a longer file that was there before
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
            "Backup saved"
        }
    }

    private val openBackup = registerForActivityResult(OpenDocument()) { uri ->
        if (uri != null) inBackground {
            val text = contentResolver.openInputStream(uri)!!.use { it.reader().readText() }
            if (Backup.restore(Settings(this), text)) {
                runOnUiThread(::recreate)
                "Backup restored"
            } else "This file isn't a backup of Terminal Keyboard"
        }
    }

    /** For files, which may be in the cloud. [work] returns what to tell the user. */
    private fun inBackground(work: () -> String) {
        thread {
            val message = try {
                work()
            } catch (_: IOException) {
                "The file couldn't be opened"
            } catch (_: SecurityException) {
                "The file couldn't be opened"
            }
            runOnUiThread { Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val settings = Settings(this)
        setContent { Theme { Screen(settings) } }
    }

    // The keyboard picker is a dialog, so onResume alone would miss a change made there
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refresh()
    }

    override fun onPause() {
        ResizeRequest.clear()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val manager = getSystemService(InputMethodManager::class.java)
        enabled = manager.enabledInputMethodList.any { it.packageName == packageName }
        val current = android.provider.Settings.Secure.getString(contentResolver, "default_input_method")
        selected = current?.startsWith("$packageName/") == true
        voices = VoiceInput.enabled(this)
    }

    private fun name(voice: VoiceInput) = voice.method.loadLabel(packageManager).toString()

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen(settings: Settings) {
        var page by rememberSaveable { mutableStateOf(Page.MAIN) }
        BackHandler(page != Page.MAIN) { page = Page.MAIN }
        // Every page starts at its top
        val scroll = key(page) { TopAppBarDefaults.exitUntilCollapsedScrollBehavior() }
        val position = key(page) { rememberScrollState() }
        var layouts by remember { mutableStateOf(settings.layouts) }
        var style by remember { mutableStateOf(settings.style) }
        var styles by remember { mutableStateOf(settings.styles) }
        var theme by remember { mutableStateOf(settings.theme) }
        var height by remember { mutableFloatStateOf(settings.rowHeight.toFloat()) }
        var clearAfter by remember { mutableIntStateOf(settings.clipboardMinutes) }
        var passwordSeconds by remember { mutableIntStateOf(settings.passwordSeconds) }
        var voice by remember { mutableStateOf(settings.voice) }
        var logins by remember { mutableStateOf(settings.logins) }
        var dialog by remember { mutableStateOf("") }
        // Changes when the keyboard adds a word, too
        var dictionaries by remember { mutableIntStateOf(0) }
        DisposableEffect(settings) {
            // It can also be resized on the keyboard itself
            val onChange = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key == "style") style = settings.style
                if (key == null || key == "row_height") height = settings.rowHeight.toFloat()
                if (key == null || key.startsWith(Settings.DICTIONARY)) dictionaries++
            }
            settings.preferences.registerOnSharedPreferenceChangeListener(onChange)
            onDispose { settings.preferences.unregisterOnSharedPreferenceChangeListener(onChange) }
        }
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        var spacing by remember(style, landscape) { mutableFloatStateOf(settings.keySpacing(style, landscape).toFloat()) }
        val sampleFocus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        var sample by remember { mutableStateOf("") }
        Scaffold(
            UiModifier.nestedScroll(scroll.nestedScrollConnection),
            topBar = {
                LargeTopAppBar({ Text(page.title) }, navigationIcon = {
                    if (page != Page.MAIN) IconButton({ page = Page.MAIN }) { Icon(painterResource(R.drawable.ic_left), "Back") }
                }, scrollBehavior = scroll)
            },
        ) { padding ->
            // While the screen turns it can have no width for a moment, and a ListItem crashes below 100 dp
            Column(
                UiModifier.padding(padding).consumeWindowInsets(padding).imePadding().verticalScroll(position)
                    .requiredWidthIn(min = 200.dp),
            ) {
                if (!selected) Card(UiModifier.fillMaxWidth().padding(16.dp)) {
                    Column(UiModifier.padding(16.dp)) {
                        Text(
                            if (enabled) "Now choose Terminal Keyboard as your keyboard."
                            else "First turn on Terminal Keyboard in Android's settings.",
                        )
                        Button({
                            if (enabled) getSystemService(InputMethodManager::class.java).showInputMethodPicker()
                            else startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
                        }, UiModifier.padding(top = 12.dp)) { Text(if (enabled) "Choose keyboard" else "Turn on") }
                    }
                } else if (page != Page.BACKUP) OutlinedTextField(
                    sample, { sample = it }, UiModifier.fillMaxWidth().padding(16.dp).focusRequester(sampleFocus),
                    label = { Text("Try the keyboard here") },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences),
                )
                when (page) {
                    Page.MAIN -> {
                        Row(Page.LAYOUT.title, STYLES.getValue(style)) { page = Page.LAYOUT }
                        Row(Page.TYPING.title, "Swiping, suggestions, auto-correct, dictionary and voice") { page = Page.TYPING }
                        Row(Page.CLIPBOARD.title, "Clipboard history and password manager") { page = Page.CLIPBOARD }
                        Row("Theme", Settings.THEMES.getValue(theme)) { dialog = "theme" }
                        Row(Page.BACKUP.title, "Save or restore settings and dictionaries") { page = Page.BACKUP }
                        ListItem(
                            { Text("Version") },
                            supportingContent = { Text(packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()) },
                        )
                    }
                    Page.LAYOUT -> {
                        Row("Layout", STYLES.getValue(style)) { dialog = "style" }
                        Row(
                            "Layouts to switch between",
                            if (styles.size > 1) "Hold the space bar for " + styles.joinToString { SHORT_STYLES.getValue(it) }
                            else "Only ${SHORT_STYLES.getValue(style)}. Holding the space bar does nothing",
                        ) { dialog = "styles" }
                        Row("Languages", layouts.joinToString { Settings.layoutName(it) }) { dialog = "layouts" }
                        Switch(settings, Settings.Option.FUNCTION_ROW, "F1–F12 row", "The full PC layout also has them on the Fn layer")
                        ListItem(
                            { Text("Key height") },
                            supportingContent = {
                                Slider(
                                    height, { height = it }, valueRange = KeyboardSize.MIN_HEIGHT..KeyboardSize.MAX_HEIGHT,
                                    onValueChangeFinished = { settings.rowHeight = height.toInt() },
                                )
                            },
                        )
                        ListItem(
                            { Text("Space between keys") },
                            supportingContent = {
                                Column {
                                    Text("Only for this layout, ${if (landscape) "sideways" else "upright"}: ${SHORT_STYLES.getValue(style)}")
                                    Slider(spacing, { spacing = it }, valueRange = 1f..10f, steps = 8, onValueChangeFinished = {
                                        settings.setKeySpacing(style, landscape, spacing.roundToInt())
                                    })
                                }
                            },
                        )
                        if (selected) Row("Resize keyboard", "Drag its edges to change the height and width") {
                            sampleFocus.requestFocus()
                            keyboard?.show()
                            ResizeRequest.send()
                        }
                        Switch(settings, Settings.Option.VIBRATE, "Vibrate on key press", null)
                    }
                    Page.TYPING -> {
                        Switch(
                            settings, Settings.Option.SWIPE, "Swipe typing",
                            "For English, French, German, Italian, Portuguese, Russian, Spanish, Swedish and Turkish",
                        )
                        Switch(settings, Settings.Option.SUGGESTIONS, "Word suggestions", null)
                        Switch(
                            settings, Settings.Option.AUTO_CORRECT, "Auto-correct",
                            "Fixes typos when you press space. Backspace undoes it and adds your word to the personal dictionary.",
                        )
                        val languages = remember(layouts) { settings.dictionaryLanguages() }
                        for (language in languages) {
                            val words = remember(dictionaries, language) { settings.dictionary(language) }
                            Row(
                                if (languages.size == 1) "Personal dictionary" else "Personal dictionary: ${Settings.layoutName(language, plain = true)}",
                                words.take(20).joinToString().ifEmpty { "Names and words that are suggested and never corrected" },
                            ) { dialog = Settings.DICTIONARY + language }
                        }
                        Switch(settings, Settings.Option.AUTO_CAPS, "Automatic capitals", "At the start of a sentence")
                        Switch(settings, Settings.Option.DOUBLE_SPACE, "Double space for a full stop", null)
                        Row(
                            "Voice input",
                            voices.choose(voice)?.let(::name) ?: "Turn on Google voice typing or another voice input app",
                        ) {
                            if (voices.isEmpty()) startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
                            else dialog = "voice"
                        }
                    }
                    Page.CLIPBOARD -> {
                        Switch(
                            settings, Settings.Option.CLIPBOARD, "Clipboard history",
                            "Stays on this device. Passwords are hidden and never saved to storage.",
                        )
                        Switch(
                            settings, Settings.Option.PASTE, "Offer to paste",
                            "Shows what you just copied above the keys. Needs the clipboard history.",
                        )
                        if (Build.VERSION.SDK_INT >= 30) Row("Password manager", Settings.LOGINS.getValue(logins)) { dialog = "logins" }
                        Row("Clear passwords after", "$passwordSeconds seconds") { dialog = "passwords" }
                        Row("Clear other text after", Settings.duration(clearAfter) + ". Pinned text stays.") { dialog = "clear" }
                    }
                    Page.BACKUP -> {
                        Row("Save a backup", "Settings and personal dictionaries, without the clipboard history") {
                            saveBackup.launch("terminal-keyboard.json")
                        }
                        Row("Restore a backup", "Replaces the settings and adds the words to your dictionaries") {
                            openBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
                        }
                    }
                }
                Spacer(UiModifier.height(24.dp))
            }
        }
        if (dialog.startsWith(Settings.DICTIONARY)) {
            DictionaryDialog(settings, dialog.removePrefix(Settings.DICTIONARY)) { dialog = "" }
        }
        when (dialog) {
            "voice" -> Dialog(
                "Voice input", voices, ::name, { it == voices.choose(voice) }, false, { dialog = "" },
            ) {
                voice = it.method.id
                settings.voice = voice
                dialog = ""
            }
            "logins" -> Dialog(
                "Password manager", Settings.LOGINS.keys.toList(), { Settings.LOGINS.getValue(it) }, { it == logins }, false,
                { dialog = "" },
            ) {
                logins = it
                settings.logins = it
                dialog = ""
            }
            "theme" -> Dialog(
                "Theme", Settings.THEMES.keys.toList(), { Settings.THEMES.getValue(it) }, { it == theme }, false,
                { dialog = "" },
            ) {
                theme = it
                settings.theme = it
                dialog = ""
            }
            "passwords" -> Dialog(
                "Clear passwords after", Settings.PASSWORD_SECONDS, { "$it seconds" }, { it == passwordSeconds }, false,
                { dialog = "" },
            ) {
                passwordSeconds = it
                settings.passwordSeconds = it
                dialog = ""
            }
            "clear" -> Dialog(
                "Clear other text after", Settings.CLIPBOARD_MINUTES, { Settings.duration(it) }, { it == clearAfter }, false,
                { dialog = "" },
            ) {
                clearAfter = it
                settings.clipboardMinutes = it
                dialog = ""
            }
            "style" -> Dialog(
                "Layout", styles, { STYLES.getValue(it) }, { it == style }, false, { dialog = "" },
            ) {
                style = it
                settings.style = it
                dialog = ""
            }
            "styles" -> Dialog(
                "Layouts to switch between", LayoutStyle.entries.toList(), { STYLES.getValue(it) }, { it in styles }, true, { dialog = "" },
            ) { changed ->
                val new = LayoutStyle.entries.filter { (it in styles) != (it == changed) }
                if (new.isNotEmpty()) {
                    styles = new
                    settings.styles = new
                    // Turning off the current one goes to another
                    style = settings.style
                    settings.style = style
                }
            }
            "layouts" -> Dialog(
                "Languages", settings.allLayouts, { Settings.layoutName(it) }, { it in layouts }, true, { dialog = "" },
            ) {
                val new = if (it in layouts) layouts - it else layouts + it
                if (new.isNotEmpty()) {
                    layouts = new
                    settings.layouts = new
                }
            }
        }
    }

    @Composable
    private fun DictionaryDialog(settings: Settings, language: String, onDismiss: () -> Unit) {
        var words by remember { mutableStateOf(settings.dictionary(language)) }
        var typed by remember { mutableStateOf("") }
        val word = Settings.dictionaryWord(typed)
        fun save(new: List<String>) {
            settings.setDictionary(language, new)
            words = settings.dictionary(language)
        }
        fun add() {
            save(listOf(word ?: return) + (words - word))
            typed = ""
        }
        AlertDialog(
            onDismiss, { TextButton(onDismiss) { Text("Done") } },
            title = { Text("Personal dictionary") },
            text = {
                Column {
                    androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            typed, { typed = it }, UiModifier.weight(1f), label = { Text("New word") }, singleLine = true,
                            isError = typed.isNotBlank() && word == null,
                            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions { add() },
                        )
                        TextButton({ add() }, enabled = word != null) { Text("Add") }
                    }
                    LazyColumn(UiModifier.padding(top = 8.dp)) {
                        items(words, { it }) { item ->
                            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item, UiModifier.weight(1f))
                                IconButton({ save(words - item) }) {
                                    Icon(painterResource(R.drawable.ic_delete), "Delete $item")
                                }
                            }
                        }
                    }
                }
            },
        )
    }

    @Composable
    private fun Row(title: String, value: String, onClick: () -> Unit) =
        ListItem({ Text(title) }, UiModifier.clickable(onClick = onClick), supportingContent = { Text(value) })

    @Composable
    private fun Switch(settings: Settings, option: Settings.Option, title: String, description: String?) {
        var on by remember { mutableStateOf(settings[option]) }
        val toggle = { value: Boolean -> on = value; settings[option] = value }
        ListItem(
            { Text(title) }, UiModifier.clickable { toggle(!on) },
            supportingContent = description?.let { { Text(it) } },
            trailingContent = { androidx.compose.material3.Switch(on, toggle) },
        )
    }

    @Composable
    private fun <T> Dialog(
        title: String, options: List<T>, name: (T) -> String, isOn: (T) -> Boolean, multiple: Boolean,
        onDismiss: () -> Unit, onPick: (T) -> Unit,
    ) = AlertDialog(
        onDismiss, { TextButton(onDismiss) { Text("Done") } }, title = { Text(title) },
        text = {
            LazyColumn {
                items(options) { option ->
                    androidx.compose.foundation.layout.Row(
                        UiModifier.fillMaxWidth().clickable { onPick(option) }.heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (multiple) Checkbox(isOn(option), null) else RadioButton(isOn(option), null)
                        Text(name(option), UiModifier.padding(start = 12.dp))
                    }
                }
            }
        },
    )

    @Composable
    private fun Theme(content: @Composable () -> Unit) {
        val dark = isSystemInDarkTheme()
        val context = LocalContext.current
        val colors = when {
            Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            dark -> darkColorScheme(primary = Color(0xffb6c4ff))
            else -> lightColorScheme(primary = Color(0xff4d5c92))
        }
        MaterialTheme(colors, content = content)
    }

    private enum class Page(val title: String) {
        MAIN("Terminal Keyboard"), LAYOUT("Layout and size"), TYPING("Typing"), CLIPBOARD("Clipboard and passwords"), BACKUP("Backup"),
    }

    private companion object {
        val STYLES = mapOf(
            LayoutStyle.FULL to "Full PC keyboard (6 rows on phones, 5 sideways)",
            LayoutStyle.COMPACT to "Compact",
            LayoutStyle.COMPACT_PC to "Compact with a row for Esc, Tab, Ctrl and arrows",
        )
        val SHORT_STYLES = mapOf(
            LayoutStyle.FULL to "full PC", LayoutStyle.COMPACT to "compact", LayoutStyle.COMPACT_PC to "compact with PC row",
        )
    }
}
