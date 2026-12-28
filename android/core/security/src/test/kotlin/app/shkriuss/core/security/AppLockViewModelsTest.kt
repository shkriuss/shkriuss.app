package app.shkriuss.core.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.shkriuss.core.crypto.AppLockState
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
import org.robolectric.RuntimeEnvironment

/**
 * The lock screen, the app lock screen and turning the app lock on,
 * through their ViewModels, with real cryptography on the stand-in for
 * the Keystore. The system prompt is answered by calling what the screen
 * calls when Android answers it.
 */
@RunWith(RobolectricTestRunner::class)
class AppLockViewModelsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val context = RuntimeEnvironment.getApplication()

    private fun newApp(): Pair<SoftwareKeysApp, File> {
        val folder = File(temporary.newFolder(), "shk-keys")
        return softwareApp(folder) to folder
    }

    private fun watcherOf(app: SoftwareKeysApp, onTextHidden: (() -> Unit)? = {}) =
        AppLockWatcher(context, app.crypto, onTextHidden, elapsed = { 0L }, background = atOnce, main = atOnce)

    private fun withKeys(app: SoftwareKeysApp): RecoveryKey =
        app.crypto.setup.createRecoveryKey().also { app.crypto.setup.storeDerivedKeys(it) }

    private fun withTheAppLockOn(app: SoftwareKeysApp): RecoveryKey =
        withKeys(app).also { key -> app.crypto.appLock.beginTurnOn(app.crypto.setup.checkAllWords(key)!!).finish() }

    private fun keep(app: SoftwareKeysApp, key: RecoveryKey) = app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()

    // The lock screen.

    private fun unlockModel(app: SoftwareKeysApp, watcher: AppLockWatcher = watcherOf(app)) =
        UnlockViewModel(app.crypto, watcher, inline)

    @Test
    fun theLockScreenShowsThePromptByItselfOnceForEachLock() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        app.crypto.appLock.lock()
        val watcher = watcherOf(app).also { it.refresh() }
        assertEquals(AppGate.LOCKED, watcher.gate.value)
        val model = unlockModel(app, watcher)

        model.onLocked(0)
        val prompt = model.state.value.prompt
        assertNotNull(prompt)
        model.onPromptResult(prompt!!, PromptOutcome.CANCELLED)
        assertEquals(LockScreen(), model.state.value)
        model.onLocked(0)
        assertNull("not again for the same lock", model.state.value.prompt)

        model.onLocked(1)
        model.onPromptResult(model.state.value.prompt!!, PromptOutcome.SUCCEEDED)

        assertEquals(AppGate.OPEN, watcher.gate.value)
        assertFalse(app.crypto.appLock.isLocked())
    }

    @Test
    fun aPromptThatFailedSaysSoAndTheButtonTriesAgain() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        app.crypto.appLock.lock()
        val model = unlockModel(app)

        model.onUnlock()
        model.onPromptResult(model.state.value.prompt!!, PromptOutcome.FAILED)
        assertEquals(LockNote.FAILED, model.state.value.note)

        model.onUnlock()
        assertNotNull(model.state.value.prompt)
        assertNull(model.state.value.note)
    }

    @Test
    fun aLockKeyThatAndroidCallsPermanentlyInvalidatedShowsTheResetNotice() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        app.crypto.appLock.lock()
        app.invalidateLockKeys()
        val watcher = watcherOf(app).also { it.refresh() }
        assertEquals(AppGate.LOCKED, watcher.gate.value)
        val model = unlockModel(app, watcher)

        model.onUnlock()

        assertEquals(AppLockState.RESET, app.crypto.appLock.state())
        assertEquals("the app says the app lock was reset, and leads to the words", AppLockNotice.RESET, watcher.notice)
        assertEquals(AppGate.OPEN, watcher.gate.value)
    }

    @Test
    fun whileTheStateCannotBeReadThePromptHasNoKeyAndOnlyOpensTheGate() {
        val (app, folder) = newApp()
        withTheAppLockOn(app)
        app.crypto.appLock.lock()
        cut(File(folder, "file-key"))
        val watcher = watcherOf(app).also { it.refresh() }
        assertEquals(AppGate.LOCKED, watcher.gate.value)
        val model = unlockModel(app, watcher)

        model.onUnlock()
        val prompt = checkNotNull(model.state.value.prompt)
        assertNull("no Lock key can be named, so the prompt has none", prompt.step)
        assertTrue("the screen says why", model.state.value.unsure)
        model.onPromptResult(prompt, PromptOutcome.SUCCEEDED)

        assertEquals(AppGate.OPEN, watcher.gate.value)
        assertEquals(LockScreen(unsure = true), model.state.value)
        assertTrue("the security screen offers the words that repair the file", app.crypto.status().needsRepair)
    }

    @Test
    fun aDamagedKeyFileOfTheAppLockSendsTheUserToTheWords() {
        val (app, folder) = newApp()
        withTheAppLockOn(app)
        app.crypto.appLock.lock()
        damage(File(folder, "file-key"))
        val watcher = watcherOf(app).also { it.refresh() }
        val model = unlockModel(app, watcher)

        // One prompt can go wrong by chance, so the screen first asks to try again.
        listOf(LockNote.NOT_NOW, LockNote.DAMAGED).forEach { note ->
            model.onUnlock()
            model.onPromptResult(model.state.value.prompt!!, PromptOutcome.SUCCEEDED)

            assertEquals(note, model.state.value.note)
            assertEquals(AppGate.LOCKED, watcher.gate.value)
            assertTrue(app.crypto.appLock.isLocked())
        }
    }

    // The app lock screen.

    private fun appLockModel(app: SoftwareKeysApp, watcher: AppLockWatcher = watcherOf(app)) =
        AppLockViewModel(app.crypto, watcher, inline).also { it.refresh() }

    @Test
    fun withTheAppLockOffTheScreenShowsItsSettingsWithoutAPrompt() {
        val (app, _) = newApp()
        withKeys(app)

        val screen = appLockModel(app).state.value as AppLockSettingsScreen

        assertEquals(AppLockState.OFF, screen.state)
        assertNull("it can be turned on", screen.cannotTurnOn)
    }

    @Test
    fun whileTheStateCannotBeReadTheScreenShowsNoSettingAndLeadsToTheWords() {
        val (app, folder) = newApp()
        withKeys(app)
        cut(File(folder, "file-key"))
        val watcher = watcherOf(app).also { it.refresh() }
        // The lock screen's prompt, which has no key now, opened the gate.
        assertTrue(watcher.unlocked(watcher.unlockMark()))

        val model = appLockModel(app, watcher)
        assertEquals("nobody can tell whether the app lock is on", AppLockDamaged, model.state.value)

        // The app leaves the screen and locks. On the way back the screen still shows no setting, and asks nothing.
        lockNowOf(watcher)
        assertEquals(AppGate.LOCKED, watcher.gateNow)
        model.refresh()
        assertEquals(AppLockDamaged, model.state.value)
    }

    @Test
    fun theScreenSaysWhyTheAppLockCannotBeTurnedOn() {
        val (none, _) = newApp()
        assertEquals(CannotTurnOn.NO_RECOVERY_KEY, (appLockModel(none).state.value as AppLockSettingsScreen).cannotTurnOn)

        val (noLock, _) = newApp()
        withKeys(noLock)
        noLock.screenLock = false
        assertEquals(CannotTurnOn.NO_SCREEN_LOCK, (appLockModel(noLock).state.value as AppLockSettingsScreen).cannotTurnOn)

        val (moving, _) = newApp()
        moving.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", moving.crypto.files.newFileKey())
        withKeys(moving)
        assertTrue(moving.crypto.setup.fileKeyMoveIsPending())
        assertEquals(CannotTurnOn.FILE_KEYS_MOVING, (appLockModel(moving).state.value as AppLockSettingsScreen).cannotTurnOn)
    }

    @Test
    fun whileKeyFilesAreMissingTheScreenLeadsToTheWords() {
        listOf(false, true).forEach { filesMove ->
            val (app, folder) = newApp()
            if (filesMove) app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
            withKeys(app)
            assertTrue(File(folder, "file-key").delete())
            assertEquals("files move: $filesMove", CannotTurnOn.KEYS_MISSING, (appLockModel(app).state.value as AppLockSettingsScreen).cannotTurnOn)

            assertTrue(File(folder, "record").delete())
            assertEquals("files move: $filesMove", CannotTurnOn.SETUP_UNFINISHED, (appLockModel(app).state.value as AppLockSettingsScreen).cannotTurnOn)
        }
    }

    @Test
    fun withTheAppLockOnTheScreenShowsNothingBeforeThePromptAndClosesWhenItIsClosed() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        val model = appLockModel(app)
        assertEquals("even an unlocked app asks", AppLockAsking(), model.state.value)

        model.onAsk()
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.CANCELLED)

        assertEquals(AppLockClosed, model.state.value)
    }

    @Test
    fun afterThePromptTheSettingsShowAndTheAppIsUnlocked() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        app.crypto.appLock.lock()
        val watcher = watcherOf(app)
        val model = appLockModel(app, watcher)

        model.onAsk()
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.SUCCEEDED)

        assertEquals(AppLockState.ON, (model.state.value as AppLockSettingsScreen).state)
        assertFalse(app.crypto.appLock.isLocked())
        assertEquals(AppGate.OPEN, watcher.gate.value)
        model.refresh()
        assertTrue("the same opening asks once", model.state.value is AppLockSettingsScreen)
    }

    @Test
    fun aReadOfTheKeyFileThatFailsWhileTheScreenDecidesNeverShowsTheAppLockAsOff() {
        for (n in 1..12) {
            val (app, _) = newApp()
            withTheAppLockOn(app)
            app.crypto.appLock.lock()
            val model = appLockModel(app)
            model.onAsk()
            val prompt = (model.state.value as AppLockAsking).prompt!!

            // After the prompt, and then at a refresh, only the nth read of file-key fails, as a read of storage can.
            var reads = 0
            app.keysetReadFails = { name -> name == "file-key" && ++reads == n }
            model.onPromptResult(prompt, PromptOutcome.SUCCEEDED)
            assertNotShownOff("read $n after the prompt", model.state.value)
            reads = 0
            model.refresh()
            assertNotShownOff("read $n at a refresh", model.state.value)
            app.keysetReadFails = null
        }
    }

    private fun assertNotShownOff(message: String, screen: AppLockScreen) {
        if (screen is AppLockSettingsScreen) assertEquals(message, AppLockState.ON, screen.state)
    }

    @Test
    fun aTurnOfThePhoneDuringThePromptAsksAgainAndALockWhileAwayAsksAgain() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        val model = appLockModel(app)

        model.onAsk()
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.GONE)
        assertEquals(AppLockAsking(), model.state.value)
        model.onAsk()
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.SUCCEEDED)
        assertTrue(model.state.value is AppLockSettingsScreen)

        app.crypto.appLock.lock()
        model.refresh()

        assertEquals(AppLockAsking(), model.state.value)
    }

    @Test
    fun theSettingsAreKeptAndTheAppLockTurnsOff() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        val watcher = watcherOf(app)
        val model = appLockModel(app, watcher)
        model.onAsk()
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.SUCCEEDED)

        model.onLockAfter(LockAfter.FIFTEEN_MINUTES)
        model.onBlockScreenshots(true)
        model.onNotificationText(true)
        val again = watcherOf(app)
        assertEquals(LockAfter.FIFTEEN_MINUTES, again.lockAfter)
        assertTrue(again.blocksScreenshots)
        assertTrue(again.showsNotificationText)

        model.onTurnOff()

        assertEquals(AppLockState.OFF, (model.state.value as AppLockSettingsScreen).state)
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
        assertNull(watcher.notice)
    }

    /** The app lock screen with its settings, after its prompt. */
    private fun openedAppLockModel(app: SoftwareKeysApp, watcher: AppLockWatcher = watcherOf(app)): AppLockViewModel {
        val model = appLockModel(app, watcher)
        model.onAsk()
        model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.SUCCEEDED)
        assertEquals(AppLockState.ON, (model.state.value as AppLockSettingsScreen).state)
        return model
    }

    @Test
    fun onAFullPhoneTheAppLockStaysOnAndTheScreenSaysSo() {
        val (app, folder) = newApp()
        withTheAppLockOn(app)
        val watcher = watcherOf(app).also { it.refresh() }
        val model = openedAppLockModel(app, watcher)

        fillPhoneFor("file-key", folder)
        model.onTurnOff()

        val failed = model.state.value as AppLockSettingsScreen
        assertEquals(AppLockState.ON, failed.state)
        assertTrue(failed.turnOffFailed)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
        assertFalse("Android keeps no picture of the app", watcher.allowsRecentsPicture())

        model.onTurnOff()
        assertEquals(AppLockState.OFF, (model.state.value as AppLockSettingsScreen).state)
        assertFalse((model.state.value as AppLockSettingsScreen).turnOffFailed)
    }

    @Test
    fun aTurnOffThatFailsAfterTheNewKeyFileIsInPlaceShowsTheAppLockAsOff() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        val watcher = watcherOf(app).also { it.refresh() }
        val model = openedAppLockModel(app, watcher)

        app.keysetChangeFails = true
        model.onTurnOff()
        app.keysetChangeFails = false

        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
        val screen = model.state.value as AppLockSettingsScreen
        assertEquals(AppLockState.OFF, screen.state)
        assertFalse(screen.turnOffFailed)
        watcher.refresh()
        assertNull("the user turned it off, not a screen lock that was removed", watcher.notice)
        assertEquals(AppGate.OPEN, watcher.gate.value)
    }

    @Test
    fun afterATurnOffThatFailedAReadThatFailsTooNeverShowsAnotherStateThanTheRealOne() {
        for (n in 1..12) {
            for (stillOn in listOf(true, false)) {
                // Only the nth read of file-key fails, or each one from the nth on.
                assertShowsNoOtherState("only read $n, still on: $stillOn", stillOn) { it == n }
                assertShowsNoOtherState("from read $n on, still on: $stillOn", stillOn) { it >= n }
            }
        }
    }

    /**
     * A turn-off that fails: before the new key file is in place, so that
     * the app lock is [stillOn], or after. Meanwhile the reads of
     * `file-key` fail that [readFails] names, counted from 1.
     */
    private fun assertShowsNoOtherState(message: String, stillOn: Boolean, readFails: (Int) -> Boolean) {
        val (app, folder) = newApp()
        withTheAppLockOn(app)
        val model = openedAppLockModel(app)
        var reads = 0
        app.keysetReadFails = { name -> name == "file-key" && readFails(++reads) }
        if (stillOn) fillPhoneFor("file-key", folder) else app.keysetChangeFails = true

        model.onTurnOff()
        app.keysetReadFails = null
        app.keysetChangeFails = false

        val shown = model.state.value
        assertFalse("$message: it does not wait for ever", shown == AppLockLoading)
        if (shown is AppLockSettingsScreen) assertEquals(message, app.crypto.appLock.state(), shown.state)
    }

    @Test
    fun anAppThatShowsNoNotificationsIsOfferedNoChoiceAboutTheirText() {
        val (app, _) = newApp()
        withTheAppLockOn(app)
        val withNotifications = appLockModel(app)
        val withoutNotifications = appLockModel(app, watcherOf(app, onTextHidden = null))

        for (model in listOf(withNotifications, withoutNotifications)) {
            model.onAsk()
            model.onPromptResult((model.state.value as AppLockAsking).prompt!!, PromptOutcome.SUCCEEDED)
        }

        assertTrue((withNotifications.state.value as AppLockSettingsScreen).showsNotifications)
        assertFalse((withoutNotifications.state.value as AppLockSettingsScreen).showsNotifications)
    }

    // Turning the app lock on.

    private fun turnOnModel(app: SoftwareKeysApp, onTurnedOn: () -> Unit = {}) =
        TurnOnViewModel(app.crypto, unlockMark = { 0 }, onTurnedOn = { onTurnedOn() }, background = inline, random = Random(7))

    private fun enterAll(model: TurnOnViewModel, words: List<String>) {
        words.forEach { word ->
            model.onTyped(word.take(2))
            model.onWord(word)
        }
        assertTrue((model.state.value as TurnOnAllWords).entry.complete)
        model.onCheckAll()
    }

    private fun answer(model: TurnOnViewModel, outcome: PromptOutcome) {
        val prompt = when (val screen = model.state.value) {
            is TurnOnReading -> screen.prompt
            is TurnOnLocking -> screen.prompt
            else -> null
        }
        assertNotNull("the system prompt is open in ${model.state.value}", prompt)
        model.onPromptResult(prompt!!, outcome)
    }

    @Test
    fun anAppThatDoesNotKeepTheKeyTakesAll24WordsAndKeepsNothing() {
        val (app, _) = newApp()
        val key = withKeys(app)
        var turnedOn = 0
        val model = turnOnModel(app) { turnedOn++ }
        assertEquals(TurnOnIntro(keeper = false), model.state.value)

        model.onContinue()
        enterAll(model, key.words())
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnDone, model.state.value)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
        assertEquals(1, turnedOn)
        assertFalse("the key is not kept in this flow", app.crypto.setup.keepsRecoveryKey())
    }

    @Test
    fun onAFullPhoneTheAppLockIsNotOnAndTheScreenDoesNotSayItIs() {
        val (app, folder) = newApp()
        val key = withKeys(app)
        var turnedOn = 0
        val model = turnOnModel(app) { turnedOn++ }
        model.onContinue()
        enterAll(model, key.words())

        fillPhoneFor("file-key", folder)
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnLocking(note = KeepNote.FAILED), model.state.value)
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
        assertEquals(0, turnedOn)
        model.onLockAgain()
        answer(model, PromptOutcome.SUCCEEDED)
        assertEquals(TurnOnDone, model.state.value)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
        assertEquals(1, turnedOn)
    }

    @Test
    fun aTurnOnThatFailsAfterTheNewKeyFileIsInPlaceIsOnAndTheAppHearsOfIt() {
        val (app, _) = newApp()
        val key = withKeys(app)
        val watcher = watcherOf(app).also { it.refresh() }
        val model = TurnOnViewModel(app.crypto, watcher::unlockMark, watcher::turnedOn, background = inline, random = Random(7))
        model.onContinue()
        enterAll(model, key.words())

        app.keysetChangeFails = true
        answer(model, PromptOutcome.SUCCEEDED)
        app.keysetChangeFails = false

        assertEquals(TurnOnDone, model.state.value)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
        assertFalse("Android keeps no picture of the app", watcher.allowsRecentsPicture())
        lockNowOf(watcher)
        assertEquals(AppGate.LOCKED, watcher.gate.value)
    }

    @Test
    fun aTurnOnThatFailedIsNotCalledOnWhileTheKeyFileCannotBeReadEither() {
        val (app, _) = newApp()
        val key = withKeys(app)
        val model = turnOnModel(app)
        model.onContinue()
        enterAll(model, key.words())

        // The first read is the one before the write. Storage fails after it.
        var reads = 0
        app.keysetReadFails = { name -> name == "file-key" && ++reads > 1 }
        app.keysetChangeFails = true
        answer(model, PromptOutcome.SUCCEEDED)
        app.keysetReadFails = null
        app.keysetChangeFails = false

        assertEquals(TurnOnLocking(note = KeepNote.FAILED), model.state.value)
        assertEquals("the app lock screen reads it again and asks for the prompt", AppLockAsking(), appLockModel(app).state.value)
    }

    @Test
    fun theWordsOfAnotherRecoveryKeyAreNoProof() {
        val (app, _) = newApp()
        withKeys(app)
        val model = turnOnModel(app)
        model.onContinue()

        enterAll(model, app.crypto.setup.createRecoveryKey().words())

        assertTrue((model.state.value as TurnOnAllWords).notThisApp)
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
    }

    @Test
    fun whileTheKeptKeyCannotBeReadTurningOnDoesNotSayThatThePhoneDoesNotKeepIt() {
        val (app, _) = newApp()
        val key = withKeys(app)
        keep(app, key)
        // Storage fails each read of the kept copy for a moment.
        app.keysetReadFails = { name -> name == "recovery" }
        val model = turnOnModel(app)
        assertEquals(TurnOnIntro(keeper = true), model.state.value)

        model.onContinue()
        assertEquals("it says that the kept key cannot be read", TurnOnAllWords(WordEntry.empty(), keptUnreadable = true), model.state.value)
        app.keysetReadFails = null
        enterAll(model, key.words())
        assertNotNull("the paper is the proof", (model.state.value as TurnOnLocking).prompt)

        val again = turnOnModel(app)
        again.onContinue()
        assertNotNull("four words after the prompt, as always", (again.state.value as TurnOnReading).prompt)
    }

    @Test
    fun aKeeperAppAsksForFourWordsAfterOnePromptAndNeverShowsThem() {
        val (app, _) = newApp()
        val key = withKeys(app)
        keep(app, key)
        val words = key.words()
        val model = turnOnModel(app)
        assertEquals(TurnOnIntro(keeper = true), model.state.value)

        model.onContinue()
        answer(model, PromptOutcome.SUCCEEDED)
        val four = model.state.value as TurnOnFourWords
        assertEquals(4, four.positions.toSet().size)
        four.positions.forEachIndexed { index, _ -> model.onAnswerChange(index, "zoo") }
        model.onCheckFour()
        val missed = model.state.value as TurnOnFourWords
        assertTrue(missed.mismatch)
        assertEquals("the same four, and no words shown", four.positions, missed.positions)

        four.positions.forEachIndexed { index, position -> model.onAnswerChange(index, words[position - 1]) }
        model.onCheckFour()
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnDone, model.state.value)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
    }

    /** The kept recovery key the turn-on screen holds now, read from the ViewModel itself. */
    private fun keptKeyOf(model: TurnOnViewModel): Any? =
        TurnOnViewModel::class.java.getDeclaredField("kept").apply { isAccessible = true }.get(model)

    /** Locks the app at once, as leaving it or turning the screen off does. */
    private fun lockNowOf(watcher: AppLockWatcher) {
        AppLockWatcher::class.java.getDeclaredMethod("lockNow").apply { isAccessible = true }.invoke(watcher)
    }

    /** A keeper app, up to the four words. Returns the model. */
    private fun upToFourWords(app: SoftwareKeysApp, model: TurnOnViewModel = turnOnModel(app)): TurnOnViewModel {
        model.onContinue()
        answer(model, PromptOutcome.SUCCEEDED)
        assertTrue(model.state.value is TurnOnFourWords)
        assertNotNull(keptKeyOf(model))
        return model
    }

    @Test
    fun leavingTheScreenDuringTheFourWordsDropsTheKeptKeyAndThePromptAsksAgainOnTheWayBack() {
        val (app, _) = newApp()
        val key = withKeys(app)
        keep(app, key)
        val model = upToFourWords(app)
        model.onAnswerChange(0, "abandon")

        model.onStop(changingConfigurations = false)

        assertNull("the kept key left memory", keptKeyOf(model))
        assertEquals("back to the step before the prompt", TurnOnReading(), model.state.value)
        model.onCheckFour()
        assertEquals("nothing is checked without the key", TurnOnReading(), model.state.value)

        model.onStart()
        assertNotNull("the prompt asks again on the way back", (model.state.value as TurnOnReading).prompt)
        answer(model, PromptOutcome.SUCCEEDED)
        val four = model.state.value as TurnOnFourWords
        four.positions.forEachIndexed { index, position -> model.onAnswerChange(index, key.words()[position - 1]) }
        model.onCheckFour()
        answer(model, PromptOutcome.SUCCEEDED)
        assertEquals(TurnOnDone, model.state.value)
    }

    @Test
    fun anErrorThatEndsTheTurnOnDropsTheKeptKey() {
        val (app, folder) = newApp()
        val key = withKeys(app)
        keep(app, key)
        val model = upToFourWords(app)
        val four = model.state.value as TurnOnFourWords
        four.positions.forEachIndexed { index, position -> model.onAnswerChange(index, key.words()[position - 1]) }
        // The record keyset cannot be read during the check.
        File(folder, "record").let { it.writeBytes(it.readBytes().copyOf(4)) }

        model.onCheckFour()

        assertEquals(TurnOnFailed(TurnOnProblem.DAMAGED), model.state.value)
        assertNull("the kept key left memory with the error, not only when the screen stops", keptKeyOf(model))
    }

    @Test
    fun theMarkFromBeforeTheLastPromptGoesWithTheTurnOn() {
        val (app, _) = newApp()
        val key = withKeys(app)
        val marks = mutableListOf<Int>()
        var mark = 3
        val model = TurnOnViewModel(app.crypto, unlockMark = { mark }, onTurnedOn = { marks += it }, background = inline, random = Random(7))
        model.onContinue()
        enterAll(model, key.words())
        assertTrue(model.state.value is TurnOnLocking)

        // The user answers the prompt and goes Home before Android hands the answer back: the app locked meanwhile.
        mark = 4
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnDone, model.state.value)
        assertEquals("the mark taken before the last prompt showed", listOf(3), marks)
    }

    @Test
    fun leavingTheAppAfterTheLastPromptLeavesItLocked() {
        val (app, _) = newApp()
        val key = withKeys(app)
        val watcher = watcherOf(app).also { it.refresh() }
        val model = TurnOnViewModel(app.crypto, watcher::unlockMark, watcher::turnedOn, background = inline, random = Random(7))
        model.onContinue()
        enterAll(model, key.words())
        val locking = (model.state.value as TurnOnLocking).prompt!!

        // The app left the screen after the prompt showed: with the app lock off yet, it locks at once.
        lockNowOf(watcher)
        model.onPromptResult(locking, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnDone, model.state.value)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
        assertEquals("the app stays locked: its unlock needs a prompt", AppGate.LOCKED, watcher.gate.value)
    }

    @Test
    fun backWhileTheAppLockIsStoredStillHidesTheTextOfShownNotifications() {
        val (app, _) = newApp()
        val key = withKeys(app)
        var hidden = 0
        val watcher = watcherOf(app) { hidden++ }.also { it.refresh() }
        val main = QueuedDispatcher()
        // Held as the screen holds it, so that it ends as it does when Back closes the screen.
        val store = ViewModelStore()
        val factory = object : ViewModelProvider.Factory {
            override fun <V : ViewModel> create(modelClass: Class<V>): V = modelClass.cast(
                TurnOnViewModel(app.crypto, watcher::unlockMark, watcher::turnedOn, background = inline, random = Random(7), main = main),
            )!!
        }
        val model = ViewModelProvider(store, factory)[TurnOnViewModel::class.java]
        main.runAll()
        model.onContinue()
        enterAll(model, key.words())
        main.runAll()
        val locking = (model.state.value as TurnOnLocking).prompt!!

        // The prompt was answered and the app lock is stored. Before the main thread hears of it, Back closes the screen.
        model.onPromptResult(locking, PromptOutcome.SUCCEEDED)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
        store.clear()
        main.runAll()

        assertEquals("the shown notifications are posted again without their text", 1, hidden)
        assertEquals(AppGate.OPEN, watcher.gate.value)
    }

    @Test
    fun aTurnOfThePhoneKeepsTheFourWordsAndAsksNothing() {
        val (app, _) = newApp()
        val key = withKeys(app)
        keep(app, key)
        val model = upToFourWords(app)
        val four = model.state.value as TurnOnFourWords
        four.positions.forEachIndexed { index, position -> model.onAnswerChange(index, key.words()[position - 1]) }
        val typed = model.state.value

        model.onStop(changingConfigurations = true)
        model.onStart()

        assertEquals(typed, model.state.value)
        assertNotNull(keptKeyOf(model))
        model.onCheckFour()
        assertTrue(model.state.value is TurnOnLocking)
    }

    @Test
    fun aStopWhileThePromptReadsTheKeptKeyKeepsNothing() {
        val (app, _) = newApp()
        val key = withKeys(app)
        keep(app, key)
        val queued = QueuedDispatcher()
        val model = TurnOnViewModel(app.crypto, unlockMark = { 0 }, onTurnedOn = {}, background = queued, random = Random(7))
        queued.runAll()
        model.onContinue()
        queued.runAll()
        val reading = (model.state.value as TurnOnReading).prompt!!

        model.onPromptResult(reading, PromptOutcome.SUCCEEDED)
        model.onStop(changingConfigurations = false)
        queued.runAll()

        assertNull("the key read after the stop is not kept", keptKeyOf(model))
        assertEquals(TurnOnReading(), model.state.value)
        model.onStart()
        queued.runAll()
        assertNotNull((model.state.value as TurnOnReading).prompt)
    }

    @Test
    fun aStopRightAfterTheKeptKeyWasReadKeepsNothing() {
        val (app, _) = newApp()
        val key = withKeys(app)
        keep(app, key)
        val background = QueuedDispatcher()
        val main = QueuedDispatcher()
        val model = TurnOnViewModel(app.crypto, unlockMark = { 0 }, onTurnedOn = {}, background = background, random = Random(7), main = main)
        // The warning is read in the background and shown on the main thread.
        background.runAll()
        main.runAll()
        model.onContinue()
        background.runAll()
        val reading = (model.state.value as TurnOnReading).prompt!!
        model.onPromptResult(reading, PromptOutcome.SUCCEEDED)

        // The key is read. Before the main thread keeps it, the screen stops.
        background.runAll()
        model.onStop(changingConfigurations = false)
        main.runAll()
        background.runAll()

        assertNull("the key read before the stop is not kept", keptKeyOf(model))
        assertEquals(TurnOnReading(), model.state.value)
        model.onStart()
        background.runAll()
        main.runAll()
        assertNotNull("the prompt asks again on the way back", (model.state.value as TurnOnReading).prompt)
    }

    @Test
    fun aStopWithNoKeptKeyChangesNothing() {
        val (app, _) = newApp()
        val key = withKeys(app)
        val model = turnOnModel(app)
        model.onContinue()
        enterAll(model, key.words())
        val locking = model.state.value

        model.onStop(changingConfigurations = false)
        model.onStart()

        assertEquals(locking, model.state.value)
    }

    @Test
    fun aClosedPromptLeavesTheAppLockOffAndCanBeOpenedAgain() {
        val (app, _) = newApp()
        val key = withKeys(app)
        keep(app, key)
        val model = turnOnModel(app)
        model.onContinue()

        answer(model, PromptOutcome.CANCELLED)
        assertEquals(TurnOnReading(note = KeepNote.CANCELLED), model.state.value)
        model.onRead()
        answer(model, PromptOutcome.SUCCEEDED)
        val four = model.state.value as TurnOnFourWords
        four.positions.forEachIndexed { index, position -> model.onAnswerChange(index, key.words()[position - 1]) }
        model.onCheckFour()

        answer(model, PromptOutcome.CANCELLED)
        assertEquals(TurnOnLocking(note = KeepNote.CANCELLED), model.state.value)
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
    }

    @Test
    fun theLastPromptCanBeOpenedAgainWithTheSameCheck() {
        val (app, _) = newApp()
        val key = withKeys(app)
        val model = turnOnModel(app)
        model.onContinue()
        enterAll(model, key.words())

        answer(model, PromptOutcome.GONE)
        assertEquals(TurnOnLocking(), model.state.value)
        model.onLockAgain()
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(TurnOnDone, model.state.value)
    }

    @Test
    fun aKeptKeyThatCannotBeReadAsksForAll24WordsInstead() {
        val (app, folder) = newApp()
        val key = withKeys(app)
        keep(app, key)
        damage(File(folder, "recovery"))
        val model = turnOnModel(app)
        model.onContinue()

        answer(model, PromptOutcome.SUCCEEDED)
        assertEquals("the first time the user tries again", TurnOnReading(note = KeepNote.FAILED), model.state.value)
        model.onRead()
        answer(model, PromptOutcome.SUCCEEDED)

        assertTrue((model.state.value as TurnOnAllWords).keptUnreadable)
        enterAll(model, key.words())
        answer(model, PromptOutcome.SUCCEEDED)
        assertEquals(TurnOnDone, model.state.value)
    }

    @Test
    fun anAppThatCannotTurnItOnSaysSo() {
        val (app, _) = newApp()
        withKeys(app)
        app.screenLock = false

        assertEquals(TurnOnFailed(TurnOnProblem.NOT_ALLOWED), turnOnModel(app).state.value)
    }
}
