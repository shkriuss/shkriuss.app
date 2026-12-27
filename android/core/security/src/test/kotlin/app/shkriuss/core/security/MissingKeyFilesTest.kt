package app.shkriuss.core.security

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.FileKey
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.design.ShkTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Key files of an app went missing (docs/security/crypto-design.md, "A
 * damaged or missing keyset file"), with real keys on the stand-in for the
 * Keystore. Whatever is missing, the security screen has a button for the
 * 24 words, the words bring everything back, and no screen sends the user
 * to a new recovery key that would close the files for good.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHostApp::class)
@OptIn(SecurityScreenSamples::class)
class MissingKeyFilesTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()
    private val temporary = TemporaryFolder()

    /** The plain activity is in no manifest, so it is added to Robolectric's package manager first. */
    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(temporary).around(compose)

    private val shown = mutableStateOf(SecurityState())
    private var enters = 0
    private var shows = 0
    private var startsOver = 0

    @Before
    fun showTheSecurityScreen() {
        val actions = SecurityActions(onEnter = { enters++ }, onShow = { shows++ }, onStartOverCreate = { startsOver++ })
        compose.setContent { ShkTheme { SecurityContent(shown.value, previewBuild = false, actions = actions) } }
    }

    private fun text(id: Int): String = compose.activity.getString(id)

    private fun isThere(id: Int): Boolean = compose.onAllNodes(hasText(text(id))).fetchSemanticsNodes().isNotEmpty()

    private fun tap(id: Int) {
        compose.onNode(hasText(text(id)) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** An app after a finished setup with one file, whose key files [missing] are gone. */
    private inner class Phone(val missing: List<String>, val kept: Boolean, val locked: Boolean) {
        private val folder = File(temporary.newFolder(), "shk-keys")
        val app: SoftwareKeysApp = softwareApp(folder)
        val key: RecoveryKey = app.crypto.setup.createRecoveryKey()
        private val fileKey: FileKey
        private val wrapped: ByteArray

        init {
            app.crypto.setup.storeDerivedKeys(key)
            fileKey = app.crypto.files.newFileKey()
            wrapped = app.crypto.files.wrap(FILE_ID, fileKey)
            if (kept) app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
            if (locked) app.crypto.appLock.beginTurnOn(app.crypto.setup.checkAllWords(key)!!).finish()
            missing.forEach { assertTrue(File(folder, it).delete()) }
        }

        /** What the security screen shows now. */
        fun look(): SecurityState {
            val model = SecurityViewModel(app.crypto, inline)
            model.refresh()
            shown.value = model.state.value
            compose.waitForIdle()
            return model.state.value
        }

        /** Whether the app's file still opens, after the system prompt if the app lock is on: new keyset files lock the app. */
        fun fileOpens(): Boolean {
            if (app.crypto.appLock.state() == AppLockState.ON) app.crypto.appLock.beginUnlock().finish()
            return runCatching { app.crypto.files.unwrap(FILE_ID, wrapped) }.isSuccess
        }

        override fun toString() = "missing $missing, the phone keeps the words: $kept, app lock on: $locked"
    }

    /** Every way in which key files can go missing, for a phone that keeps the recovery key or not, with the app lock on or off. */
    private fun phones(files: List<List<String>> = everyLoss): Sequence<Phone> = sequence {
        for (missing in files) for (kept in listOf(true, false)) for (locked in listOf(true, false)) yield(Phone(missing, kept, locked))
    }

    /** Enters the words, as after a tap on the button. */
    private fun enterTheWords(phone: Phone) {
        val model = EnterViewModel(phone.app.crypto, startOver = false, background = inline)
        phone.key.words().forEach(model::onWord)
        model.onCheck()
        val end = model.state.value
        assertTrue("$phone: $end", if (phone.kept) end is FlowDone && end.kept == Kept.KEPT else end is FlowKeeping)
    }

    @Test
    fun whateverIsMissingAButtonAsksForTheWordsAndTheyBringEverythingBack() = phones().forEach { phone ->
        phone.look()
        assertFalse("$phone: no word of a new app", isThere(R.string.sec_no_key) || isThere(R.string.sec_create))
        enters = 0
        tap(if ("record" in phone.missing) R.string.sec_finish else R.string.sec_show_enter)
        assertEquals("$phone", 1, enters)

        enterTheWords(phone)

        val after = phone.look()
        assertEquals("$phone", RecoveryKeyState.SET_UP, after.recoveryKey)
        assertEquals("$phone", phone.key.keyId.toString(), after.keyId)
        assertFalse("$phone", after.keysAreMissing || after.needsRepair || isThere(R.string.sec_section_missing))
        assertTrue("$phone", phone.fileOpens())
    }

    @Test
    fun whileThePhoneKeepsTheWordsTheScreenShowsThemAndNobodyStartsOver() = phones().filter { it.kept }.forEach { phone ->
        phone.look()
        assertTrue("$phone", isThere(R.string.sec_words_kept_here))
        assertFalse("$phone", isThere(R.string.sec_start_over))
        shows = 0
        tap(R.string.sec_show)
        assertEquals("$phone", 1, shows)

        val model = ShowViewModel(phone.app.crypto, inline)
        model.onShow()
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        assertEquals("$phone", ShowWords(phone.key.words()), model.state.value)
    }

    @Test
    fun whoeverLostTheWordsCanStartOverOnceTheAppLockIsOffAndIsWarnedAboutTheFiles() =
        phones(everyLoss.filter { "record" in it }).filter { !it.kept }.forEach { phone ->
            val state = phone.look()
            // Without `file-key` nothing says that the app lock was on. It is off then, and turning it off brings nothing back.
            val lockIsOn = phone.locked && "file-key" !in phone.missing
            assertEquals("$phone", if (lockIsOn) AppLockState.ON else AppLockState.OFF, state.appLock)
            assertEquals("$phone", lockIsOn, isThere(R.string.sec_unfinished_app_lock))
            assertEquals("$phone", !lockIsOn, isThere(R.string.sec_start_over))
            if (lockIsOn) return@forEach

            startsOver = 0
            tap(R.string.sec_start_over)
            val losesFiles = "file-key" in phone.missing
            assertEquals("$phone", losesFiles, isThere(R.string.sec_start_over_text_files))
            assertEquals("$phone", !losesFiles, isThere(R.string.sec_start_over_text))
            assertEquals("$phone: only a tap in the dialog starts over", 0, startsOver)
            // The buttons of a dialog do not scroll.
            compose.onNode(hasText(text(R.string.sec_start_over_create)) and hasClickAction()).performClick()
            compose.waitForIdle()
            assertEquals("$phone", 1, startsOver)
        }

    @Test
    fun anAppThatNeverHadARecoveryKeyStillOffersANewOne() {
        val app = softwareApp(File(temporary.newFolder(), "shk-keys"))
        // Its first file has made a random key for files.
        app.crypto.files.wrap(FILE_ID, app.crypto.files.newFileKey())
        val model = SecurityViewModel(app.crypto, inline)
        model.refresh()
        shown.value = model.state.value
        compose.waitForIdle()

        assertEquals(RecoveryKeyState.NONE, model.state.value.recoveryKey)
        assertTrue(isThere(R.string.sec_create) && isThere(R.string.sec_enter))
        assertEquals(CreateIntro, CreateViewModel(app.crypto, startOver = false, inline).state.value)
    }

    private companion object {
        const val FILE_ID = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"

        val everyLoss: List<List<String>> = listOf("record", "backup", "file-key").let { files ->
            (1..7).map { bits -> files.filterIndexed { n, _ -> bits and (1 shl n) != 0 } }
        }
    }
}
