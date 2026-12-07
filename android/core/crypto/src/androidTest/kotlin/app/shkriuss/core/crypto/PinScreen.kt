package app.shkriuss.core.crypto

import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import app.shkriuss.core.testing.TestDevice

/**
 * The window of the system that asks for the PIN of the screen lock, read
 * and typed into as the shell user. The system prompt ([SystemPrompt]) and
 * the lock screen ([ScreenLock.unlockPhone]) both ask in such a window.
 *
 * A wrong PIN is never tried (see [ScreenLock]). Keys typed while the PIN
 * screen is still being set up can be lost. So Enter is pressed only once
 * the screen counts as many digits as the PIN: in a PIN field, its dots;
 * on a number pad with no field, as Android 17's system prompt shows, the
 * count that the pad gives in its accessibility events.
 */
internal object PinScreen {
    private const val SYSTEM_UI = "com.android.systemui"
    private const val BUTTON = "android.widget.Button"
    private const val PIN_PAD_BUTTONS = 10
    private const val LABELS = 40
    private const val LABEL_CHARS = 20
    private const val TYPE_TIMEOUT_MILLIS = 3_000L
    private const val TYPE_TRIES = 3

    /** The number of digits that the number pad said it holds in its last event. Null before it said any. */
    @Volatile
    private var padCount: Int? = null

    /** When the test began to listen to the number pad. Events made before then belong to an earlier PIN screen. */
    @Volatile
    private var listeningSince = 0L

    /** Whether the run's output already says that a number pad was counted. */
    private var padNoted = false

    /**
     * True while the window in front belongs to the system and asks for
     * the PIN: in a field ([field]), or on a number pad ([isPad]).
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
     * field, a number pad must be in front. Its readiness cannot be read,
     * but its count shows any key that was lost.
     */
    fun isReady(): Boolean {
        if (!isShown()) return false
        val field = field() ?: return padIsShown()
        return field.isFocused && field.isEnabled && fieldLength() == 0
    }

    /**
     * Types [pin] and presses Enter, once the PIN screen is ready. Enter is
     * pressed only when the screen counts as many digits as the PIN.
     * Otherwise what was typed is deleted and the PIN typed again,
     * [TYPE_TRIES] times at most. What cannot be deleted stops it: a new
     * PIN after what is left could reach the right count with the wrong
     * digits. With neither a field nor a number pad, nothing is typed.
     * Returns null once Enter was pressed, or why it was not.
     */
    fun type(pin: String): String? {
        if (field() != null) return typeCounted(pin, ::fieldLength, ::fieldInFront)
        if (!padIsShown()) return "nothing typed: no PIN field and no number pad in front. Window in front: ${windowInFront()}"
        val automation = TestDevice.instrumentation.uiAutomation
        padCount = null
        listeningSince = SystemClock.uptimeMillis()
        automation.setOnAccessibilityEventListener(::hearPad)
        try {
            // A pad that gave no count got no digit: it gives one for each digit.
            val failure = typeCounted(pin, { padCount ?: 0 }, ::padInFront)
            if (failure == null && !padNoted) {
                padNoted = true
                TestDevice.note("The PIN went to a number pad with no field. Enter was pressed once the pad's events counted ${pin.length} digits.")
            }
            return failure
        } finally {
            automation.setOnAccessibilityEventListener(null)
        }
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
     * Types [pin] until [count] says the screen holds as many digits, then
     * presses Enter. Between tries, what was typed is deleted. [inFront]
     * says what the screen showed, when Enter was not pressed.
     */
    private fun typeCounted(pin: String, count: () -> Int?, inFront: () -> String): String? {
        repeat(TYPE_TRIES) {
            TestDevice.shell("input text $pin")
            if (TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { count() == pin.length }) {
                TestDevice.shell("input keyevent KEYCODE_ENTER")
                return null
            }
            val held = count()
            if (!deleteTyped(pin, count)) {
                return "Enter was not pressed: the PIN screen counted ${held ?: "no"} digits, not ${pin.length}, and could not be emptied. ${inFront()}"
            }
        }
        return "Enter was not pressed: after $TYPE_TRIES tries the PIN screen never counted ${pin.length} digits. ${inFront()}"
    }

    /**
     * Deletes what was typed: the cursor of a field goes to the end, and a
     * delete goes for each digit counted and each digit of [pin]. False if
     * [count] does not come to zero in time.
     */
    private fun deleteTyped(pin: String, count: () -> Int?): Boolean {
        val deletes = List((count() ?: 0) + pin.length) { "KEYCODE_DEL" }.joinToString(" ")
        TestDevice.shell("input keyevent KEYCODE_MOVE_END $deletes")
        return TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { count() == 0 }
    }

    /**
     * Takes the count of the number pad from the system's accessibility
     * events. For each digit added or deleted, the pad says it changed a
     * text marked as a password, from how many dots to how many. Only
     * counts are read, never the text.
     */
    private fun hearPad(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED || !event.isPassword) return
        if (event.packageName?.toString() != SYSTEM_UI || event.eventTime < listeningSince) return
        val before = event.beforeText?.length ?: return
        padCount = before + event.addedCount - event.removedCount
    }

    /** What the number pad counted, to show why Enter was not pressed. */
    private fun padInFront(): String = padCount?.let { "The number pad's events counted $it digits." }
        ?: "No event of the number pad gave a count. Window in front: ${windowInFront()}"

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

    /** True while the window in front is a number pad of the system with no PIN field. */
    private fun padIsShown(): Boolean = systemNodes()?.let(::isPad) ?: false

    /** True when [nodes] hold a number pad: ten buttons or more, as Android 17's system prompt shows. */
    private fun isPad(nodes: List<AccessibilityNodeInfo>): Boolean = nodes.count { it.className?.toString() == BUTTON } >= PIN_PAD_BUTTONS

    /**
     * The field that takes the PIN: the first editable view, as Android 15
     * shows. Android 17's lock screen marks its PIN view as a password but
     * not as editable, so a password view counts too. Null when no system
     * window is in front, or it has no such view, as on a number pad.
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
