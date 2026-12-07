package app.shkriuss.core.crypto

import android.view.accessibility.AccessibilityNodeInfo
import app.shkriuss.core.testing.TestDevice

/**
 * The window of the system that asks for the PIN of the screen lock, read
 * and typed into as the shell user. The system prompt ([SystemPrompt]) and
 * the lock screen ([ScreenLock.unlockPhone]) both ask in such a window.
 *
 * A wrong PIN is never tried (see [ScreenLock]). Keys typed while a PIN
 * field is still being set up can be lost. So Enter is pressed only once
 * the field holds as many characters as the PIN.
 */
internal object PinScreen {
    private const val SYSTEM_UI = "com.android.systemui"
    private const val BUTTON = "android.widget.Button"
    private const val PIN_PAD_BUTTONS = 10
    private const val DIGITS = 10
    private const val LABELS = 40
    private const val LABEL_CHARS = 20
    private const val TYPE_TIMEOUT_MILLIS = 3_000L
    private const val TYPE_TRIES = 3

    /**
     * True while the window in front belongs to the system and asks for
     * the PIN. Android 15 shows a field to type into. Android 17
     * shows a number pad, and no field (see [isPad]).
     */
    fun isShown(): Boolean {
        val nodes = systemNodes() ?: return false
        return nodes.any { it.isEditable || it.isPassword } || isPad(nodes)
    }

    /**
     * True once the PIN screen is in front and can take the PIN. A text
     * field must also be empty and, with [needsFocus], have the focus:
     * keys typed before that can be lost. With no field, the number pad
     * must be in front.
     */
    fun isReady(needsFocus: Boolean): Boolean {
        if (!isShown()) return false
        val field = field() ?: return padIsShown()
        return (field.isFocused || !needsFocus) && fieldLength() == 0
    }

    /**
     * Types [pin] and presses Enter, once the PIN screen is ready. In a
     * text field, which is empty then, Enter is pressed only when the field
     * holds as many characters as the PIN. Otherwise the field is emptied
     * and the PIN typed again, [TYPE_TRIES] times at most. A field that
     * cannot be emptied stops it: a new PIN after what is left could reach
     * the right length with the wrong digits. With no text field, only a
     * number pad in front gets the PIN: a field missed in one read of the
     * window must not get it unchecked. Returns null once Enter was
     * pressed, or why it was not.
     */
    fun type(pin: String): String? {
        if (field() == null) {
            if (!padIsShown()) return "nothing typed: no PIN field and no number pad in front. Window in front: ${windowInFront()}"
            TestDevice.shell("input text $pin")
            TestDevice.shell("input keyevent KEYCODE_ENTER")
            return null
        }
        repeat(TYPE_TRIES) {
            TestDevice.shell("input text $pin")
            if (TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { fieldLength() == pin.length }) {
                TestDevice.shell("input keyevent KEYCODE_ENTER")
                return null
            }
            val held = fieldLength()
            if (!clearField(pin)) {
                return "Enter was not pressed: the PIN field held $held characters, not ${pin.length}, and could not be emptied"
            }
        }
        return "Enter was not pressed: after $TYPE_TRIES tries the PIN field never held ${pin.length} characters"
    }

    /**
     * The window in front, how many views of each kind it holds, and the
     * short labels it shows, to say what was there when no PIN screen was
     * found. The emulator holds no one's data.
     */
    fun windowInFront(): String {
        val root = TestDevice.instrumentation.uiAutomation.rootInActiveWindow ?: return "none"
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collect(root, nodes)
        val kinds = nodes.groupingBy { it.className?.toString()?.substringAfterLast('.') ?: "unknown" }.eachCount()
        val labels = nodes.mapNotNull { node ->
            val label = (node.text ?: node.contentDescription)?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            "${node.className?.toString()?.substringAfterLast('.')} '${label.take(LABEL_CHARS)}'"
        }
        return "${root.packageName}: ${kinds.toSortedMap().map { (kind, count) -> "$count $kind" }.joinToString(", ")}. " +
            "Labels: ${labels.take(LABELS).joinToString(", ")}"
    }

    /**
     * Empties the PIN field: the cursor goes to the end, and every
     * character is deleted. False if the field is not empty in time.
     */
    private fun clearField(pin: String): Boolean {
        val deletes = List((fieldLength() ?: 0) + pin.length) { "KEYCODE_DEL" }.joinToString(" ")
        TestDevice.shell("input keyevent KEYCODE_MOVE_END $deletes")
        return TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { fieldLength() == 0 }
    }

    /** True while the window in front is Android 17's number pad. */
    private fun padIsShown(): Boolean = systemNodes()?.let(::isPad) ?: false

    /**
     * True when [nodes] hold a number pad: ten buttons or more, as the
     * system prompt shows, or a key for each of the ten digits, as Android
     * 17's lock screen shows, whose keys are not buttons.
     */
    private fun isPad(nodes: List<AccessibilityNodeInfo>): Boolean {
        if (nodes.count { it.className?.toString() == BUTTON } >= PIN_PAD_BUTTONS) return true
        val keys = nodes.flatMap { node -> listOfNotNull(node.text, node.contentDescription).mapNotNull { digitOf(it.toString().trim()) } }
        return keys.toSet().size == DIGITS
    }

    /** The digit a key shows: a label that starts with it and holds no other digit, such as "2" or "2 ABC". */
    private fun digitOf(label: String): Char? = label.firstOrNull()?.takeIf { it.isDigit() && label.drop(1).none(Char::isDigit) }

    /**
     * The text field that takes the PIN on Android 15. Null for Android
     * 17's number pad, or when no system window is in front.
     */
    private fun field(): AccessibilityNodeInfo? = systemNodes()?.firstOrNull { it.isEditable }

    /**
     * How many characters the PIN field holds. Android shows each one as a
     * dot, and shows the hint, or nothing, while the field is empty. Null
     * when there is no PIN field.
     */
    private fun fieldLength(): Int? {
        val field = field() ?: return null
        return if (field.isShowingHintText) 0 else field.text?.length ?: 0
    }

    /** Every view of the window in front, if it belongs to the system. Null for any other window. */
    private fun systemNodes(): List<AccessibilityNodeInfo>? {
        val root = TestDevice.instrumentation.uiAutomation.rootInActiveWindow ?: return null
        if (root.packageName != SYSTEM_UI) return null
        return mutableListOf<AccessibilityNodeInfo>().also { collect(root, it) }
    }

    private fun collect(node: AccessibilityNodeInfo, nodes: MutableList<AccessibilityNodeInfo>) {
        nodes += node
        for (index in 0 until node.childCount) node.getChild(index)?.let { collect(it, nodes) }
    }
}
