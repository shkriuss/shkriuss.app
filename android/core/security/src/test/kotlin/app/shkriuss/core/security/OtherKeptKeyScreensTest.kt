package app.shkriuss.core.security

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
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
import org.junit.Assert.assertThrows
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
    private class Phone(val app: SoftwareKeysApp, val own: RecoveryKey, val other: RecoveryKey, val keptFile: File)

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
        return Phone(app, own, other, File(folder, "recovery"))
    }

    private fun show(phone: Phone, background: QueuedDispatcher? = null): ShowViewModel {
        val model = ShowViewModel(phone.app.crypto, background ?: inline)
        model.onShow()
        background?.runAll()
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        return model
    }

    /** Whether the security screen says that the app's own key is kept here, and whether another one is. */
    private fun kept(model: SecurityViewModel): Pair<Kept?, OtherKeptKey> {
        model.refresh()
        return model.state.value.let { it.kept to it.otherKey }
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
        assertEquals("nobody opened the file yet", Kept.KEPT to OtherKeptKey.NONE, kept(security))

        repeat(2) { time ->
            show(phone).onStop()

            assertEquals("time $time", Kept.NOT_KEPT to OtherKeptKey.SHOWN, kept(security))
        }
        assertEquals(ShowWords(phone.other.words(), phone.other.keyId.toString()), show(phone).state.value)

        // A Keystore that fails for a moment is no reason to say that nothing is kept.
        phone.app.keystoreFails = true
        val model = ShowViewModel(phone.app.crypto, inline).also { it.onShow() }
        assertEquals(ShowNotNow, model.state.value)
        phone.app.keystoreFails = false

        // Nor is one prompt that could not open the file.
        val whole = phone.keptFile.readBytes()
        damage(phone.keptFile)
        assertEquals(ShowNotNow, show(phone).state.value)
        phone.keptFile.writeBytes(whole)

        phone.app.crypto.setup.beginKeepRecoveryKey(phone.own)!!.finish()
        assertEquals(Kept.KEPT to OtherKeptKey.NONE, kept(security))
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
        val devicePublicKey = SoftwareKeysApp(File(temporary.newFolder(), "shk-keys"), sync).crypto.sync.makeDeviceKey(1).publicKey
        val join = DeviceJoinRequest.of(ByteArray(16) { it.toByte() }, "https://sync.example.workers.dev", devicePublicKey)!!
        HandoverMode.entries.forEach { mode ->
            val phone = phone()
            val signs = mode == HandoverMode.SIGN_DEVICE
            val asker = if (signs) sync else reminders
            fun open() = HandoverViewModel(phone.app.crypto, asker, mode, inline, Random(7), inline, join = join.takeIf { signs })
            val model = open()
            model.onAllow()
            model.onPromptResult((model.state.value as HandoverAsk).prompt!!, PromptOutcome.SUCCEEDED)

            assertEquals("$mode", HandoverKeepsOtherKey, model.state.value)
            assertNull("$mode", model.takeKeys())
            assertEquals("$mode: the asking app offers the 24 words", HandoverRefusal.NOT_KEEPER, closingRefusal(model.state.value))

            // From now on the app does not pass for a keeper. The next request needs no prompt to find that out.
            assertFalse("$mode", phone.app.crypto.status().keepsRecoveryKey)
            val next = open().state.value
            if (signs) assertTrue("all 24 words sign", (next as HandoverAsk).withWords) else assertEquals("$mode", HandoverKeepsOtherKey, next)
            // Its own security screen says so too. Nobody has seen the words, so nothing takes their place.
            assertEquals("$mode", Kept.NOT_KEPT to OtherKeptKey.NOT_SHOWN, kept(SecurityViewModel(phone.app.crypto, inline)))
            assertNull("$mode", phone.app.crypto.setup.beginKeepRecoveryKey(phone.own))
        }
    }

    /** The words of the app are entered while the phone still keeps the other ones, which nobody saw: they are not kept, and the flow says so. */
    @Test
    fun theAppsOwnWordsAreNotCalledKeptWhileTheOtherKeyHoldsTheirPlace() {
        val phone = phone()
        assertThrows(BlobException::class.java) { phone.app.crypto.setup.beginReadOwnRecoveryKey().finish() }

        val enter = EnterViewModel(phone.app.crypto, startOver = false, background = inline)
        phone.own.words().forEach { enter.onWord(it) }
        enter.onCheck()

        assertEquals(FlowDone(Kept.NOT_KEPT), enter.state.value)
        assertEquals(ShowWords(phone.other.words(), otherKeyId = phone.other.keyId.toString()), show(phone).state.value)
    }

    @Test
    fun theAppLockAsksForAll24WordsInstead() {
        val phone = phone()
        val model = TurnOnViewModel(phone.app.crypto, unlockMark = { 0 }, onTurnedOn = {}, background = inline, random = Random(7))
        model.onContinue()

        model.onPromptResult((model.state.value as TurnOnReading).prompt!!, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnAllWords(WordEntry.empty(), keptUnreadable = true), model.state.value)

        val next = TurnOnViewModel(phone.app.crypto, unlockMark = { 0 }, onTurnedOn = {}, background = inline, random = Random(7))
        assertEquals("the next time without a prompt for a key that cannot help", TurnOnIntro(keeper = false), next.state.value)
    }
}
