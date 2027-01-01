package org.terminalkeyboard.app

enum class Modifier { SHIFT, CTRL, ALT, META, FN }

/**
 * Tap a modifier to apply it to the next key, double-tap to lock it, or hold it while pressing
 * other keys.
 */
class Modifiers {
    private enum class State { OFF, ONCE, LOCKED }

    private val states = Modifier.entries.associateWithTo(mutableMapOf()) { State.OFF }
    private val lastTap = mutableMapOf<Modifier, Long>()
    private val held = mutableSetOf<Modifier>()
    private val usedWhileHeld = mutableSetOf<Modifier>()

    /** A capital for the start of a sentence. Unlike [shift] it only affects letters. */
    var autoShift = false

    /** Fn is a phone-style "?123" key: a tap switches the layer until the next tap. */
    var layerKey = false
        set(value) {
            if (field != value) states[Modifier.FN] = State.OFF
            field = value
        }

    /** The page with the arrows, behind "?123". */
    var secondPage = false
        get() = field && isActive(Modifier.FN)
        private set

    fun turnPage() {
        usedWhileHeld += held
        secondPage = !secondPage
    }

    /** Back to the letters after a tap on "?123". */
    fun leaveLayer() {
        if (layerKey) states[Modifier.FN] = State.OFF
    }

    fun press(modifier: Modifier) {
        if (modifier == Modifier.FN && !isActive(modifier)) secondPage = false
        held += modifier
        usedWhileHeld -= modifier
    }

    fun release(modifier: Modifier, time: Long) {
        held -= modifier
        if (usedWhileHeld.remove(modifier)) return
        if (modifier == Modifier.FN && layerKey) {
            states[modifier] = if (states[modifier] == State.OFF) State.LOCKED else State.OFF
            return
        }
        val doubleTap = time - (lastTap[modifier] ?: -DOUBLE_TAP) < DOUBLE_TAP
        val wasAutomatic = modifier == Modifier.SHIFT && autoShift
        if (wasAutomatic) autoShift = false
        states[modifier] = when {
            states[modifier] == State.LOCKED -> State.OFF
            doubleTap -> State.LOCKED
            wasAutomatic || states[modifier] == State.ONCE -> State.OFF
            else -> State.ONCE
        }
        // Unlocking must not count as the first tap of the next double tap
        if (states[modifier] == State.OFF && !wasAutomatic) lastTap -= modifier else lastTap[modifier] = time
        // Ctrl among the symbols is nearly always for a letter, but beside the arrows it is for those
        if (modifier != Modifier.SHIFT && !secondPage && states[modifier] != State.OFF) leaveLayer()
    }

    /** A touch on the modifier was taken away by the system. */
    fun cancel(modifier: Modifier) {
        held -= modifier
        usedWhileHeld -= modifier
    }

    /** Call after any other key was used. */
    fun keyUsed() {
        usedWhileHeld += held
        for (modifier in Modifier.entries) if (states[modifier] == State.ONCE) states[modifier] = State.OFF
        lastTap.clear()
        autoShift = false
    }

    fun reset() {
        held.clear()
        usedWhileHeld.clear()
        lastTap.clear()
        states.keys.forEach { states[it] = State.OFF }
        autoShift = false
    }

    fun isLocked(modifier: Modifier) = states[modifier] == State.LOCKED

    fun isActive(modifier: Modifier) = modifier in held || states[modifier] != State.OFF ||
        modifier == Modifier.SHIFT && autoShift

    /** Shift as it applies to symbols: caps lock doesn't. */
    val shift get() = Modifier.SHIFT in held || states[Modifier.SHIFT] == State.ONCE
    val capsLock get() = isLocked(Modifier.SHIFT)

    private companion object {
        const val DOUBLE_TAP = 400L
    }
}
