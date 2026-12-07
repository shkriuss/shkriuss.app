package app.shkriuss.core.crypto

import android.app.Activity
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.view.accessibility.AccessibilityNodeInfo
import app.shkriuss.core.testing.TestDevice
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

/**
 * Android's own system prompt, shown and answered in a test. It is the
 * `BiometricPrompt` of `android.hardware.biometrics`, with the same
 * authenticators the prompt keys are made for: a strong biometric or the
 * device credential. The emulator has no fingerprint enrolled, so Android
 * asks for the PIN, and the test types it as the shell user.
 *
 * A wrong PIN is never tried (see [ScreenLock]). Android 15 asks for the
 * PIN in a text field, and keys typed while that field is still being set
 * up can be lost. So Enter is pressed only once the field holds as many
 * characters as the PIN.
 */
internal object SystemPrompt {
    private const val SUCCEEDED = "succeeded"
    private const val SYSTEM_UI = "com.android.systemui"
    private const val BUTTON = "android.widget.Button"
    private const val PIN_PAD_BUTTONS = 10
    private const val PIN_SCREEN_TIMEOUT_MILLIS = 15_000L
    private const val ANSWER_TIMEOUT_SECONDS = 30L
    private const val CLOSE_TIMEOUT_MILLIS = 5_000L
    private const val TYPE_TIMEOUT_MILLIS = 3_000L
    private const val TYPE_TRIES = 3

    private var screen: Activity? = null

    /** True once the first prompt was shown. From then on the emulator must not be locked: see [openScreen]. */
    val screenIsOpen: Boolean get() = screen != null

    /**
     * Shows the prompt for [cryptoObject], types the PIN of the screen
     * lock and returns when Android says the prompt succeeded. Fails the
     * test if Android says anything else, or nothing. If the PIN is not
     * typed or Enter is not pressed, Android's own answer is the reason
     * given, when it came: it tells a fault from a slow emulator. A prompt
     * that did not succeed is cancelled, so that it does not stay in front
     * of the next one.
     */
    fun answer(cryptoObject: BiometricPrompt.CryptoObject) {
        val pin = ScreenLock.currentPin
        val screen = openScreen()
        val earlierClosed = TestDevice.waitUntil(CLOSE_TIMEOUT_MILLIS) { !pinScreenIsShown() }
        assertTrue("An earlier prompt is still in front: ${windowInFront()}", earlierClosed)
        val answers = LinkedBlockingQueue<String>()
        val cancel = CancellationSignal()
        TestDevice.instrumentation.runOnMainSync { show(screen, cryptoObject, cancel, answers) }
        val pinScreenReady = TestDevice.waitUntil(PIN_SCREEN_TIMEOUT_MILLIS) { answers.isNotEmpty() || pinScreenIsReady() }
        val answer = answers.poll() ?: if (!pinScreenReady) {
            "nothing typed: no PIN screen was ready. Window in front: ${windowInFront()}"
        } else {
            typePin(pin)?.let { answers.poll() ?: it }
                ?: answers.poll(ANSWER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                ?: "no answer. Window in front: ${windowInFront()}"
        }
        if (answer != SUCCEEDED) closeAfterFailure(cancel)
        assertEquals("The system prompt", SUCCEEDED, answer)
        TestDevice.waitUntil(CLOSE_TIMEOUT_MILLIS) { !pinScreenIsShown() }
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
    private fun typePin(pin: String): String? {
        if (pinField() == null) {
            if (!pinPadIsShown()) return "nothing typed: no PIN field and no number pad in front. Window in front: ${windowInFront()}"
            TestDevice.shell("input text $pin")
            TestDevice.shell("input keyevent KEYCODE_ENTER")
            return null
        }
        repeat(TYPE_TRIES) {
            TestDevice.shell("input text $pin")
            if (TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { pinFieldLength() == pin.length }) {
                TestDevice.shell("input keyevent KEYCODE_ENTER")
                return null
            }
            val held = pinFieldLength()
            if (!clearPinField(pin)) {
                return "Enter was not pressed: the PIN field held $held characters, not ${pin.length}, and could not be emptied"
            }
        }
        return "Enter was not pressed: after $TYPE_TRIES tries the PIN field never held ${pin.length} characters"
    }

    /**
     * Empties the PIN field: the cursor goes to the end, and every
     * character is deleted. False if the field is not empty in time.
     */
    private fun clearPinField(pin: String): Boolean {
        val deletes = List((pinFieldLength() ?: 0) + pin.length) { "KEYCODE_DEL" }.joinToString(" ")
        TestDevice.shell("input keyevent KEYCODE_MOVE_END $deletes")
        return TestDevice.waitUntil(TYPE_TIMEOUT_MILLIS) { pinFieldLength() == 0 }
    }

    /** Cancels a prompt that did not succeed, and waits until it has gone. */
    private fun closeAfterFailure(cancel: CancellationSignal) {
        cancel.cancel()
        TestDevice.waitUntil(CLOSE_TIMEOUT_MILLIS) { !pinScreenIsShown() }
    }

    /**
     * The empty screen of the test APK. It is opened at the first prompt
     * and stays open until the run ends.
     *
     * It is never closed, and never covered by another app, because
     * Android then saves a picture of it for the recent-apps view. On the
     * Android 17 emulator image that crashes Android's system process, in
     * the emulator's graphics driver (emulator-tests.md).
     */
    private fun openScreen(): Activity = screen ?: TestDevice.instrumentation.startActivitySync(
        Intent(TestDevice.context, PromptHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ).also { screen = it }

    private fun show(
        screen: Activity,
        cryptoObject: BiometricPrompt.CryptoObject,
        cancel: CancellationSignal,
        answers: LinkedBlockingQueue<String>,
    ) {
        val prompt = BiometricPrompt.Builder(screen)
            .setTitle("Instrumented test")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
            .build()
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                answers.add(SUCCEEDED)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                answers.add("error $errorCode: $errString")
            }
        }
        prompt.authenticate(cryptoObject, cancel, screen.mainExecutor, callback)
    }

    /**
     * True while the window in front belongs to the system and asks for
     * the PIN. Android 15 shows a field to type into. Android 17
     * shows a number pad: ten buttons or more, and no field.
     */
    private fun pinScreenIsShown(): Boolean {
        val nodes = systemNodes() ?: return false
        return nodes.any { it.isEditable || it.isPassword } || isPinPad(nodes)
    }

    /** True while the window in front is Android 17's number pad. */
    private fun pinPadIsShown(): Boolean = systemNodes()?.let(::isPinPad) ?: false

    private fun isPinPad(nodes: List<AccessibilityNodeInfo>): Boolean = nodes.count { it.className?.toString() == BUTTON } >= PIN_PAD_BUTTONS

    /**
     * True once the PIN screen is in front and can take the PIN. A text
     * field must also have the focus and be empty: keys typed before that
     * can be lost.
     */
    private fun pinScreenIsReady(): Boolean {
        if (!pinScreenIsShown()) return false
        val field = pinField() ?: return true
        return field.isFocused && pinFieldLength() == 0
    }

    /**
     * The text field that takes the PIN on Android 15. Null for Android
     * 17's number pad, or when no system window is in front.
     */
    private fun pinField(): AccessibilityNodeInfo? = systemNodes()?.firstOrNull { it.isEditable }

    /**
     * How many characters the PIN field holds. Android shows each one as a
     * dot, and shows the hint, or nothing, while the field is empty. Null
     * when there is no PIN field.
     */
    private fun pinFieldLength(): Int? {
        val field = pinField() ?: return null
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

    /** The window in front and how many views of each kind it holds, to say what was there when no PIN screen was found. */
    private fun windowInFront(): String {
        val root = TestDevice.instrumentation.uiAutomation.rootInActiveWindow ?: return "none"
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collect(root, nodes)
        val kinds = nodes.groupingBy { it.className?.toString()?.substringAfterLast('.') ?: "unknown" }.eachCount()
        return "${root.packageName}: ${kinds.toSortedMap().map { (kind, count) -> "$count $kind" }.joinToString(", ")}"
    }
}
