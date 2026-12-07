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
 * the field holds as many characters as the PIN. A window with no such
 * field never gets the PIN.
 */
internal object PinScreen {
    private const val SYSTEM_UI = "com.android.systemui"
    private const val LABELS = 40
    private const val LABEL_CHARS = 20
    private const val TYPE_TIMEOUT_MILLIS = 3_000L
    private const val TYPE_TRIES = 3

    /** True while the window in front belongs to the system and has a PIN field ([field]). */
    fun isShown(): Boolean = field() != null

    /**
     * True once the PIN field is in front and can take the PIN: it is
     * empty, enabled and has the focus. Android gives keys only to the
     * view with the focus, and the lock screen's PIN view takes them only
     * while it is enabled. Keys typed before that are lost.
     */
    fun isReady(): Boolean {
        val field = field() ?: return false
        return field.isFocused && field.isEnabled && fieldLength() == 0
    }

    /**
     * Types [pin] and presses Enter, once the PIN field is ready, and so
     * empty. Enter is pressed only when the field holds as many characters
     * as the PIN. Otherwise the field is emptied and the PIN typed again,
     * [TYPE_TRIES] times at most. A field that cannot be emptied stops it:
     * a new PIN after what is left could reach the right length with the
     * wrong digits. With no field, nothing is typed: the count could not be
     * checked. Returns null once Enter was pressed, or why it was not.
     */
    fun type(pin: String): String? {
        if (field() == null) return "nothing typed: no PIN field in front. Window in front: ${windowInFront()}"
        repeat(TYPE_TRIES) {
            TestDevice.shell("input text $pin")
            if (TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { fieldLength() == pin.length }) {
                TestDevice.shell("input keyevent KEYCODE_ENTER")
                return null
            }
            val held = fieldLength()
            if (!clearField(pin)) {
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
     * What the PIN field ([field]) of the window in front says of itself,
     * to show why it was not ready or did not hold the PIN.
     */
    private fun fieldInFront(): String {
        val field = field() ?: return "No editable or password view"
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
    private fun clearField(pin: String): Boolean {
        val deletes = List((fieldLength() ?: 0) + pin.length) { "KEYCODE_DEL" }.joinToString(" ")
        TestDevice.shell("input keyevent KEYCODE_MOVE_END $deletes")
        return TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { fieldLength() == 0 }
    }

    /**
     * The field that takes the PIN: the first editable view, as the system
     * prompt and Android 15's lock screen show. Android 17's lock screen
     * marks its PIN view as a password but not as editable, so a password
     * view counts too. Null when no system window is in front, or it has
     * no such view.
     */
    private fun field(): AccessibilityNodeInfo? {
        val nodes = systemNodes() ?: return null
        return nodes.firstOrNull { it.isEditable } ?: nodes.firstOrNull { it.isPassword }
    }

    /**
     * How many characters the PIN field holds. Android shows each one as a
     * dot, and shows the hint, or nothing, while the field is empty. Null
     * when there is no PIN field. A field that shows no dots never holds
     * the PIN's length, so Enter is not pressed.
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
