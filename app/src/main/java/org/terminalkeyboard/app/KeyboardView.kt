package org.terminalkeyboard.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.os.HandlerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** Draws the keys and turns touches into key presses, long-press popups and swipes. */
@SuppressLint("ViewConstructor")
class KeyboardView(
    context: Context,
    private val palette: Palette,
    private val modifiers: Modifiers,
    private val listener: Listener,
) : View(context) {
    interface Listener {
        /** [point] is where the finger was, in keys, matching [letterCenters]. */
        fun onKey(key: Key, point: SwipeDecoder.Point? = null)
        fun onText(text: String)
        /** Coordinates are in keys, matching [letterCenters]. */
        fun onSwipe(xs: FloatArray, ys: FloatArray)
        fun onSpaceSlide(steps: Int)
        fun onModifiersChanged()
    }

    private class Placed(val key: Key, val area: RectF) {
        var label = ""
        var hint = ""
    }

    private class Touch(var target: Placed, var x: Float, var y: Float) {
        val downX = x
        val downY = y
        val xs = mutableListOf(x)
        val ys = mutableListOf(y)
        var swiping = false
        var sliding = false // the cursor, on the space bar
        var done = false // already handled, ignore the rest of the touch
        var popup: Popup? = null
        var slideX = x
        var popupX = x
    }

    /** A choice of characters, or of [keys]. */
    private class Popup(
        val choices: List<String>, val area: RectF, val cell: Float, val keys: List<Key>? = null, val first: Int = 0,
    ) {
        var selected = first
    }

    var rows: List<List<Key>> = emptyList()
        set(value) {
            field = value
            place()
            keepModifierTouches()
        }
    var locale: Locale = Locale.ENGLISH
    var spaceLabel = ""
    var style = LayoutStyle.FULL

    /** Those that can be chosen by holding the space bar. */
    var styles = LayoutStyle.entries.toList()
    var swipeEnabled = false
    var vibrate = true
    var rowHeight = 0f
        set(value) {
            field = value
            requestLayout()
        }

    /** Space between the keys. Touches in it still count for the nearest key. */
    var spacing = 0f
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val gap = 2f * density
    private val look = palette.look
    private val radius = look.radius * density
    private val gradients = HashMap<Pair<Int, Int>, LinearGradient>()
    private var placed = emptyList<Placed>()
    private val touches = LinkedHashMap<Int, Touch>()
    private val timer = Handler(Looper.getMainLooper())
    private val icons = HashMap<Int, Drawable>()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5 * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = palette.accent
        alpha = 170
    }
    private val accessibility = Accessibility()

    init {
        ViewCompat.setAccessibilityDelegate(this, accessibility)
        isHapticFeedbackEnabled = true
    }

    /** The width of a letter key. */
    private val unit get() = width * (rows.firstNotNullOfOrNull { row -> row.firstOrNull { it.isLetter } }?.width ?: (100f / 14)) / 100

    /** Where the letters are, in keys. Used to compare swipes with words. */
    fun letterCenters(): Map<Char, SwipeDecoder.Point> = placed.filter { it.key.isLetter && it.key.main.length == 1 }
        .associate {
            it.key.main.lowercase(locale)[0] to
                SwipeDecoder.Point(it.area.centerX() / unit, it.area.centerY() / rowHeight)
        }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), (rowHeight * rows.size).toInt())

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = place()

    private fun place() {
        placed = rows.flatMapIndexed { row, keys ->
            var x = 0f
            keys.map { key ->
                val left = x
                x += key.width / 100 * width
                Placed(key, RectF(left, row * rowHeight, x, (row + 1) * rowHeight))
            }
        }
        accessibility.invalidateRoot()
        invalidate()
    }

    // Drawing

    override fun onDraw(canvas: Canvas) {
        updateLabels()
        for (item in placed) draw(canvas, item)
    }

    private var labelsFor: Any? = null
    private var hasCapitals = false
    private var hasLetters = false

    /** The texts change with Shift and with the layout, but not with every key press. */
    private fun updateLabels() {
        // Keys have no equals(), so new placed keys always count as a change
        val state = listOf(modifiers.shift, modifiers.capsLock, modifiers.autoShift, locale, placed)
        if (labelsFor == state) return
        labelsFor = state
        hasLetters = placed.any { it.key.isLetter }
        hasCapitals = placed.any { it.key.isLetter && it.key.main.uppercase(locale) != it.key.main }
        for (item in placed) {
            val key = item.key
            if (key.type != KeyType.TEXT) continue
            val label = key.text(modifiers, locale)
            item.label = visible(label)
            item.hint = visible(
                when {
                    key.hint != null -> key.hint
                    key.isLetter && key.shifted.lowercase(locale) in listOf("", key.main) -> ""
                    label == key.main -> key.shifted
                    else -> key.main
                }.takeIf { it != label }.orEmpty(),
            )
        }
    }

    private fun draw(canvas: Canvas, item: Placed) {
        val key = item.key
        if (key.type == KeyType.TEXT && key.main.isEmpty()) return
        val isLayerKey = key.modifier == Modifier.FN && modifiers.layerKey
        // The compact letters have no Ctrl key, so "?123" shows that Ctrl is waiting for a letter
        val waiting = if (isLayerKey) hiddenModifier() else null
        val active = waiting != null || key.modifier != null && !isLayerKey && modifiers.isActive(key.modifier) &&
            // An automatic capital means nothing among symbols and in scripts without capitals
            (key.modifier != Modifier.SHIFT || !modifiers.autoShift || modifiers.shift || modifiers.capsLock || hasCapitals)
        val pressed = touches.values.any { it.target === item && !it.swiping && !it.done }
        val plain = key.type == KeyType.TEXT || key.type == KeyType.SPACE
        val isAccent = active || key.type == KeyType.ENTER && look.accentEnter
        val keyColor = when {
            isAccent -> palette.accent
            pressed -> palette.pressed
            plain -> palette.key
            else -> palette.specialKey
        }
        val area = item.area
        val besideKey = min(spacing / 2, area.width() * 0.2f)
        val aboveKey = min(spacing / 2 + density, area.height() * 0.2f)
        drawKey(canvas, area.left + besideKey, area.top + aboveKey, area.right - besideKey, area.bottom - aboveKey, keyColor)
        val room = area.width() - 2 * besideKey
        val color = if (isAccent) palette.onAccent else palette.keyText
        if (key.modifier != null && !isLayerKey && modifiers.isLocked(key.modifier)) {
            fill.color = color
            canvas.drawCircle(area.right - 7 * density, area.top + 8 * density, 2 * density, fill)
        }
        if (key.icon != 0) {
            drawIcon(canvas, key.icon, area.centerX(), area.centerY(), min(20 * density, room * 0.8f), color)
            // Holding Enter shows more
            if (key.type == KeyType.ENTER) {
                drawText(canvas, "…", area.right - besideKey - 9 * density, area.top + area.height() * 0.2f, room, 13f, color)
            }
            return
        }
        if (key.type == KeyType.SPACE) {
            drawText(canvas, spaceLabel, area.centerX(), area.centerY(), room, 12f, palette.keyHint)
            return
        }
        if (key.type != KeyType.TEXT) {
            drawText(canvas, waiting ?: key.main, area.centerX(), area.centerY(), room, 13f, color, look.bold)
            return
        }
        val hint = item.hint
        val shiftDown = if (hint.isEmpty()) 0f else area.height() * 0.09f
        drawText(canvas, item.label, area.centerX(), area.centerY() + shiftDown, room, 20f * look.scale, color, look.bold)
        if (hint.isNotEmpty()) {
            drawText(
                canvas, hint, area.right - besideKey - room * 0.24f, area.top + aboveKey + area.height() * 0.16f,
                room, 11f, palette.keyHint,
            )
        }
    }

    private fun drawKey(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        var x = left
        var y = top
        var x2 = right
        var y2 = bottom
        if (look.raised) {
            fill.color = ColorUtils.blendARGB(color, Color.BLACK, 0.28f)
            canvas.drawRoundRect(x, y, x2, y2, radius, radius, fill)
            val side = min(2.5f * density, (x2 - x) * 0.08f)
            x += side
            x2 -= side
            y += density
            y2 -= 4 * density
        }
        if (look.outline) {
            fill.color = ColorUtils.blendARGB(color, Color.WHITE, 0.45f)
            canvas.drawRoundRect(x, y, x2, y2, radius, radius, fill)
            y += density
        }
        fill.color = color
        if (look.shine == 0f && look.shade == 0f) {
            canvas.drawRoundRect(x, y, x2, y2, radius, radius, fill)
            return
        }
        val height = y2 - y
        fill.shader = gradients.getOrPut(color to height.roundToInt()) {
            LinearGradient(
                0f, 0f, 0f, height, ColorUtils.blendARGB(color, Color.WHITE, look.shine),
                ColorUtils.blendARGB(color, Color.BLACK, look.shade), Shader.TileMode.CLAMP,
            )
        }
        canvas.save()
        canvas.translate(x, y)
        canvas.drawRoundRect(0f, 0f, x2 - x, height, radius, radius, fill)
        canvas.restore()
        fill.shader = null
    }

    private fun hiddenModifier(): String? = when {
        modifiers.isActive(Modifier.CTRL) && placed.none { it.key.modifier == Modifier.CTRL } -> "Ctrl"
        modifiers.isActive(Modifier.ALT) && placed.none { it.key.modifier == Modifier.ALT } -> "Alt"
        else -> null
    }

    private fun drawIcon(canvas: Canvas, id: Int, x: Float, y: Float, size: Float, color: Int) {
        val icon = icons.getOrPut(id) { context.getDrawable(id)!!.mutate() }
        val half = (size / 2).toInt()
        icon.setTint(color)
        icon.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
        icon.draw(canvas)
    }

    /** Combining accents need something to sit on. */
    private fun visible(text: String) =
        if (text.isNotEmpty() && Character.getType(text[0]) == Character.NON_SPACING_MARK.toInt()) "◌$text" else text

    private fun drawText(canvas: Canvas, text: String, x: Float, y: Float, space: Float, size: Float, color: Int, bold: Boolean = false) {
        textPaint.color = color
        textPaint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        textPaint.textSize = size * density
        val textWidth = textPaint.measureText(text)
        val room = space - 2 * gap
        if (textWidth > room) textPaint.textSize *= room / textWidth
        canvas.drawText(text, x, y - (textPaint.ascent() + textPaint.descent()) / 2, textPaint)
    }

    /**
     * Popups, previews and the swipe trail change more often than the keys. The first two also extend above them, so the
     * parent view draws them.
     */
    fun drawOverlay(canvas: Canvas) {
        for (touch in touches.values) {
            if (touch.swiping) {
                val path = Path().apply { moveTo(touch.xs[0], touch.ys[0]) }
                for (i in 1 until touch.xs.size) path.lineTo(touch.xs[i], touch.ys[i])
                canvas.drawPath(path, trail)
            }
            val popup = touch.popup
            if (popup != null) {
                drawBubble(canvas, popup.area)
                popup.choices.forEachIndexed { index, choice ->
                    val left = popup.area.left + index * popup.cell
                    if (index == popup.selected) {
                        fill.color = palette.accent
                        canvas.drawRoundRect(
                            left + gap, popup.area.top + gap, left + popup.cell - gap, popup.area.bottom - gap,
                            radius, radius, fill,
                        )
                    }
                    val color = if (index == popup.selected) palette.onAccent else palette.keyText
                    val center = left + popup.cell / 2
                    val key = popup.keys?.get(index)
                    if (key != null && key.icon != 0) drawIcon(canvas, key.icon, center, popup.area.centerY(), 24 * density, color)
                    else if (key != null) drawText(canvas, choice, center, popup.area.centerY(), popup.cell - 4 * density, 15f, color)
                    else drawText(canvas, visible(choice), center, popup.area.centerY(), popup.cell, 21f, color)
                }
            } else if (hasPreview(touch)) {
                val area = previewArea(touch)
                drawBubble(canvas, area)
                val label = touch.target.key.text(modifiers, locale)
                drawText(canvas, visible(label), area.centerX(), area.centerY(), area.width(), 26f, palette.keyText, look.bold)
            }
        }
    }

    /** Whether a popup or preview covers something above the keys. */
    fun reachesAbove() = touches.values.any { touch ->
        val area = touch.popup?.area ?: if (hasPreview(touch)) previewArea(touch) else null
        area != null && area.top < 0
    }

    private fun hasPreview(touch: Touch) = touch.target.key.type == KeyType.TEXT && touch.target.key.main.isNotEmpty() &&
        !touch.swiping && !touch.done

    private fun previewArea(touch: Touch) = popupArea(touch.target.area, 1, 42 * density)

    private fun drawBubble(canvas: Canvas, area: RectF) {
        fill.color = palette.specialKey
        fill.setShadowLayer(4 * density, 0f, density, 0x60000000)
        canvas.drawRoundRect(area, radius * 1.5f, radius * 1.5f, fill)
        fill.clearShadowLayer()
    }

    private fun popupArea(key: RectF, count: Int, cell: Float, centered: Boolean = false): RectF {
        val left = (key.centerX() - (if (centered) count * cell else cell) / 2).coerceIn(0f, (width - count * cell).coerceAtLeast(0f))
        val height = 48 * density
        val top = (key.top - height).coerceAtLeast(-top.toFloat())
        return RectF(left, top, left + count * cell, top + height)
    }

    private fun redraw() {
        invalidate()
        redrawOverlay()
    }

    private fun redrawOverlay() {
        (parent as? View)?.invalidate()
    }

    // Touch

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                down(event.getPointerId(index), event.getX(index), event.getY(index))
            MotionEvent.ACTION_MOVE -> {
                moved(event)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> up(event.getPointerId(index), event.eventTime)
            MotionEvent.ACTION_CANCEL -> cancelTouches()
        }
        redraw()
        return true
    }

    private fun moved(event: MotionEvent) {
        for (i in 0 until event.pointerCount) {
            val touch = touches[event.getPointerId(i)] ?: continue
            val target = touch.target
            val swiping = touch.swiping
            val selected = touch.popup?.selected
            // Movements are bundled when the device is busy, and a swipe needs all of them
            for (h in 0 until event.historySize) {
                move(touch, event.getHistoricalX(i, h), event.getHistoricalY(i, h))
            }
            move(touch, event.getX(i), event.getY(i))
            // A resting finger always moves a little, which changes nothing
            if (touch.target !== target || touch.swiping != swiping) redraw()
            else if (touch.swiping || touch.popup?.selected != selected) redrawOverlay()
        }
    }

    private fun down(id: Int, x: Float, y: Float) {
        // When typing fast the next finger comes down before the last one is up
        for (touch in touches.values) if (touch.target.key.modifier == null) finish(touch)
        val target = find(x, y) ?: return
        val touch = Touch(target, x, y)
        touches[id] = touch
        if (vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val key = target.key
        if (key.modifier != null) {
            modifiers.press(key.modifier)
            listener.onModifiersChanged()
        } else if (key.repeats) {
            listener.onKey(key)
            repeat(touch, REPEAT_DELAY)
        } else {
            HandlerCompat.postDelayed(timer, { longPress(touch) }, touch, LONG_PRESS)
        }
    }

    private fun repeat(touch: Touch, delay: Long) {
        HandlerCompat.postDelayed(timer, {
            if (!touch.done) {
                listener.onKey(touch.target.key)
                repeat(touch, REPEAT_INTERVAL)
            }
        }, touch, delay)
    }

    private fun longPress(touch: Touch) {
        if (touch.done || touch.swiping || touch.sliding) return
        val key = touch.target.key
        if (key.type == KeyType.SPACE) {
            val after = style.next(styles) ?: return
            val keys = Layouts.layoutMenu.filter { it.style in styles }
            val cell = min(104 * density, width.toFloat() / keys.size)
            // Letting go at once takes the next one
            val next = keys.indexOfFirst { it.style == after }
            touch.popup = Popup(keys.map { it.main }, popupArea(touch.target.area, keys.size, cell, centered = true), cell, keys, next)
            touch.popupX = touch.x
        } else if (key.type == KeyType.ENTER) {
            val keys = Layouts.enterMenu
            val cell = 52 * density
            touch.popup = Popup(
                keys.map { it.description }, popupArea(touch.target.area, keys.size, cell), cell, keys, keys.lastIndex,
            )
            touch.popupX = touch.x
        } else if (key.type == KeyType.TEXT) {
            // A slow Ctrl+C is still Ctrl+C
            if (listOf(Modifier.CTRL, Modifier.ALT, Modifier.META).any { modifiers.isActive(it) }) return
            val choices = key.choices(modifiers, locale)
            if (choices.isEmpty()) return
            val cell = min(40 * density, width.toFloat() / choices.size)
            val area = popupArea(touch.target.area, choices.size, cell)
            // The first one goes under the finger, also at the right edge where the popup opens to the left
            val finger = ((touch.x - area.left) / cell).toInt().coerceIn(choices.indices)
            touch.popup = Popup(choices.drop(1).toMutableList().apply { add(finger, choices[0]) }, area, cell)
            touch.popup!!.selected = finger
        } else return
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        redraw()
    }

    private fun select(popup: Popup, x: Float) {
        popup.selected = ((x - popup.area.left) / popup.cell).toInt().coerceIn(popup.choices.indices)
    }

    private fun move(touch: Touch, x: Float, y: Float) {
        touch.x = x
        touch.y = y
        if (touch.done) return
        val key = touch.target.key
        val distance = hypot(x - touch.downX, y - touch.downY)
        when {
            touch.popup?.keys != null -> {
                // Moving a little is enough, wherever the finger is on the wide key
                val popup = touch.popup!!
                val steps = ((x - touch.popupX) / (popup.cell * 0.6f)).toInt()
                popup.selected = (popup.first + steps).coerceIn(popup.choices.indices)
            }
            touch.popup != null -> select(touch.popup!!, x)
            touch.swiping -> {
                touch.xs += x
                touch.ys += y
            }
            key.type == KeyType.SPACE -> {
                if (!touch.sliding && abs(x - touch.downX) > unit * 0.8f) {
                    touch.sliding = true
                    touch.slideX = x
                }
                val steps = ((x - touch.slideX) / (unit * 0.4f)).toInt()
                if (touch.sliding && steps != 0) {
                    touch.slideX += steps * unit * 0.4f
                    listener.onSpaceSlide(steps)
                }
            }
            key.modifier != null || key.repeats -> Unit
            touch.target.area.contains(x, y) || distance < unit * 0.4f -> {
                touch.xs += x
                touch.ys += y
            }
            swipeEnabled && key.isLetter && touches.values.count { !it.done } == 1 -> {
                touch.xs += x
                touch.ys += y
                touch.swiping = true
            }
            else -> {
                // Slid to another key
                val target = find(x, y) ?: return
                if (target !== touch.target && target.key.modifier == null && !target.key.repeats) {
                    touch.target = target
                    timer.removeCallbacksAndMessages(touch)
                    HandlerCompat.postDelayed(timer, { longPress(touch) }, touch, LONG_PRESS)
                }
            }
        }
    }

    private fun up(id: Int, time: Long) {
        val touch = touches[id] ?: return
        val modifier = touch.target.key.modifier
        if (modifier != null) {
            // Ctrl may be let go slightly before the key it was meant for
            for (other in touches.values) if (other.target.key.modifier == null) finish(other)
            modifiers.release(modifier, time)
            listener.onModifiersChanged()
        } else {
            finish(touch)
        }
        touches.remove(id)
    }

    /** Types what the touch stands for, once. */
    private fun finish(touch: Touch) {
        timer.removeCallbacksAndMessages(touch)
        if (touch.done) return
        touch.done = true
        val popup = touch.popup
        when {
            popup?.keys != null -> listener.onKey(popup.keys[popup.selected])
            popup != null -> listener.onText(popup.choices[popup.selected])
            touch.swiping -> listener.onSwipe(
                FloatArray(touch.xs.size) { touch.xs[it] / unit }, FloatArray(touch.ys.size) { touch.ys[it] / rowHeight },
            )
            touch.sliding || touch.target.key.repeats -> Unit
            else -> listener.onKey(touch.target.key, SwipeDecoder.Point(touch.downX / unit, touch.downY / rowHeight))
        }
        touch.popup = null
    }

    /** The layer changes while Fn is held, so that finger has to stay on Fn. */
    private fun keepModifierTouches() {
        for ((id, touch) in touches.toList()) {
            val modifier = touch.target.key.modifier
            val target = placed.filter { modifier != null && it.key.modifier == modifier }
                .minByOrNull { abs(it.area.centerX() - touch.downX) }
            if (target != null) {
                touch.target = target
            } else {
                timer.removeCallbacksAndMessages(touch)
                touch.done = true
                modifier?.let { modifiers.cancel(it) }
                touches -= id
            }
        }
    }

    fun cancelTouches() {
        timer.removeCallbacksAndMessages(null)
        for (touch in touches.values) {
            touch.done = true
            touch.target.key.modifier?.let { modifiers.cancel(it) }
        }
        touches.clear()
        redraw()
    }

    override fun onDetachedFromWindow() {
        cancelTouches()
        super.onDetachedFromWindow()
    }

    private fun find(x: Float, y: Float) = placed.minByOrNull {
        val dx = maxOf(it.area.left - x, 0f, x - it.area.right)
        val dy = maxOf(it.area.top - y, 0f, y - it.area.bottom)
        if (it.key.type == KeyType.TEXT && it.key.main.isEmpty()) Float.MAX_VALUE else dx * dx + dy * dy
    }

    // Screen readers

    override fun dispatchHoverEvent(event: MotionEvent) =
        accessibility.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    private inner class Accessibility : ExploreByTouchHelper(this) {
        override fun getVirtualViewAt(x: Float, y: Float) = find(x, y)?.let { placed.indexOf(it) } ?: INVALID_ID

        override fun getVisibleVirtualViews(ids: MutableList<Int>) {
            placed.forEachIndexed { index, item ->
                if (item.key.type != KeyType.TEXT || item.key.main.isNotEmpty()) ids += index
            }
        }

        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val item = placed.getOrNull(id)
            val key = item?.key
            node.contentDescription = when {
                key == null -> " "
                key.type == KeyType.TEXT -> key.text(modifiers, locale)
                key.modifier == Modifier.FN && modifiers.layerKey -> if (hasLetters) "Symbols" else "Letters"
                else -> key.description
            }.ifEmpty { " " }
            val area = Rect()
            item?.area?.roundOut(area)
            if (area.isEmpty) area.set(0, 0, 1, 1)
            @Suppress("DEPRECATION")
            node.setBoundsInParent(area)
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            if (key?.type == KeyType.ENTER) node.addAction(
                AccessibilityNodeInfoCompat.AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK, "Emoji"),
            )
            if (key?.type == KeyType.SPACE && styles.size > 1) node.addAction(
                AccessibilityNodeInfoCompat.AccessibilityActionCompat(AccessibilityNodeInfoCompat.ACTION_LONG_CLICK, "Next layout"),
            )
            if (key?.modifier != null) {
                node.isCheckable = true
                node.isChecked = modifiers.isActive(key.modifier)
            }
        }

        override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: Bundle?): Boolean {
            val key = placed.getOrNull(id)?.key ?: return false
            if (action == AccessibilityNodeInfoCompat.ACTION_LONG_CLICK && key.type == KeyType.ENTER) {
                listener.onKey(Layouts.enterMenu.last())
                return true
            }
            if (action == AccessibilityNodeInfoCompat.ACTION_LONG_CLICK && key.type == KeyType.SPACE) {
                val next = style.next(styles) ?: return false
                listener.onKey(Layouts.layoutMenu.first { it.style == next })
                return true
            }
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            if (key.modifier != null) {
                modifiers.press(key.modifier)
                modifiers.release(key.modifier, android.os.SystemClock.uptimeMillis())
                listener.onModifiersChanged()
            } else listener.onKey(key)
            invalidateVirtualView(id)
            redraw()
            return true
        }
    }

    private companion object {
        const val LONG_PRESS = 350L
        const val REPEAT_DELAY = 400L
        const val REPEAT_INTERVAL = 50L
    }
}
