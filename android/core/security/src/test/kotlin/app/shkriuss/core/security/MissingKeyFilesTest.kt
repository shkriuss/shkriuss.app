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
import app.shkriuss.core.crypto.RecoveryWords
import app.shkriuss.core.crypto.RecoveryWordsResult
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
 * Key files of an app went missing (docs/security/crypto-design.md,
 * "Unfinished, or a new app"), with real keys on the stand-in for the
 * Keystore. Whatever is missing, the security screen has a button for the
 * 24 words, the words bring everything back, and no screen sends the user
 * to a new recovery key that would close the files for good. A user who
 * lost the words too can start over after a warning.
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
    private var retries = 0

    @Before
    fun showTheSecurityScreen() {
        val actions = SecurityActions(onEnter = { enters++ }, onShow = { shows++ }, onStartOverCreate = { startsOver++ }, onRetry = { retries++ })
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
            // A file-key in memory would be stored again.
            app.crypto.onScreenOff()
            missing.forEach { assertTrue(File(folder, it).delete()) }
        }

        /** Breaks the storage under the key file [name]. */
        fun breakStorage(name: String) = breakStorageUnder(File(folder, name))

        /** Breaks the storage under the note of the recovery key. */
        fun breakStorageUnderTheNote() = breakStorageUnder(File("${folder.path}-recovery-key-id"))

        /** Damages the key file [name]. */
        fun damage(name: String) = File(folder, name).let { file ->
            file.writeBytes(file.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        }

        /** What the security screen shows now, with [keepers] on the phone. */
        fun look(keepers: List<KeeperApp> = emptyList()): SecurityState {
            val model = SecurityViewModel(app.crypto, inline, FakeSuiteApps(keepers))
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
        phones().filter { !it.kept }.forEach { phone ->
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

    /** The app of [phone] is whole again, with [key] as its recovery key. */
    private fun assertStartedOver(phone: Phone, key: RecoveryKey) {
        val after = phone.look()
        assertEquals("$phone", RecoveryKeyState.SET_UP, after.recoveryKey)
        assertEquals("$phone", key.keyId.toString(), after.keyId)
        assertFalse("$phone", after.keysAreMissing || after.needsRepair || after.canStartOver)
        assertTrue("$phone: backups work again", phone.app.crypto.backups.hasKey(key.keyId))
        assertEquals("$phone", "file-key" !in phone.missing, phone.fileOpens())
    }

    @Test
    fun aNewRecoveryKeyMakesTheAppWholeAgain() = phones().filter { !it.kept && !it.locked }.forEach { phone ->
        val model = CreateViewModel(phone.app.crypto, startOver = true, inline)
        assertEquals("$phone", CreateIntro, model.state.value)
        model.onShowWords()
        val words = (model.state.value as CreateWords).words
        model.onWordsWritten()
        (model.state.value as CreateConfirm).positions.forEachIndexed { index, position -> model.onAnswerChange(index, words[position - 1]) }
        model.onCheck()
        assertTrue("$phone: ${model.state.value}", model.state.value is FlowKeeping)

        assertStartedOver(phone, (RecoveryWords.parse(words.joinToString(" ")) as RecoveryWordsResult.Accepted).recoveryKey)
    }

    @Test
    fun otherWordsAreOfferedToStartOverWithExactlyWhereTheSecurityScreenOffersIt() = phones().forEach { phone ->
        val state = phone.look()
        val other = phone.app.crypto.setup.createRecoveryKey()
        // Unlocked, as when the user looks at the screen: without a note or another key file, only file-key can check the words.
        phone.fileOpens()
        val model = EnterViewModel(phone.app.crypto, startOver = false, background = inline)
        other.words().forEach(model::onWord)
        model.onCheck()

        if (!state.canStartOver) {
            assertEquals("$phone", EnterDifferentKey(state.keyId), model.state.value)
            return@forEach
        }
        assertEquals("$phone", EnterStartOverOffer(losesFiles = "file-key" in phone.missing), model.state.value)
        assertEquals("$phone: only a tap starts over", state, phone.look())
        model.onStartOverWithThese()
        assertTrue("$phone: ${model.state.value}", model.state.value is FlowKeeping)
        assertStartedOver(phone, other)
    }

    /** The Lock key went with the phone's screen lock, and so did a recovery key that was kept. */
    @Test
    fun afterAResetOfTheAppLockWhoeverLostTheWordsCanStartOverToo() {
        for (missing in listOf(emptyList(), listOf("backup"), listOf("record"), listOf("record", "backup"))) {
            val phone = Phone(missing, kept = true, locked = true)
            phone.app.screenLock = false
            val state = phone.look()
            assertEquals(AppLockState.RESET, state.appLock)
            assertEquals("$phone: one button", 1, compose.onAllNodes(hasText(text(R.string.sec_start_over))).fetchSemanticsNodes().size)

            startsOver = 0
            tap(R.string.sec_start_over)
            assertTrue("$phone", isThere(R.string.sec_start_over_text_files))
            compose.onNode(hasText(text(R.string.sec_start_over_create)) and hasClickAction()).performClick()
            compose.waitForIdle()
            assertEquals("$phone", 1, startsOver)

            val key = phone.app.crypto.setup.createRecoveryKey()
            var told = 0
            val model = EnterViewModel(phone.app.crypto, startOver = true, background = inline, onAppLockChanged = { told++ })
            key.words().forEach(model::onWord)
            model.onCheck()
            assertEquals("$phone", FlowDone(Kept.NO_SCREEN_LOCK, appLockOff = true), model.state.value)
            assertEquals("$phone: the app lock was reset, and is off now", 1, told)
            assertEquals("$phone", AppLockState.OFF, phone.look().appLock)
            assertFalse("$phone", isThere(R.string.sec_start_over))
        }
    }

    private fun water(keyId: String) = KeeperApp("app.shkriuss.water", "Water", keyId)

    /** Another app that keeps the same recovery key gives every key back, with no words to type. */
    @Test
    fun whileAnotherAppKeepsTheSameRecoveryKeyNobodyStartsOver() = phones().filter { !it.kept }.forEach { phone ->
        val keepers = listOf(water(phone.key.keyId.toString()))
        val state = phone.look(keepers)
        assertFalse("$phone", state.canStartOver || isThere(R.string.sec_start_over) || isThere(R.string.sec_unfinished_app_lock))
        assertTrue("$phone", isThere(R.string.sec_keepers_repair))
        assertEquals("$phone", 1, compose.onAllNodes(hasText("Get the keys from Water")).fetchSemanticsNodes().size)

        val suite = FakeSuiteApps(keepers)
        val problem = FlowFailed(if ("record" in phone.missing) SecurityProblem.SETUP_UNFINISHED else SecurityProblem.ALREADY_SET_UP)
        assertEquals("$phone", problem, CreateViewModel(phone.app.crypto, startOver = true, inline, suite = suite).state.value)
        assertEquals("$phone", problem, EnterViewModel(phone.app.crypto, startOver = true, background = inline, suite = suite).state.value)

        phone.fileOpens()
        val model = EnterViewModel(phone.app.crypto, startOver = false, background = inline, suite = suite)
        phone.app.crypto.setup.createRecoveryKey().words().forEach(model::onWord)
        model.onCheck()
        assertEquals("$phone", EnterDifferentKey(state.keyId), model.state.value)
        assertEquals("$phone: nothing changed", state, phone.look(keepers))

        // One app that can help is enough, also beside one that keeps another recovery key.
        val another = KeeperApp("app.shkriuss.tasks", "Tasks", phone.app.crypto.setup.createRecoveryKey().keyId.toString())
        assertFalse("$phone", phone.look(listOf(another) + keepers).canStartOver || isThere(R.string.sec_start_over))
    }

    /** Its keys would be refused here, so it brings nothing back. */
    @Test
    fun anAppThatKeepsAnotherRecoveryKeyHidesNothing() = phones().filter { !it.kept }.forEach { phone ->
        val alone = phone.look()
        val beside = phone.look(listOf(water(phone.app.crypto.setup.createRecoveryKey().keyId.toString())))
        assertEquals("$phone", alone.canStartOver, beside.canStartOver)
        assertEquals("$phone", alone.canStartOver, isThere(R.string.sec_start_over))
        assertEquals("$phone", alone.appLock == AppLockState.ON, isThere(R.string.sec_unfinished_app_lock))
    }

    /** Only the words repair a damaged file. After a start over that stopped, nothing could prove them any more. */
    @Test
    fun besideADamagedKeyFileNobodyStartsOver() {
        for (damaged in listOf("record", "backup")) {
            val phone = Phone(listOf("file-key"), kept = false, locked = false)
            phone.damage(damaged)
            val state = phone.look()
            assertTrue(damaged, state.needsRepair && isThere(R.string.sec_repair_button))
            assertFalse(damaged, state.canStartOver || isThere(R.string.sec_start_over))
            assertEquals(damaged, FlowFailed(SecurityProblem.ALREADY_SET_UP), CreateViewModel(phone.app.crypto, startOver = true, inline).state.value)
        }
    }

    /** The read can work again in a moment, so the screen asks to try again first. The words then write the file again. */
    @Test
    fun aKeyFileThatCannotBeReadIsTriedAgainAndThenWrittenAgainWithTheWords() {
        for (unreadable in listOf("record", "backup", "file-key")) for (kept in listOf(true, false)) for (locked in listOf(true, false)) {
            val phone = Phone(emptyList(), kept, locked)
            phone.breakStorage(unreadable)
            val case = "$unreadable, kept $kept, locked $locked"
            val state = phone.look()
            assertTrue(case, state.canWriteUnreadableAgain && isThere(R.string.sec_section_unreadable) && isThere(R.string.sec_unreadable))
            assertEquals(case, kept, isThere(R.string.sec_words_kept_here))
            assertFalse("$case: nothing is given up, and nobody starts over", state.filesCanBeGivenUp || state.canStartOver)
            assertFalse("$case: turning the app lock off helps nothing", isThere(R.string.sec_unfinished_app_lock))
            retries = 0
            enters = 0
            tap(R.string.sec_try_again)
            tap(R.string.sec_repair_button)
            assertEquals(case, listOf(1, 1), listOf(retries, enters))

            enterTheWords(phone)

            val after = phone.look()
            assertEquals(case, phone.key.keyId.toString(), after.keyId)
            assertFalse(case, after.wordsRepair || after.appLockUnsure || isThere(R.string.sec_section_unreadable))
            assertTrue(case, phone.fileOpens())
        }
    }

    /** Starting over needs every file, so turning the app lock off would not lead there. */
    @Test
    fun besideAKeyFileThatCannotBeReadNobodyStartsOver() {
        for (locked in listOf(true, false)) {
            val phone = Phone(listOf("backup"), kept = false, locked = locked)
            phone.breakStorage("record")
            val state = phone.look()
            assertTrue(state.keysAreMissing && state.canWriteUnreadableAgain && isThere(R.string.sec_missing))
            assertFalse(state.canStartOver || isThere(R.string.sec_start_over) || isThere(R.string.sec_unfinished_app_lock))
            enterTheWords(phone)
            assertFalse(phone.look().wordsRepair)
        }
    }

    /** `backup` and the note of the recovery key each say whose words the app had. One of them is enough for the words, not for starting over. */
    @Test
    fun withoutARecordOneOfBackupAndTheNoteIsEnoughForTheWords() {
        val breaks = mapOf<String, (Phone) -> Unit>("the note" to { it.breakStorageUnderTheNote() }, "backup" to { it.breakStorage("backup") })
        for ((what, breakIt) in breaks) for (kept in listOf(true, false)) for (locked in listOf(true, false)) {
            val phone = Phone(listOf("record"), kept, locked).also(breakIt)
            val case = "$what, kept $kept, locked $locked"
            val state = phone.look()
            assertEquals(case, RecoveryKeyState.UNFINISHED, state.recoveryKey)
            assertTrue(case, state.canWriteUnreadableAgain && isThere(R.string.sec_section_unreadable) && isThere(R.string.sec_try_again))
            assertFalse("$case: nobody starts over", state.canStartOver || isThere(R.string.sec_start_over))
            assertFalse("$case: turning the app lock off helps nothing", isThere(R.string.sec_unfinished_app_lock))

            enterTheWords(phone)

            val after = phone.look()
            assertEquals(case, phone.key.keyId.toString(), after.keyId)
            assertFalse(case, after.wordsRepair || isThere(R.string.sec_section_unreadable))
            assertTrue(case, phone.fileOpens())
        }
    }

    /** Its files could be given up, but the right words still bring back the backup's key. Nobody is told to give up either. */
    @Test
    fun besideADamagedOldKeyOfFilesOtherWordsOnlyBelongToAnotherRecoveryKey() {
        val folder = File(temporary.newFolder(), "shk-keys")
        val app = softwareApp(folder)
        // A file from before the recovery key: its key is still under `file-key-old`.
        app.crypto.files.wrap(FILE_ID, app.crypto.files.newFileKey())
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        assertTrue(File(folder, "backup").delete())
        val old = File(folder, "file-key-old")
        old.writeBytes(old.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
        app.crypto.onScreenOff()
        assertTrue(app.crypto.status().let { it.canStartOver && it.filesCanBeGivenUp })

        val model = EnterViewModel(app.crypto, startOver = false, background = inline)
        app.crypto.setup.createRecoveryKey().words().forEach(model::onWord)
        model.onCheck()

        assertEquals(EnterDifferentKey(key.keyId.toString()), model.state.value)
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
