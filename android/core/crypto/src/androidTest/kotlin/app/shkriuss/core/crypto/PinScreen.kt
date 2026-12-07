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
    private const val LABELS = 40
    private const val LABEL_CHARS = 20
    private const val TYPE_TIMEOUT_MILLIS = 3_000L
    private const val TYPE_TRIES = 3

    /**
     * True while the window in front belongs to the system and asks for
     * the PIN. Android 15 shows a field to type into. Android 17's system
     * prompt shows a number pad, and no field (see [isPad]).
     */
    fun isShown(): Boolean {
        val nodes = systemNodes() ?: return false
        return nodes.any { it.isEditable || it.isPassword } || isPad(nodes)
    }

    /**
     * True once the PIN screen is in front and can take the PIN. A field
     * must be empty, enabled and have the focus: Android gives keys only to
     * the view with the focus, and the lock screen's PIN view takes them
     * only while it is enabled. Keys typed before that are lost. With no
     * field, the system prompt's number pad must be in front. The lock
     * screen ([lockScreen]) always needs a field ([field]).
     */
    fun isReady(lockScreen: Boolean): Boolean {
        if (!isShown()) return false
        val field = field(lockScreen) ?: return !lockScreen && padIsShown()
        return field.isFocused && field.isEnabled && fieldLength(lockScreen) == 0
    }

    /**
     * Types [pin] and presses Enter, once the PIN screen is ready. In a
     * field, which is empty then, Enter is pressed only when the field
     * holds as many characters as the PIN. Otherwise the field is emptied
     * and the PIN typed again, [TYPE_TRIES] times at most. A field that
     * cannot be emptied stops it: a new PIN after what is left could reach
     * the right length with the wrong digits. With no field, only the
     * system prompt's number pad gets the PIN: a field missed in one read
     * of the window must not get it unchecked, and the lock screen
     * ([lockScreen]) never gets it unchecked. Returns null once Enter was
     * pressed, or why it was not.
     */
    fun type(pin: String, lockScreen: Boolean): String? {
        if (field(lockScreen) == null) {
            if (lockScreen || !padIsShown()) return "nothing typed: no PIN field and no number pad in front. Window in front: ${windowInFront()}"
            TestDevice.shell("input text $pin")
            TestDevice.shell("input keyevent KEYCODE_ENTER")
            return null
        }
        repeat(TYPE_TRIES) {
            TestDevice.shell("input text $pin")
            if (TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { fieldLength(lockScreen) == pin.length }) {
                TestDevice.shell("input keyevent KEYCODE_ENTER")
                return null
            }
            val held = fieldLength(lockScreen)
            if (!clearField(pin, lockScreen)) {
                return "Enter was not pressed: the PIN field held $held characters, not ${pin.length}, and could not be emptied. ${fieldInFront()}"
            }
        }
        return "Enter was not pressed: after $TYPE_TRIES tries the PIN field never held ${pin.length} characters. ${fieldInFront()}"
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
            "Labels: ${labels.take(LABELS).joinToString(", ")}. ${fieldInFront()}"
    }

    /**
     * What the first editable or password view of the window in front
     * says of itself, to show why it did not count as a ready PIN field.
     */
    private fun fieldInFront(): String {
        val field = systemNodes()?.firstOrNull { it.isEditable || it.isPassword } ?: return "No editable or password view"
        val marks = listOf(
            "editable" to field.isEditable,
            "password" to field.isPassword,
            "focused" to field.isFocused,
            "enabled" to field.isEnabled,
            "showing its hint" to field.isShowingHintText,
        ).joinToString(", ") { (mark, set) -> if (set) mark else "not $mark" }
        return "PIN view: ${field.className?.toString()?.substringAfterLast('.')}, $marks, ${field.text?.length ?: "no"} characters"
    }

    /**
     * Empties the PIN field: the cursor goes to the end, and every
     * character is deleted. False if the field is not empty in time.
     */
    private fun clearField(pin: String, lockScreen: Boolean): Boolean {
        val deletes = List((fieldLength(lockScreen) ?: 0) + pin.length) { "KEYCODE_DEL" }.joinToString(" ")
        TestDevice.shell("input keyevent KEYCODE_MOVE_END $deletes")
        return TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { fieldLength(lockScreen) == 0 }
    }

    /** True while the window in front is the number pad of Android 17's system prompt. */
    private fun padIsShown(): Boolean = systemNodes()?.let(::isPad) ?: false

    /** True when [nodes] hold a number pad: ten buttons or more, as Android 17's system prompt shows. */
    private fun isPad(nodes: List<AccessibilityNodeInfo>): Boolean = nodes.count { it.className?.toString() == BUTTON } >= PIN_PAD_BUTTONS

    /**
     * The field that takes the PIN: an editable view, as Android 15 shows.
     * Android 17's lock screen marks its PIN view as a password but not as
     * editable, so with [lockScreen] such a view counts too. Null for the
     * system prompt's number pad, or when no system window is in front.
     */
    private fun field(lockScreen: Boolean): AccessibilityNodeInfo? {
        val nodes = systemNodes() ?: return null
        return nodes.firstOrNull { it.isEditable } ?: nodes.firstOrNull { lockScreen && it.isPassword }
    }

    /**
     * How many characters the PIN field holds. Android shows each one as a
     * dot, and shows the hint, or nothing, while the field is empty. Null
     * when there is no PIN field. A field that shows no dots never holds
     * the PIN's length, so Enter is not pressed.
     */
    private fun fieldLength(lockScreen: Boolean): Int? {
        val field = field(lockScreen) ?: return null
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
