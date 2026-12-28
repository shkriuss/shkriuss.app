package app.shkriuss.core.security

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.DeviceJoinRequest
import app.shkriuss.core.crypto.KeySetupResult
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The screens of an app that keeps a recovery key which is not its own:
 * they show its words and say whose they are, give nothing of it to
 * another app, and let the user put the app's own words in its place.
 */
@RunWith(RobolectricTestRunner::class)
class OtherKeptKeyScreensTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val reminders = AppName.of("reminders")
    private val sync = AppName.of("sync")

    /** An app with its keys from [own], that still keeps [other]. */
    private class Phone(val app: SoftwareKeysApp, val own: RecoveryKey, val other: RecoveryKey)

    /** The words [Phone.own] came when every key file but the kept one was gone, and so was the note: nothing could check them. */
    private fun phone(): Phone {
        val folder = File(temporary.newFolder(), "shk-keys")
        val app = softwareApp(folder)
        val setup = app.crypto.setup
        val (other, own) = setup.createRecoveryKey() to setup.createRecoveryKey()
        setup.storeDerivedKeys(other)
        setup.beginKeepRecoveryKey(other)!!.finish()
        listOf("record", "backup", "file-key").forEach { assertTrue(File(folder, it).delete()) }
        assertTrue(File(folder.path + "-recovery-key-id").delete())
        assertEquals(KeySetupResult.STORED, setup.storeDerivedKeys(own))
        return Phone(app, own, other)
    }

    private fun show(phone: Phone, background: QueuedDispatcher? = null): ShowViewModel {
        val model = ShowViewModel(phone.app.crypto, background ?: inline)
        model.onShow()
        background?.runAll()
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        return model
    }

    @Test
    fun itsWordsShowWithTheirShortNameAndThenTheAppsOwnWordsTakeTheirPlace() {
        val phone = phone()
        assertTrue(phone.app.crypto.status().keepsRecoveryKey)

        val model = show(phone)

        assertEquals(ShowWords(phone.other.words(), otherKeyId = phone.other.keyId.toString()), model.state.value)
        assertFalse("the security screen offers to keep the app's own", phone.app.crypto.status().keepsRecoveryKey)

        val enter = EnterViewModel(phone.app.crypto, startOver = false, background = inline)
        phone.own.words().forEach { enter.onWord(it) }
        enter.onCheck()
        val keeping = (enter.state.value as FlowKeeping).prompt
        assertNotNull("the app asks to keep them", keeping)
        enter.onPromptResult(keeping!!, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT), enter.state.value)
        assertEquals("no line about another key", ShowWords(phone.own.words()), show(phone).state.value)
    }

    /** The user may have closed the screen before they wrote the words down. */
    @Test
    fun itsWordsCanShowAgainUntilTheAppsOwnTakeTheirPlace() {
        val phone = phone()
        val security = SecurityViewModel(phone.app.crypto, inline)
        security.refresh()
        assertEquals("nobody opened the file yet", Pair(Kept.KEPT, false), security.state.value.let { Pair(it.kept, it.keepsOtherKey) })

        repeat(2) { time ->
            show(phone).onStop()

            security.refresh()
            assertEquals("time $time", Pair(Kept.NOT_KEPT, true), security.state.value.let { Pair(it.kept, it.keepsOtherKey) })
        }
        assertEquals(ShowWords(phone.other.words(), phone.other.keyId.toString()), show(phone).state.value)

        // A Keystore that fails for a moment is no reason to say that nothing is kept.
        phone.app.keystoreFails = true
        val model = ShowViewModel(phone.app.crypto, inline).also { it.onShow() }
        assertEquals(ShowNotNow, model.state.value)
        phone.app.keystoreFails = false

        phone.app.crypto.setup.beginKeepRecoveryKey(phone.own)!!.finish()
        security.refresh()
        assertEquals(Pair(Kept.KEPT, false), security.state.value.let { Pair(it.kept, it.keepsOtherKey) })
    }

    /** Until the user has seen the words, they may be the only copy. */
    @Test
    fun wordsThatTheScreenStoppedBeforeTheyShowedAreNotReplaced() {
        val phone = phone()
        val queued = QueuedDispatcher()

        val model = show(phone, queued)
        model.onStop()
        queued.runAll()

        assertEquals(ShowIntro(), model.state.value)
        assertTrue(phone.app.crypto.status().keepsRecoveryKey)
        assertNull(phone.app.crypto.setup.beginKeepRecoveryKey(phone.own))
    }

    @Test
    fun nothingOfItGoesToAnotherApp() {
        val phone = phone()
        val devicePublicKey = SoftwareKeysApp(File(temporary.newFolder(), "shk-keys"), sync).crypto.sync.makeDeviceKey(1).publicKey
        val join = DeviceJoinRequest.of(ByteArray(16) { it.toByte() }, "https://sync.example.workers.dev", devicePublicKey)!!
        HandoverMode.entries.forEach { mode ->
            val signs = mode == HandoverMode.SIGN_DEVICE
            val asker = if (signs) sync else reminders
            val model = HandoverViewModel(phone.app.crypto, asker, mode, inline, Random(7), inline, join = join.takeIf { signs })
            model.onAllow()
            model.onPromptResult((model.state.value as HandoverAsk).prompt!!, PromptOutcome.SUCCEEDED)

            assertEquals("$mode", HandoverKeepsOtherKey, model.state.value)
            assertNull("$mode", model.takeKeys())
            assertEquals("$mode: the asking app offers the 24 words", HandoverRefusal.NOT_KEEPER, closingRefusal(model.state.value))
        }
        assertTrue("nobody has seen its words", phone.app.crypto.status().keepsRecoveryKey)
    }

    @Test
    fun theAppLockAsksForAll24WordsInstead() {
        val phone = phone()
        val model = TurnOnViewModel(phone.app.crypto, unlockMark = { 0 }, onTurnedOn = {}, background = inline, random = Random(7))
        model.onContinue()

        model.onPromptResult((model.state.value as TurnOnReading).prompt!!, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnAllWords(WordEntry.empty(), keptUnreadable = true), model.state.value)
    }
}
