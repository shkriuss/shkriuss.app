package app.shkriuss.core.crypto

import android.app.Activity
import android.content.Intent
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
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
 * The PIN is typed as [PinScreen] says. Android 15 asks for it in a text
 * field, which a keyboard app serves: keys typed before the field has the
 * focus can be lost. Android 17 asks for it on a number pad.
 */
internal object SystemPrompt {
    private const val SUCCEEDED = "succeeded"
    private const val PIN_SCREEN_TIMEOUT_MILLIS = 15_000L
    private const val ANSWER_TIMEOUT_SECONDS = 30L
    private const val CLOSE_TIMEOUT_MILLIS = 5_000L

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
        val earlierClosed = TestDevice.waitUntil(CLOSE_TIMEOUT_MILLIS) { !PinScreen.isShown() }
        assertTrue("An earlier prompt is still in front: ${PinScreen.windowInFront()}", earlierClosed)
        val answers = LinkedBlockingQueue<String>()
        val cancel = CancellationSignal()
        TestDevice.instrumentation.runOnMainSync { show(screen, cryptoObject, cancel, answers) }
        val pinScreenReady = TestDevice.waitUntil(PIN_SCREEN_TIMEOUT_MILLIS) { answers.isNotEmpty() || PinScreen.isReady() }
        val answer = answers.poll() ?: if (!pinScreenReady) {
            "nothing typed: no PIN screen was ready. Window in front: ${PinScreen.windowInFront()}"
        } else {
            PinScreen.type(pin)?.let { answers.poll() ?: it }
                ?: answers.poll(ANSWER_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                ?: "no answer. Window in front: ${PinScreen.windowInFront()}"
        }
        if (answer != SUCCEEDED) closeAfterFailure(cancel)
        assertEquals("The system prompt", SUCCEEDED, answer)
        TestDevice.waitUntil(CLOSE_TIMEOUT_MILLIS) { !PinScreen.isShown() }
    }

    /** Cancels a prompt that did not succeed, and waits until it has gone. */
    private fun closeAfterFailure(cancel: CancellationSignal) {
        cancel.cancel()
        TestDevice.waitUntil(CLOSE_TIMEOUT_MILLIS) { !PinScreen.isShown() }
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
}
