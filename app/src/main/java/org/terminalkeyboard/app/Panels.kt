package org.terminalkeyboard.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.Date

private fun View.dp(value: Int) = (value * resources.displayMetrics.density).toInt()

private fun rounded(color: Int, radius: Float, ripple: Int) = GradientDrawable().run {
    setColor(color)
    cornerRadius = radius
    val mask = GradientDrawable().also { it.setColor(Color.WHITE); it.cornerRadius = radius }
    RippleDrawable(ColorStateList.valueOf(ripple), this, mask)
}

fun iconButton(context: Context, palette: Palette, icon: Int, description: String, onClick: () -> Unit) =
    iconButton(context, palette, icon, description, palette.text, onClick)

private fun iconButton(context: Context, palette: Palette, icon: Int, description: String, color: Int, onClick: () -> Unit) =
    ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(color)
        contentDescription = description
        background = rounded(Color.TRANSPARENT, dp(20).toFloat(), palette.pressed)
        setPadding(dp(9), dp(9), dp(9), dp(9))
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        setOnClickListener { onClick() }
    }

/** Everything the keyboard shows: a toolbar or a search above the keys, or a panel in place of both. */
@SuppressLint("ViewConstructor")
class Root(context: Context, palette: Palette, val toolbar: Toolbar, val keyboard: KeyboardView) : LinearLayout(context) {
    private var panel: View? = null
    private var search: View? = null
    private var resizer: Resizer? = null
    private var bars = Insets.NONE

    /** Android draws logins on top of the window, so popups of the keys that reach them need a window above it. */
    private val above = object : View(context) {
        override fun onDraw(canvas: Canvas) = drawOverlay(canvas)
    }
    private val aboveWindow = PopupWindow(above).apply {
        isTouchable = false
        isClippingEnabled = false
        animationStyle = 0
    }

    /** The empty space beside the keyboard, as a part of the width. */
    var emptyLeft = 0f
    var emptyRight = 0f

    val isResizing get() = resizer != null
    val hasPanel get() = panel != null

    init {
        orientation = VERTICAL
        setBackgroundColor(palette.background)
        addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
        addView(keyboard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        setPadding(0, 0, 0, dp(4))
        viewTreeObserver.addOnPreDrawListener {
            updateAbove()
            true
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val new = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (new != bars) {
                bars = new
                updatePadding()
                // This can come after the window was measured, which would leave it too low for the last row
                post { requestLayout() }
            }
            insets
        }
    }

    fun updatePadding() {
        val space = resources.displayMetrics.widthPixels - bars.left - bars.right
        setPadding(
            bars.left + (space * emptyLeft).toInt(), 0, bars.right + (space * emptyRight).toInt(), bars.bottom + dp(4),
        )
    }

    /** Shows [bar] instead of the toolbar while the edges can be dragged. */
    fun startResizing(new: Resizer, bar: View) {
        show(null)
        keyboard.cancelTouches()
        resizer = new
        toolbar.visibility = GONE
        addView(bar, 0, LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
        invalidate()
    }

    fun stopResizing() {
        if (resizer == null) return
        resizer = null
        removeViewAt(0)
        toolbar.visibility = VISIBLE
        if (Build.VERSION.SDK_INT >= 29) systemGestureExclusionRects = emptyList()
        invalidate()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        // The sides would otherwise be Android's back gesture
        if (resizer != null && Build.VERSION.SDK_INT >= 29) {
            val middle = (keyboard.top + keyboard.bottom) / 2
            systemGestureExclusionRects = listOf(Rect(0, middle - dp(95), width, middle + dp(95)))
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = resizer != null && event.y >= keyboard.top

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val resizer = resizer ?: return super.onTouchEvent(event)
        resizer.onTouch(event, keyboard)
        return true
    }

    fun show(new: View?) {
        val height = toolbar.height + keyboard.height
        panel?.let { removeView(it) }
        search?.let { removeView(it) }
        search = null
        panel = new
        toolbar.visibility = if (new == null) VISIBLE else GONE
        keyboard.visibility = toolbar.visibility
        if (new != null) addView(new, LayoutParams(LayoutParams.MATCH_PARENT, height))
    }

    /** Shows [new] instead of the toolbar, and the keys to type in it. */
    fun showSearch(new: View) {
        show(null)
        search = new
        toolbar.visibility = GONE
        addView(new, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (panel != null) return
        resizer?.let {
            it.draw(canvas, keyboard)
            return
        }
        drawOverlay(canvas)
    }

    /** Only there while it's needed, because Android ignores taps on logins below another window. */
    private fun updateAbove() {
        val show = toolbar.visibility == VISIBLE && toolbar.hasAutofill && keyboard.reachesAbove()
        if (show && !aboveWindow.isShowing) {
            val position = IntArray(2).also(::getLocationInWindow)
            aboveWindow.width = width
            aboveWindow.height = keyboard.top
            aboveWindow.showAtLocation(this, Gravity.NO_GRAVITY, position[0], position[1])
        } else if (!show && aboveWindow.isShowing) aboveWindow.dismiss()
        if (show) above.invalidate()
    }

    override fun onDetachedFromWindow() {
        aboveWindow.dismiss()
        super.onDetachedFromWindow()
    }

    private fun drawOverlay(canvas: Canvas) {
        canvas.save()
        canvas.translate(keyboard.left.toFloat(), keyboard.top.toFloat())
        keyboard.drawOverlay(canvas)
        canvas.restore()
    }
}

/** The three edges that can be dragged. Tells [onDrag] how far, in pixels, since the touch began. */
class Resizer(
    private val palette: Palette, private val density: Float,
    private val onStart: () -> Unit, private val onDrag: (KeyboardSize.Edge, Float, Float) -> Unit,
    private val onEnd: () -> Unit,
) {
    private var edge: KeyboardSize.Edge? = null
    private var startX = 0f
    private var startY = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun onTouch(event: MotionEvent, keyboard: View) {
        // The keyboard moves while it is resized, the screen doesn't
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = (event.x - keyboard.left) / keyboard.width
                edge = if (x < 0.25f) KeyboardSize.Edge.LEFT else if (x > 0.75f) KeyboardSize.Edge.RIGHT else KeyboardSize.Edge.TOP
                startX = event.rawX
                startY = event.rawY
                onStart()
            }
            MotionEvent.ACTION_MOVE -> edge?.let { onDrag(it, event.rawX - startX, event.rawY - startY) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                edge?.let {
                    if (event.actionMasked == MotionEvent.ACTION_UP) onDrag(it, event.rawX - startX, event.rawY - startY)
                    onEnd()
                }
                edge = null
            }
        }
    }

    fun draw(canvas: Canvas, keyboard: View) {
        val area = RectF(
            keyboard.left + 2 * density, keyboard.top + 2 * density, keyboard.right - 2 * density, keyboard.bottom - 2 * density,
        )
        paint.style = Paint.Style.FILL
        paint.color = palette.background
        paint.alpha = 150
        canvas.drawRect(area, paint)
        paint.color = palette.accent
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * density
        canvas.drawRoundRect(area, 10 * density, 10 * density, paint)
        paint.style = Paint.Style.FILL
        fun handle(x: Float, y: Float, halfWidth: Float, halfHeight: Float) = canvas.drawRoundRect(
            x - halfWidth * density, y - halfHeight * density, x + halfWidth * density, y + halfHeight * density,
            5 * density, 5 * density, paint,
        )
        handle(area.centerX(), area.top + 5 * density, 32f, 5f)
        handle(area.left + 5 * density, area.centerY(), 5f, 32f)
        handle(area.right - 5 * density, area.centerY(), 5f, 32f)
    }
}

fun resizeBar(context: Context, palette: Palette, onReset: () -> Unit, onDone: () -> Unit) = LinearLayout(context).apply {
    fun label(value: String, color: Int) = TextView(context).apply {
        text = value
        textSize = 15f
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(color)
        setPadding(dp(14), 0, dp(14), 0)
    }
    fun button(value: String, onClick: () -> Unit) = label(value, palette.accent).apply {
        background = rounded(Color.TRANSPARENT, dp(20).toFloat(), palette.pressed)
        setOnClickListener { onClick() }
    }
    val side = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT)
    addView(button("Reset", onReset), side)
    addView(label("Drag the edges", palette.hint), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
    addView(button("Done", onDone), side)
}

@SuppressLint("ViewConstructor")
class Toolbar(
    context: Context, palette: Palette, onClipboard: () -> Unit, onLayout: () -> Unit, onVoice: () -> Unit,
    private val onSuggestion: (String) -> Unit, private val onAddWord: (String) -> Unit, onPaste: () -> Unit, onDismissPaste: () -> Unit,
) : LinearLayout(context) {
    private val clipboard = iconButton(context, palette, R.drawable.ic_clipboard, "Clipboard history", onClipboard)
    private val language = iconButton(context, palette, R.drawable.ic_globe, "Next language", onLayout)
    private val voice = iconButton(context, palette, R.drawable.ic_mic, "Voice typing", onVoice)
    private val accent = palette.accent
    private val words = List(3) {
        wordButton(palette).apply { setOnClickListener { onSuggestion(text.toString()) } }
    }
    /** Adds a word to the personal dictionary. In place of the third suggestion, or of all if there are none. */
    private val addWord = wordButton(palette).apply { setOnClickListener { newWord?.let(onAddWord) } }

    private fun wordButton(palette: Palette) = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 16f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.MIDDLE
        setTextColor(palette.text)
        background = rounded(Color.TRANSPARENT, dp(8).toFloat(), palette.pressed)
        visibility = INVISIBLE
    }

    private val pasteText = TextView(context).apply {
        textSize = 14f
        maxLines = 1
        maxWidth = dp(200)
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        setTextColor(palette.keyText)
        setPadding(dp(12), 0, dp(4), 0)
        compoundDrawablePadding = dp(8)
        val icon = context.getDrawable(R.drawable.ic_clipboard)!!.mutate()
        icon.setTint(palette.accent)
        icon.setBounds(0, 0, dp(18), dp(18))
        setCompoundDrawablesRelative(icon, null, null, null)
    }
    private val paste = LinearLayout(context).apply {
        background = rounded(palette.key, dp(17).toFloat(), palette.pressed)
        setOnClickListener { onPaste() }
        addView(pasteText, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(
            iconButton(context, palette, R.drawable.ic_close, "Don't offer to paste", palette.keyText, onDismissPaste),
            LayoutParams(dp(36), LayoutParams.MATCH_PARENT),
        )
        visibility = GONE
    }
    private val chips = ChipRow(context, paste).apply { visibility = GONE }

    /** Whether the paste button goes before suggestions, which is until something is typed. */
    var pasteFirst = false
        set(value) {
            if (field == value) return
            field = value
            updateChips()
        }

    /** Shows [preview] of what was just copied, or nothing. */
    fun offerPaste(preview: String?) {
        if (preview != null) {
            pasteText.text = preview
            paste.contentDescription = "Paste $preview"
        }
        paste.visibility = if (preview != null) VISIBLE else GONE
        updateChips()
    }

    private var pinned: View? = null

    val hasAutofill get() = pinned != null || chips.hasAutofill

    /** Logins from the password manager. [pin] stays on the left while the others scroll. */
    fun setAutofill(pin: View?, others: List<View>) {
        if (pin == null && others.isEmpty() && pinned == null && !chips.hasAutofill) return
        pinned?.let(::removeView)
        // A wide one would leave no space for the others, so it only goes first
        val fits = pin != null && pin.layoutParams.width in 1..resources.displayMetrics.widthPixels / 2
        pinned = pin.takeIf { fits }
        if (pin != null && fits) addView(pin, indexOfChild(chips), chipMargins(pin.layoutParams.width, pin.layoutParams.height))
        chips.setAutofill(if (fits) others else listOfNotNull(pin) + others)
        updateChips()
    }

    private fun updateChips() {
        val show = chips.hasAutofill || paste.visibility == VISIBLE && (pasteFirst || shown.isNullOrEmpty() && newWord == null)
        if (show == (chips.visibility == VISIBLE)) return
        chips.visibility = if (show) VISIBLE else GONE
        showWords()
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(2), dp(2), 0)
        val square = LayoutParams(dp(40), LayoutParams.MATCH_PARENT)
        addView(clipboard, square)
        for (word in words) addView(word, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(addWord, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(chips, LayoutParams(0, LayoutParams.MATCH_PARENT, 3f))
        addView(language, square)
        addView(voice, square)
    }

    fun setButtons(showClipboard: Boolean, showLanguage: Boolean) {
        clipboard.visibility = if (showClipboard) VISIBLE else GONE
        language.visibility = if (showLanguage) VISIBLE else GONE
    }

    private var shown: List<String>? = null

    private var newWord: String? = null

    /** [new] is a word that can be added to the dictionary. */
    fun setSuggestions(suggestions: List<String>, new: String? = null) {
        if (suggestions == shown && new == newWord) return
        shown = suggestions
        newWord = new
        updateChips()
        showWords()
    }

    private fun showWords() {
        val new = newWord
        val alone = new != null && shown.isNullOrEmpty()
        words.forEachIndexed { index, view ->
            val word = shown?.getOrNull(index)
            view.text = word.orEmpty()
            view.visibility = when {
                chips.visibility == VISIBLE || alone || new != null && index == words.lastIndex -> GONE
                word != null -> VISIBLE
                else -> INVISIBLE
            }
        }
        addWord.visibility = if (new != null && chips.visibility != VISIBLE) VISIBLE else GONE
        if (new == null) return
        addWord.text = SpannableString(if (alone) "+  Add $new to dictionary" else "+ $new").apply {
            setSpan(ForegroundColorSpan(accent), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        addWord.contentDescription = "Add $new to dictionary"
    }
}

private fun View.chipMargins(width: Int, height: Int) =
    LinearLayout.LayoutParams(width, height).apply { setMargins(dp(3), 0, dp(3), 0) }

/** Autofill chips, then the one to paste. */
@SuppressLint("ViewConstructor")
private class ChipRow(context: Context, paste: View) : HorizontalScrollView(context) {
    private val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private var autofill = emptyList<View>()
    private val visible = Rect()

    val hasAutofill get() = autofill.isNotEmpty()

    init {
        isHorizontalScrollBarEnabled = false
        isFillViewport = true
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        row.addView(paste, chipMargins(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)))
        // Android draws the chips on top of the window, where the row can't cut them off by itself
        viewTreeObserver.addOnPreDrawListener {
            clipChips()
            true
        }
    }

    fun setAutofill(views: List<View>) {
        autofill.forEach(row::removeView)
        autofill = views
        row.gravity = if (views.isEmpty()) Gravity.CENTER_VERTICAL else Gravity.CENTER
        views.forEachIndexed { index, view ->
            // Inflated with the size that it should have
            val size = view.layoutParams
            row.addView(view, index, chipMargins(size?.width ?: LayoutParams.WRAP_CONTENT, size?.height ?: LayoutParams.WRAP_CONTENT))
        }
        scrollTo(0, 0)
    }

    private fun clipChips() {
        for (view in autofill) {
            visible.set(scrollX - view.left, 0, scrollX + width - view.left, view.height)
            // An empty clip would show all of it. The corner is transparent
            if (!visible.intersect(0, 0, view.width, view.height)) visible.set(0, 0, 1, 1)
            if (view.clipBounds != visible) view.clipBounds = Rect(visible)
        }
    }
}

@SuppressLint("ViewConstructor")
class EmojiPanel(
    context: Context, private val palette: Palette, private val settings: Settings,
    onBack: () -> Unit, onSearch: () -> Unit, onBackspace: () -> Unit, private val onEmoji: (String) -> Unit,
) : LinearLayout(context) {
    private val groups: List<List<String>> by lazy { emoji(context) }
    private var recent = settings.recentEmoji
    private var shown = emptyList<String>()
    private val tabs = LinearLayout(context)
    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup): View =
            (old as? TextView ?: TextView(context).apply {
                gravity = Gravity.CENTER
                textSize = 26f
                setTextColor(palette.text)
                height = dp(46)
            }).apply { text = shown[position] }
    }

    init {
        orientation = VERTICAL
        val grid = GridView(context).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(44)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            adapter = this@EmojiPanel.adapter
            setOnItemClickListener { _, _, position, _ -> pick(shown[position]) }
        }
        val bar = LinearLayout(context)
        val back = iconButton(context, palette, R.drawable.ic_keyboard, "Back to keyboard", onBack)
        bar.addView(back, LayoutParams(dp(44), dp(42)))
        bar.addView(iconButton(context, palette, R.drawable.ic_search, "Search emoji", onSearch), LayoutParams(dp(44), dp(42)))
        val scroller = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(tabs) }
        bar.addView(scroller, LayoutParams(0, dp(42), 1f))
        bar.addView(
            iconButton(context, palette, R.drawable.ic_backspace, "Backspace", onBackspace), LayoutParams(dp(44), dp(42)),
        )
        addView(bar)
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        for ((index, icon) in (listOf("🕒") + groups.map { it.first() }).withIndex()) {
            tabs.addView(TextView(context).apply {
                text = icon
                textSize = 20f
                gravity = Gravity.CENTER
                contentDescription = if (index == 0) "Recent emoji" else icon
                setOnClickListener {
                    select(index)
                    grid.setSelection(0)
                }
            }, LayoutParams(dp(40), dp(42)))
        }
        select(if (recent.isEmpty()) 1 else 0)
    }

    private fun select(tab: Int) {
        shown = if (tab == 0) recent else groups[tab - 1]
        for (i in 0 until tabs.childCount) {
            tabs.getChildAt(i).background =
                if (i == tab) rounded(palette.specialKey, dp(20).toFloat(), palette.pressed) else null
        }
        adapter.notifyDataSetChanged()
    }

    private fun pick(emoji: String) {
        onEmoji(emoji)
        settings.addRecentEmoji(emoji)
        recent = settings.recentEmoji
    }

    companion object {
        private var cached: List<List<String>>? = null

        /** Leaves out emoji that this Android version has no picture for. */
        fun emoji(context: Context): List<List<String>> = cached ?: context.assets.open("emoji.txt").bufferedReader()
            .useLines { lines ->
                val paint = Paint()
                lines.map { line -> line.split(' ').filter { paint.hasGlyph(it) } }.filter { it.isNotEmpty() }.toList()
            }.also { cached = it }
    }
}

/** What is typed to find an emoji, and what was found. The keys below it write here instead of in the app. */
@SuppressLint("ViewConstructor")
class EmojiSearch(
    context: Context, private val palette: Palette, private val settings: Settings,
    onBack: () -> Unit, onClose: () -> Unit, private val onEmoji: (String) -> Unit,
) : LinearLayout(context) {
    /** Null while they are loading. */
    var names: EmojiNames? = null
        set(value) {
            field = value
            update()
        }
    var query = ""
        private set
    private var found = emptyList<String>()
    private val available = EmojiPanel.emoji(context).flatten().toSet()
    private val results = LinearLayout(context)
    private val scroller = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(results) }
    private val typed = TextView(context).apply {
        textSize = 16f
        maxLines = 1
        // The end is what is being typed
        ellipsize = TextUtils.TruncateAt.START
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14), 0, dp(14), 0)
        background = rounded(palette.key, dp(17).toFloat(), palette.pressed)
    }
    private val message = TextView(context).apply {
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(palette.hint)
    }

    init {
        orientation = VERTICAL
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(iconButton(context, palette, R.drawable.ic_emoji, "All emoji", onBack), LayoutParams(dp(44), dp(42)))
        bar.addView(typed, LayoutParams(0, dp(34), 1f))
        bar.addView(iconButton(context, palette, R.drawable.ic_close, "Close emoji search", onClose), LayoutParams(dp(44), dp(42)))
        addView(bar)
        val row = FrameLayout(context)
        row.addView(scroller)
        row.addView(message)
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        update()
    }

    fun type(text: String) {
        val new = query + text
        if (new.isBlank() || new.length > 40) return
        query = new
        update()
    }

    fun typeWord(word: String) = type(if (query.isEmpty() || query.endsWith(' ')) word else " $word")

    fun backspace() {
        if (query.isEmpty()) return
        query = query.substring(0, query.offsetByCodePoints(query.length, -1))
        update()
    }

    /** False if there is none. */
    fun pickFirst(): Boolean {
        if (query.isEmpty()) return false
        pick(found.firstOrNull() ?: return false)
        return true
    }

    private fun pick(emoji: String) {
        onEmoji(emoji)
        settings.addRecentEmoji(emoji)
    }

    private fun update() {
        typed.text = query.ifEmpty { "Search emoji" }
        typed.setTextColor(if (query.isEmpty()) palette.keyHint else palette.keyText)
        found = if (query.isEmpty()) settings.recentEmoji else names?.search(query).orEmpty().filter { it in available }.take(MOST)
        message.text = if (found.isEmpty() && query.isNotEmpty() && names != null) "No emoji found" else ""
        while (results.childCount < found.size) results.addView(TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 26f
            setTextColor(palette.text)
            background = rounded(Color.TRANSPARENT, dp(8).toFloat(), palette.pressed)
            setOnClickListener { pick(text.toString()) }
        }, LayoutParams(dp(46), dp(46)))
        for (i in 0 until results.childCount) (results.getChildAt(i) as TextView).apply {
            text = found.getOrNull(i).orEmpty()
            visibility = if (i < found.size) VISIBLE else GONE
        }
        scroller.scrollTo(0, 0)
    }

    private companion object {
        const val MOST = 60
    }
}

@SuppressLint("ViewConstructor")
class ClipboardPanel(
    context: Context, private val palette: Palette, private val history: ClipboardHistory,
    minutes: Int, onBack: () -> Unit, onPaste: (String) -> Unit,
) : LinearLayout(context) {
    private var clips = history.list()
    private val empty = TextView(context).apply {
        text = "Text you copy shows up here for ${Settings.duration(minutes)}.\nPin it to keep it."
        gravity = Gravity.CENTER
        textSize = 15f
        setTextColor(palette.hint)
    }
    private val adapter = object : BaseAdapter() {
        override fun getCount() = clips.size
        override fun getItem(position: Int) = clips[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val clip = clips[position]
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(palette.key, dp(10).toFloat(), palette.pressed)
                setOnClickListener { onPaste(clip.text) }
            }
            row.addView(TextView(context).apply {
                text = if (!clip.isPassword) clip.text.trim().take(300) else
                    "••••••••\n${clip.name ?: "Password"}, copied at " + DateFormat.getTimeFormat(context).format(Date(clip.time))
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                textSize = 15f
                setTextColor(palette.keyText)
                setPadding(dp(12), dp(8), dp(4), dp(8))
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            val pin = iconButton(
                context, palette, if (clip.pinned) R.drawable.ic_pin_filled else R.drawable.ic_pin,
                if (clip.pinned) "Unpin" else "Pin", palette.keyText,
            ) {
                history.setPinned(clip, !clip.pinned)
                refresh()
            }
            if (clip.pinned) pin.imageTintList = ColorStateList.valueOf(palette.accent)
            if (!clip.isPassword) row.addView(pin, LayoutParams(dp(40), dp(42)))
            row.addView(iconButton(context, palette, R.drawable.ic_delete, "Delete", palette.keyText) {
                history.delete(clip)
                refresh()
            }, LayoutParams(dp(40), dp(42)))
            return FrameLayout(context).apply {
                setPadding(dp(6), dp(3), dp(6), dp(3))
                addView(row, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        }
    }

    private val clear = TextView(context).apply {
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(palette.keyText)
        setPadding(dp(14), 0, dp(14), 0)
        background = rounded(palette.key, dp(17).toFloat(), palette.pressed)
        setOnClickListener {
            history.clear()
            refresh()
        }
    }

    init {
        orientation = VERTICAL
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(
            iconButton(context, palette, R.drawable.ic_keyboard, "Back to keyboard", onBack), LayoutParams(dp(44), dp(42)),
        )
        bar.addView(TextView(context).apply {
            text = "Clipboard"
            textSize = 16f
            setTextColor(palette.text)
            setPadding(dp(8), 0, 0, 0)
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(clear, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(6) })
        addView(bar)
        val list = ListView(context).apply {
            divider = null
            selector = GradientDrawable()
            adapter = this@ClipboardPanel.adapter
        }
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(empty, LayoutParams(LayoutParams.MATCH_PARENT, 0, 2f))
        refresh()
    }

    fun refresh() {
        clips = history.list()
        empty.visibility = if (clips.isEmpty()) VISIBLE else GONE
        clear.text = if (clips.any { it.pinned }) "Clear unpinned" else "Clear all"
        clear.visibility = if (clips.any { !it.pinned }) VISIBLE else INVISIBLE
        adapter.notifyDataSetChanged()
    }
}
