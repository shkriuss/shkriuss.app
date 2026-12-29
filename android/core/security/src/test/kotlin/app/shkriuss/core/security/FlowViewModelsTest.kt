package app.shkriuss.core.security

import app.shkriuss.core.crypto.AppLockState
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.HardwareKeyKind
import app.shkriuss.core.crypto.RecoveryKey
import app.shkriuss.core.crypto.RecoveryWords
import app.shkriuss.core.crypto.RecoveryWordsResult
import app.shkriuss.core.crypto.SecurityLevel
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.File
import java.nio.file.Files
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
 * Each flow of the recovery key, through its ViewModel, with real
 * cryptography on the stand-in for the Keystore. The system prompt is
 * answered by calling what the screen calls when Android answers it.
 */
@RunWith(RobolectricTestRunner::class)
class FlowViewModelsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private fun newApp(): Pair<SoftwareKeysApp, File> {
        val folder = File(temporary.newFolder(), "shk-keys")
        return softwareApp(folder) to folder
    }

    private fun create(app: SoftwareKeysApp, startOver: Boolean = false) =
        CreateViewModel(app.crypto, startOver, inline, Random(7))

    private fun enter(app: SoftwareKeysApp, startOver: Boolean = false) = EnterViewModel(app.crypto, startOver, inline)

    /**
     * Goes through the create flow to the keeping step, with a wrong answer
     * first. [beforeStoring] gets the words just before their keys are
     * stored. Returns the words.
     */
    private fun createUpToKeeping(model: CreateViewModel, beforeStoring: (List<String>) -> Unit = {}): List<String> {
        assertEquals(CreateIntro, model.state.value)
        model.onShowWords()
        val words = (model.state.value as CreateWords).words
        assertEquals(24, words.size)

        model.onWordsWritten()
        val asked = model.state.value as CreateConfirm
        assertEquals(4, asked.positions.toSet().size)
        assertEquals(asked.positions.sorted(), asked.positions)
        assertTrue(asked.positions.all { it in 1..24 })
        asked.positions.forEachIndexed { index, _ -> model.onAnswerChange(index, "zoo") }
        model.onCheck()
        val again = model.state.value as CreateWords
        assertTrue("a wrong answer goes back to the words", again.mismatch)
        assertEquals("the same key", words, again.words)

        model.onWordsWritten()
        val confirm = model.state.value as CreateConfirm
        confirm.positions.forEachIndexed { index, position -> model.onAnswerChange(index, words[position - 1]) }
        beforeStoring(words)
        model.onCheck()
        return words
    }

    private fun answer(model: FlowViewModel<*>, outcome: PromptOutcome) {
        val prompt = (model.state.value as FlowKeeping).prompt
        assertNotNull("the system prompt is open", prompt)
        model.onPromptResult(prompt!!, outcome)
    }

    private fun enterAll(model: EnterViewModel, words: List<String>) {
        words.forEach { word ->
            model.onTyped(word.take(2))
            model.onWord(word)
        }
        assertTrue((model.state.value as EnterWords).complete)
        model.onCheck()
    }

    @Test
    fun createShowsTheWordsAsksForFourStoresTheKeysAndKeepsTheKeyAfterThePrompt() {
        val (app, _) = newApp()
        val model = create(app)
        val words = createUpToKeeping(model)

        assertTrue("the keys are stored before the prompt", app.crypto.status().hasDerivedKeys)
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT), model.state.value)
        assertTrue(app.crypto.status().keepsRecoveryKey)
        assertEquals(words, app.crypto.setup.beginShowRecoveryKey().finish().words())
    }

    @Test
    fun aClosedPromptCanBeOpenedAgainOrTheKeyIsNotKept() {
        val (app, _) = newApp()
        val model = create(app)
        createUpToKeeping(model)

        answer(model, PromptOutcome.CANCELLED)
        assertEquals(FlowKeeping(note = KeepNote.CANCELLED), model.state.value)
        model.onKeepAgain()
        answer(model, PromptOutcome.GONE)
        assertEquals("the screen went away: the button again, no note", FlowKeeping(), model.state.value)
        model.onSkipKeeping()

        assertEquals(FlowDone(Kept.NOT_KEPT), model.state.value)
        assertFalse(app.crypto.status().keepsRecoveryKey)
        assertTrue(app.crypto.status().hasDerivedKeys)
    }

    @Test
    fun aPromptThatIsNoLongerShownIsIgnored() {
        val (app, _) = newApp()
        val model = create(app)
        createUpToKeeping(model)
        val first = (model.state.value as FlowKeeping).prompt!!
        model.onPromptResult(first, PromptOutcome.CANCELLED)
        model.onKeepAgain()

        model.onPromptResult(first, PromptOutcome.SUCCEEDED)

        assertNotNull((model.state.value as FlowKeeping).prompt)
        assertFalse(app.crypto.status().keepsRecoveryKey)
    }

    @Test
    fun withoutAScreenLockTheKeyIsNotKeptAndTheFlowSaysSo() {
        val (app, _) = newApp()
        app.screenLock = false
        val model = create(app)
        createUpToKeeping(model)

        assertEquals(FlowDone(Kept.NO_SCREEN_LOCK), model.state.value)
        assertTrue(app.crypto.status().hasDerivedKeys)
    }

    @Test
    fun anAppWithKeysCannotCreateANewKeyHere() {
        val (app, _) = newApp()
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())

        assertEquals(FlowFailed(SecurityProblem.ALREADY_SET_UP), create(app).state.value)
    }

    @Test
    fun enteredWordsAreCheckedThenTheKeysAreStoredAndKept() {
        val (app, _) = newApp()
        val model = enter(app)

        // A published BIP-39 vector: 23 times "abandon", then "art". With "abandon" last, the checksum is wrong.
        enterAll(model, List(24) { "abandon" })
        assertTrue((model.state.value as EnterWords).doNotBelong)
        model.onEditWord(23)
        assertEquals("abandon", (model.state.value as EnterWords).typed)
        model.onWord("art")
        model.onCheck()
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT), model.state.value)
        val expected = RecoveryWords.parse(List(23) { "abandon" }.plus("art").joinToString(" "))
        assertEquals((expected as RecoveryWordsResult.Accepted).recoveryKey.keyId, app.crypto.status().keyId)
    }

    @Test
    fun wordsOfAnotherRecoveryKeyAreRefusedAndNothingIsStored() {
        val (app, _) = newApp()
        val current = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(current)
        val other = softwareApp(File(temporary.newFolder(), "k")).crypto.setup.createRecoveryKey()
        val model = enter(app)

        enterAll(model, other.words())

        assertEquals(EnterDifferentKey(current.keyId.toString()), model.state.value)
        assertEquals(current.keyId, app.crypto.status().keyId)
        model.onEnterOther()
        assertEquals(List(24) { "" }, (model.state.value as EnterWords).words)
    }

    @Test
    fun otherWordsInASetupThatStoppedOfferToStartOver() {
        val (app, folder) = newApp()
        val lost = app.crypto.setup.createRecoveryKey()
        stoppedSetup(app, folder, lost)
        val fresh = softwareApp(File(temporary.newFolder(), "k")).crypto.setup.createRecoveryKey()
        val model = enter(app)

        enterAll(model, fresh.words())
        assertEquals(EnterStartOverOffer(), model.state.value)
        model.onStartOverWithThese()
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT), model.state.value)
        assertEquals(fresh.keyId, app.crypto.status().keyId)
        assertFalse(app.crypto.status().setupIsUnfinished)
    }

    @Test
    fun startOverWithANewKeyFromTheSecurityScreen() {
        val (app, folder) = newApp()
        stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
        val model = create(app, startOver = true)

        createUpToKeeping(model)
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT), model.state.value)
        assertFalse(app.crypto.status().setupIsUnfinished)
        assertTrue(app.crypto.status().hasDerivedKeys)
    }

    @Test
    fun createWithoutStartOverInAStoppedSetupSendsTheUserToTheSecurityScreen() {
        val (app, folder) = newApp()
        stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
        assertEquals("before any words show", FlowFailed(SecurityProblem.SETUP_UNFINISHED), create(app).state.value)
    }

    @Test
    fun startingOverShowsAndTakesNoWordsWhileNobodyNeedsTo() {
        val (kept, keptFolder) = newApp()
        val key = kept.crypto.setup.createRecoveryKey()
        kept.crypto.setup.storeDerivedKeys(key)
        assertEquals(FlowFailed(SecurityProblem.ALREADY_SET_UP), create(kept, startOver = true).state.value)
        assertEquals(FlowFailed(SecurityProblem.ALREADY_SET_UP), enter(kept, startOver = true).state.value)

        kept.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        assertTrue(File(keptFolder, "record").delete())
        val (locked, lockedFolder) = newApp()
        withTheAppLockOn(locked)
        assertTrue(File(lockedFolder, "record").delete())
        listOf("the phone keeps the words" to kept, "the app lock is on" to locked).forEach { (why, app) ->
            assertEquals(why, FlowFailed(SecurityProblem.SETUP_UNFINISHED), create(app, startOver = true).state.value)
            assertEquals(why, FlowFailed(SecurityProblem.SETUP_UNFINISHED), enter(app, startOver = true).state.value)
        }
    }

    @Test
    fun otherWordsGetNoOfferToStartOverWhileThePhoneKeepsTheRightOnes() {
        val (app, folder) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        listOf("record", "backup", "file-key").forEach { assertTrue(File(folder, it).delete()) }
        val model = enter(app)

        enterAll(model, app.crypto.setup.createRecoveryKey().words())

        assertEquals(EnterDifferentKey(null), model.state.value)
    }

    @Test
    fun startingOverWithoutTheKeyOfTheFilesSaysThatTheyAreLost() {
        val (app, folder) = newApp()
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        listOf("record", "file-key").forEach { assertTrue(File(folder, it).delete()) }
        val model = enter(app)

        enterAll(model, app.crypto.setup.createRecoveryKey().words())

        assertEquals(EnterStartOverOffer(losesFiles = true), model.state.value)
    }

    @Test
    fun startingOverAfterAResetOfTheAppLockSaysThatItIsOff() {
        listOf("a new key", "other words").forEach { way ->
            val (app, folder) = newApp()
            withTheAppLockOn(app)
            app.crypto.appLock.lock()
            app.screenLock = false
            app.screenLock = true
            assertEquals(AppLockState.RESET, app.crypto.appLock.state())
            assertTrue(File(folder, "record").delete())
            var told = 0
            val end = if (way == "a new key") {
                val model = CreateViewModel(app.crypto, startOver = true, inline, Random(7), onAppLockChanged = { told++ })
                createUpToKeeping(model)
                answer(model, PromptOutcome.SUCCEEDED)
                model.state.value
            } else {
                val model = EnterViewModel(app.crypto, startOver = false, inline, onAppLockChanged = { told++ })
                enterAll(model, app.crypto.setup.createRecoveryKey().words())
                assertEquals(EnterStartOverOffer(losesFiles = true), model.state.value)
                model.onStartOverWithThese()
                answer(model, PromptOutcome.SUCCEEDED)
                model.state.value
            }

            assertEquals(way, FlowDone(Kept.KEPT, appLockOff = true), end)
            assertEquals(way, AppLockState.OFF, app.crypto.appLock.state())
            assertEquals("$way: the watcher is told, so it shows no notice of its own", 1, told)
        }
    }

    @Test
    fun theRightWordsRepairADamagedKeyFile() {
        val (app, folder) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        damage(File(folder, "record"))
        assertTrue(app.crypto.status().needsRepair)
        val model = enter(app)

        enterAll(model, key.words())
        answer(model, PromptOutcome.CANCELLED)
        model.onSkipKeeping()

        assertFalse(app.crypto.status().needsRepair)
        assertEquals(key.keyId, app.crypto.status().keyId)
    }

    /** Gives [app] a recovery key and turns the app lock on, as the turn-on screen does. */
    private fun withTheAppLockOn(app: SoftwareKeysApp): RecoveryKey {
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.appLock.beginTurnOn(app.crypto.setup.checkAllWords(key)!!).finish()
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
        return key
    }

    @Test
    fun theWordsAfterAResetOpenTheFilesAndTheEndSaysThatTheAppLockIsOff() {
        val (app, _) = newApp()
        val key = withTheAppLockOn(app)
        app.crypto.appLock.lock()
        app.screenLock = false
        assertEquals(AppLockState.RESET, app.crypto.appLock.state())
        var told = 0
        val model = EnterViewModel(app.crypto, startOver = false, background = inline, onAppLockChanged = { told++ })

        enterAll(model, key.words())

        assertEquals(FlowDone(Kept.NO_SCREEN_LOCK, appLockOff = true), model.state.value)
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
        assertEquals("the watcher is told, so it shows no notice of its own", 1, told)
    }

    @Test
    fun aRepairOfTheKeyFileOfTheAppLockTurnsItOffAndTheEndSaysSo() {
        val (app, folder) = newApp()
        val key = withTheAppLockOn(app)
        app.crypto.appLock.lock()
        damage(File(folder, "file-key"))
        // The second prompt in a row finds the key file damaged. Only the words repair it.
        repeat(2) { assertThrows(BlobException::class.java) { app.crypto.appLock.beginUnlock().finish() } }
        var told = 0
        val model = EnterViewModel(app.crypto, startOver = false, background = inline, onAppLockChanged = { told++ })

        enterAll(model, key.words())
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT, appLockOff = true), model.state.value)
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
        assertEquals(1, told)
    }

    @Test
    fun aRepairOfAKeyFileThatCouldNotSayWhetherTheAppLockIsOnSaysThatItIsOff() {
        val (app, folder) = newApp()
        val key = withTheAppLockOn(app)
        app.crypto.appLock.lock()
        cut(File(folder, "file-key"))
        assertFalse(app.crypto.appLock.isStateCertain())
        var told = 0
        val model = EnterViewModel(app.crypto, startOver = false, background = inline, onAppLockChanged = { told++ })

        enterAll(model, key.words())
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT, appLockOff = true), model.state.value)
        assertTrue(app.crypto.appLock.isStateCertain())
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
        assertEquals("the watcher is told, so it no longer counts the app lock as on", 1, told)
    }

    @Test
    fun wordsThatChangeNothingAboutTheAppLockSayNothingAboutIt() {
        val (app, _) = newApp()
        val key = withTheAppLockOn(app)
        val model = EnterViewModel(app.crypto, startOver = false, background = inline, onAppLockChanged = { error("not told") })

        enterAll(model, key.words())
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT), model.state.value)
        assertEquals(AppLockState.ON, app.crypto.appLock.state())
    }

    @Test
    fun theKeptKeyIsShownOnceAfterThePromptAndLeavesWhenTheScreenStops() {
        val (app, _) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        val model = ShowViewModel(app.crypto, inline)

        model.onShow()
        val closed = (model.state.value as ShowIntro).prompt!!
        model.onPromptResult(closed, PromptOutcome.CANCELLED)
        assertEquals(ShowIntro(), model.state.value)
        model.onShow()
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        assertEquals(ShowWords(key.words()), model.state.value)

        model.onStop()
        assertEquals(ShowIntro(), model.state.value)
    }

    @Test
    fun aPromptAnsweredBeforeTheScreenStoppedShowsNoWordsOnceTheKeyIsRead() {
        val (app, _) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        val queued = QueuedDispatcher()
        val model = ShowViewModel(app.crypto, queued)
        model.onShow()
        queued.runAll()

        // The prompt succeeds, and the screen stops before the kept key is read.
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        model.onStop()
        queued.runAll()

        assertEquals("no words on a screen that stopped, and none on the way back", ShowIntro(), model.state.value)
        model.onShow()
        queued.runAll()
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        queued.runAll()
        assertEquals("a new prompt shows them", ShowWords(key.words()), model.state.value)
    }

    @Test
    fun aStopThatRunsBeforeThePromptsAnswerArrivesShowsNoWords() {
        val (app, _) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        val queued = QueuedDispatcher()
        val model = ShowViewModel(app.crypto, queued)
        model.onShow()
        queued.runAll()
        val prompt = (model.state.value as ShowIntro).prompt!!

        // The prompt succeeds as the screen stops. Android runs the stop first, and hands the answer over after it.
        model.onStop()
        model.onPromptResult(prompt, PromptOutcome.SUCCEEDED)
        queued.runAll()

        assertEquals("no words on a screen that stopped, and none on the way back", ShowIntro(), model.state.value)
        model.onShow()
        queued.runAll()
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        queued.runAll()
        assertEquals("a new prompt shows them", ShowWords(key.words()), model.state.value)
    }

    @Test
    fun aPromptAskedForBeforeAStopShowsNoWordsWhateverWasAskedForAfterIt() {
        val (app, _) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        val queued = QueuedDispatcher()
        val model = ShowViewModel(app.crypto, queued)
        model.onShow()
        queued.runAll()
        val first = (model.state.value as ShowIntro).prompt!!

        // The screen stops, and a second request is made before the first prompt is answered. Its prompt is not there yet.
        model.onStop()
        model.onShow()
        model.onPromptResult(first, PromptOutcome.SUCCEEDED)
        queued.runAll()

        // Each prompt carries the count of stops of its own request: the first was asked for before the stop.
        assertTrue("no words for the prompt asked for before the stop", model.state.value is ShowIntro)
        model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)
        queued.runAll()
        assertEquals("the prompt asked for after it shows them", ShowWords(key.words()), model.state.value)
    }

    /** A reference to the recovery key that a flow holds now, read from the ViewModel itself. */
    private fun heldKey(model: FlowViewModel<*>, owner: Class<*>, field: String): Any? =
        owner.getDeclaredField(field).apply { isAccessible = true }.get(model)

    @Test
    fun aFailureAfterTheFourWordsLeavesNoRecoveryKeyBehindTheFailureScreen() {
        val (app, _) = newApp()
        val model = create(app)
        model.onShowWords()
        val words = (model.state.value as CreateWords).words
        model.onWordsWritten()
        val confirm = model.state.value as CreateConfirm
        confirm.positions.forEachIndexed { index, position -> model.onAnswerChange(index, words[position - 1]) }
        // Meanwhile the app got its keys from another recovery key, for example on another screen.
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        assertNotNull(heldKey(model, CreateViewModel::class.java, "key"))

        model.onCheck()

        assertEquals(FlowFailed(SecurityProblem.ALREADY_SET_UP), model.state.value)
        assertNull("the new key left memory", heldKey(model, CreateViewModel::class.java, "key"))
        assertNull(heldKey(model, FlowViewModel::class.java, "keeping"))
    }

    @Test
    fun whenOnlyKeepingTheKeyFailsTheFlowDoesNotSayThatTheKeysWereNotStored() {
        // The Keystore fails for a moment, or Android cannot make the key that guards the kept copy.
        val failures = listOf<(SoftwareKeysApp, Boolean) -> Unit>(
            { app, fails -> app.keystoreFails = fails },
            { app, fails -> app.cannotMakeKeys = fails },
        )
        failures.forEach { set ->
            val (app, _) = newApp()
            // The flow asks for the keepers after the keys are stored and before it keeps the key.
            val suite = object : SuiteApps by SuiteApps.None {
                override fun keepers(): List<KeeperApp> = emptyList<KeeperApp>().also { set(app, true) }
            }
            val model = CreateViewModel(app.crypto, startOver = false, inline, Random(7), suite)

            val words = createUpToKeeping(model)

            assertEquals("only keeping failed", FlowKeeping(note = KeepNote.FAILED), model.state.value)
            set(app, false)
            assertTrue("the words on the paper are the app's recovery key", app.crypto.status().hasDerivedKeys)
            model.onKeepAgain()
            answer(model, PromptOutcome.SUCCEEDED)
            assertEquals(FlowDone(Kept.KEPT), model.state.value)
            assertEquals(words, app.crypto.setup.beginShowRecoveryKey().finish().words())
        }
    }

    @Test
    fun aFullPhoneAtTheEndOfKeepingTheKeyOffersAnotherTry() {
        val (app, folder) = newApp()
        val model = create(app)
        val words = createUpToKeeping(model)
        fillPhoneFor("recovery", folder)

        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals("nothing was kept", FlowKeeping(note = KeepNote.FAILED), model.state.value)
        assertFalse(app.crypto.status().keepsRecoveryKey)
        model.onKeepAgain()
        answer(model, PromptOutcome.SUCCEEDED)
        assertEquals(FlowDone(Kept.KEPT), model.state.value)
        assertEquals(words, app.crypto.setup.beginShowRecoveryKey().finish().words())
    }

    @Test
    fun aKeyThatIsInPlaceWhenKeepingItFailsIsNeverSaidToBeNotKept() {
        // What the app can read of the kept copy after the failure, and what the flow then says.
        listOf(false to Kept.KEPT, true to null).forEach { (readFails, kept) ->
            val (app, _) = newApp()
            val model = create(app)
            val words = createUpToKeeping(model)
            // The new file takes its place, and storage cannot say that it stays.
            app.keysetChangeFails = true
            if (readFails) app.keysetReadFails = { name -> name == "recovery" }

            answer(model, PromptOutcome.SUCCEEDED)

            assertEquals("the read fails too: $readFails", FlowDone(kept), model.state.value)
            assertNull("the key left memory", heldKey(model, FlowViewModel::class.java, "keeping"))
            app.keysetChangeFails = false
            app.keysetReadFails = null
            assertEquals("the phone keeps it", words, app.crypto.setup.beginShowRecoveryKey().finish().words())
        }
    }

    /**
     * Leaves only the `record` file of [words] to write, and lets the
     * storage fail once it is in place: it cannot say that the file stays.
     * With [unreadable], it cannot read the file then either.
     */
    private fun failAtTheEndOfStoring(app: SoftwareKeysApp, folder: File, words: List<String>, unreadable: Boolean) {
        folder.listFiles()?.forEach { it.delete() }
        // The note of the recovery key lies beside the folder. It would refuse other words.
        File(folder.parentFile, "${folder.name}-recovery-key-id").delete()
        stoppedSetup(app, folder, (RecoveryWords.parse(words.joinToString(" ")) as RecoveryWordsResult.Accepted).recoveryKey)
        app.keysetChangeFails = true
        if (unreadable) app.keysetReadFails = { name -> name == "record" }
    }

    @Test
    fun aNewRecoveryKeyThatIsInPlaceWhenStoringItFailsIsNeverSaidToBeNotStored() {
        listOf(false, true).forEach { startOver ->
            val (app, folder) = newApp()
            if (startOver) stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
            val model = create(app, startOver)

            val words = createUpToKeeping(model) { failAtTheEndOfStoring(app, folder, it, unreadable = false) }

            assertNotNull("start over: $startOver, the flow goes on", (model.state.value as FlowKeeping).prompt)
            app.keysetChangeFails = false
            answer(model, PromptOutcome.SUCCEEDED)
            assertEquals(FlowDone(Kept.KEPT), model.state.value)
            assertEquals("the words on the paper are the app's", words, app.crypto.setup.beginShowRecoveryKey().finish().words())
        }
    }

    @Test
    fun enteredWordsWhoseKeysAreInPlaceWhenStoringThemFailsAreNeverSaidToBeNotStored() {
        listOf(false, true).forEach { startOver ->
            val (app, folder) = newApp()
            val words = app.crypto.setup.createRecoveryKey().words()
            stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
            val model = enter(app, startOver)
            failAtTheEndOfStoring(app, folder, words, unreadable = false)

            enterAll(model, words)

            assertNotNull("start over: $startOver, the flow goes on", (model.state.value as FlowKeeping).prompt)
        }
    }

    @Test
    fun whenNobodyCanTellWhetherTheKeysAreStoredTheFlowSaysThat() {
        listOf(false, true).forEach { startOver ->
            val (app, folder) = newApp()
            if (startOver) stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
            val creates = create(app, startOver)
            createUpToKeeping(creates) { failAtTheEndOfStoring(app, folder, it, unreadable = true) }
            assertEquals("start over: $startOver", FlowFailed(SecurityProblem.CANNOT_TELL), creates.state.value)
            assertNull("the key left memory", heldKey(creates, CreateViewModel::class.java, "key"))

            val (other, otherFolder) = newApp()
            val words = other.crypto.setup.createRecoveryKey().words()
            stoppedSetup(other, otherFolder, other.crypto.setup.createRecoveryKey())
            val enters = enter(other, startOver)
            failAtTheEndOfStoring(other, otherFolder, words, unreadable = true)
            enterAll(enters, words)
            assertEquals("start over: $startOver", FlowFailed(SecurityProblem.CANNOT_TELL), enters.state.value)
        }
    }

    @Test
    fun keysThatAreSurelyNotStoredAreSaidToBeNotStored() {
        val (app, folder) = newApp()
        folder.mkdirs()
        val model = create(app)

        createUpToKeeping(model) { fillPhoneFor("record", folder) }

        assertEquals(FlowFailed(SecurityProblem.NOT_NOW), model.state.value)
        assertFalse(app.crypto.status().hasDerivedKeys)
    }

    @Test
    fun aKeepingStepThatFailsHoldsTheRecoveryKeyOnlyUntilNotNow() {
        val (app, _) = newApp()
        val model = create(app)
        createUpToKeeping(model)
        answer(model, PromptOutcome.CANCELLED)
        // The Keystore fails for a moment: the app's keys cannot be read now.
        app.keystoreFails = true

        model.onKeepAgain()

        assertEquals(FlowKeeping(note = KeepNote.FAILED), model.state.value)
        assertNotNull("held for a new try of the prompt", heldKey(model, FlowViewModel::class.java, "keeping"))
        model.onSkipKeeping()
        assertEquals(FlowDone(Kept.NOT_KEPT), model.state.value)
        assertNull("the key left memory", heldKey(model, FlowViewModel::class.java, "keeping"))
    }

    @Test
    fun anAppThatDoesNotKeepTheKeySaysSo() {
        val (app, _) = newApp()
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        val model = ShowViewModel(app.crypto, inline)

        model.onShow()

        assertEquals(ShowNotKept, model.state.value)
    }

    @Test
    fun aKeptKeyThatCannotBeReadNowIsNotSaidToBeGone() {
        val (app, _) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        val show = ShowViewModel(app.crypto, inline)
        val security = SecurityViewModel(app.crypto, inline)
        // Storage fails each read of the kept copy for a moment.
        app.keysetReadFails = { name -> name == "recovery" }

        show.onShow()
        assertEquals(ShowNotNow, show.state.value)
        security.refresh()
        assertNull("nobody can tell whether the key is kept", security.state.value.kept)

        app.keysetReadFails = null
        show.onShow()
        assertNotNull("Try again opens the prompt", (show.state.value as ShowIntro).prompt)
        security.refresh()
        assertEquals(Kept.KEPT, security.state.value.kept)

        // The Keystore cannot say either.
        app.keystoreFails = true
        show.onShow()
        assertEquals(ShowNotNow, show.state.value)
    }

    @Test
    fun aFlowNeverSaysThatAKeptKeyIsNotKeptBecauseItCannotBeReadNow() {
        val ends = (1..8).map { firstFailure ->
            val (app, _) = newApp()
            val key = app.crypto.setup.createRecoveryKey()
            app.crypto.setup.storeDerivedKeys(key)
            app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
            val model = enter(app)
            // Storage fails each read of the kept copy from this one on.
            var reads = 0
            app.keysetReadFails = { name -> name == "recovery" && ++reads >= firstFailure }

            enterAll(model, key.words())

            model.state.value
        }
        // Never the step that could not keep the key: its "Not now" ends with "This phone does not keep it."
        assertEquals("read before and after the app knew that it keeps the key", setOf(FlowDone(kept = null), FlowDone(Kept.KEPT)), ends.toSet())
    }

    @Test
    fun anAppThatKeepsTheKeyFromBeforeIsDoneWhenKeepingItAgainCannotBegin() {
        // What fails once the keys are stored, and what the app can then tell about the copy it keeps.
        val failures = listOf<Pair<(SoftwareKeysApp) -> Unit, Kept?>>(
            Pair({ it.keysetReadFails = { name -> name == "record" } }, Kept.KEPT),
            Pair({ it.keysetReadFails = { name -> name == "recovery" } }, null),
            Pair({ it.keystoreFails = true }, null),
        )
        failures.forEachIndexed { index, (fail, kept) ->
            val (app, _) = newApp()
            val key = app.crypto.setup.createRecoveryKey()
            app.crypto.setup.storeDerivedKeys(key)
            app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
            // The flow asks for the keepers after the keys are stored and before it keeps the key.
            val suite = object : SuiteApps by SuiteApps.None {
                override fun keepers(): List<KeeperApp> = emptyList<KeeperApp>().also { fail(app) }
            }
            val model = EnterViewModel(app.crypto, startOver = false, inline, suite = suite)

            enterAll(model, key.words())

            assertEquals("failure $index", FlowDone(kept), model.state.value)
            assertNull("the key left memory", heldKey(model, FlowViewModel::class.java, "keeping"))
            app.keysetReadFails = null
            app.keystoreFails = false
            assertTrue("it was kept all the time", app.crypto.setup.keepsRecoveryKey())
        }
    }

    @Test
    fun aDamagedKeptKeySendsTheUserToTheWords() {
        val (app, folder) = newApp()
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        damage(File(folder, "recovery"))
        val model = ShowViewModel(app.crypto, inline)

        // One prompt can go wrong by chance: the screen first asks to try again, and nothing else changes.
        listOf(ShowNotNow to false, ShowDamaged to true).forEach { (screen, damaged) ->
            model.onShow()
            model.onPromptResult((model.state.value as ShowIntro).prompt!!, PromptOutcome.SUCCEEDED)

            assertEquals(screen, model.state.value)
            assertEquals(damaged, app.crypto.status().needsRepair)
            assertEquals(!damaged, app.crypto.status().keepsRecoveryKey)
        }
    }

    @Test
    fun theSecurityScreenShowsWhereTheKeyStandsAndWhereEachKeyLives() {
        val (app, _) = newApp()
        val model = SecurityViewModel(app.crypto, inline)
        model.refresh()
        assertEquals(SecurityState(loaded = true, kept = Kept.NOT_KEPT), model.state.value)

        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        app.crypto.setup.beginKeepRecoveryKey(key)!!.finish()
        model.refresh()
        val state = model.state.value
        assertEquals(RecoveryKeyState.SET_UP, state.recoveryKey)
        assertEquals(key.keyId.toString(), state.keyId)
        assertEquals(Kept.KEPT, state.kept)
        assertEquals(
            listOf(HardwareKeyKind.BACKGROUND, HardwareKeyKind.UNLOCKED, HardwareKeyKind.RECOVERY_GUARD),
            state.keys.map { it.kind },
        )
        assertTrue("the stand-in is software only", state.keys.all { it.level == SecurityLevel.SOFTWARE })
        assertTrue(state.softwareOnly)

        app.screenLock = false
        model.refresh()
        assertEquals(Kept.NO_SCREEN_LOCK, model.state.value.kept)
        assertFalse(model.state.value.hasScreenLock)
    }

    @Test
    fun anAppWithoutARecoveryKeyWhoseKeyFileIsCutCanOnlyGiveUpItsFiles() {
        val (app, folder) = newApp()
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        // The app drops its keys from memory. One still there would repair the file.
        app.crypto.onScreenOff()
        cut(File(folder, "file-key"))
        assertFalse(app.crypto.appLock.isStateCertain())
        assertEquals("no stored keyset can prove any words", FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED), enter(app).state.value)

        val model = SecurityViewModel(app.crypto, inline)
        model.refresh()
        assertFalse(model.state.value.needsRepair)
        assertTrue("the way out that the lock screen names", model.state.value.filesCanBeGivenUp)
        model.onGiveUpFiles()

        assertTrue("the app can tell again whether its app lock is on", app.crypto.appLock.isStateCertain())
        assertEquals(AppLockState.OFF, app.crypto.appLock.state())
    }

    @Test
    fun theSecurityScreenGivesUpFilesWhoseKeysAreDamaged() {
        val (app, folder) = newApp()
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        // The app drops its keys from memory. One still there would repair the file.
        app.crypto.onScreenOff()
        damage(File(folder, "file-key"))
        val model = SecurityViewModel(app.crypto, inline)
        model.refresh()
        assertTrue(model.state.value.filesCanBeGivenUp)
        assertFalse("no words can bring a random key back", model.state.value.needsRepair)

        model.onGiveUpFiles()

        assertFalse(model.state.value.filesCanBeGivenUp)
        assertNull(model.state.value.keyId)
    }

    @Test
    fun startingOverSaysThatFilesMustBeGivenUpBeforeTheUserWritesOrTypesWords() {
        listOf("file-key", "file-key-old").forEach { damaged ->
            val (app, folder) = newApp()
            // A file was added before the setup, so the setup left a file-key-old too.
            app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
            stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
            damage(File(folder, damaged))

            assertEquals(damaged, FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED), create(app, startOver = true).state.value)
            assertEquals(damaged, FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED), enter(app, startOver = true).state.value)
            assertTrue("$damaged: the words of the stopped setup are still asked for", enter(app).state.value is EnterWords)

            SecurityViewModel(app.crypto, inline).onGiveUpFiles()
            assertEquals("$damaged: the way on that the message names", CreateIntro, create(app, startOver = true).state.value)
            assertTrue(damaged, enter(app, startOver = true).state.value is EnterWords)
        }
    }

    @Test
    fun aFirstRecoveryKeyThatADamagedKeyFileWouldStopShowsAndAsksForNoWords() {
        val (app, folder) = newApp()
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        // The app drops its keys from memory. One still there would repair the file.
        app.crypto.onScreenOff()
        damage(File(folder, "file-key"))

        assertEquals(FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED), create(app).state.value)
        assertEquals(FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED), enter(app).state.value)

        SecurityViewModel(app.crypto, inline).onGiveUpFiles()
        assertEquals(CreateIntro, create(app).state.value)
        assertTrue(enter(app).state.value is EnterWords)
    }

    @Test
    fun aFirstRecoveryKeyShowsAndAsksForNoWordsWhileTheKeyOfTheFilesCannotBeRead() {
        val (app, _) = newApp()
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        val security = SecurityViewModel(app.crypto, inline)
        // Storage fails each read of the file for a moment.
        app.keysetReadFails = { name -> name == "file-key" }

        security.refresh()
        assertTrue("the security screen asks to try again", security.state.value.failed)
        assertEquals(FlowFailed(SecurityProblem.NOT_NOW), create(app).state.value)
        assertEquals(FlowFailed(SecurityProblem.NOT_NOW), enter(app).state.value)

        app.keysetReadFails = null
        security.refresh()
        assertEquals(RecoveryKeyState.NONE, security.state.value.recoveryKey)
        assertEquals(CreateIntro, create(app).state.value)
        assertTrue(enter(app).state.value is EnterWords)
    }

    @Test
    fun theWordsOfAFinishedSetupAreAskedForAlsoWhenTheOldKeyOfTheFilesIsDamaged() {
        val (app, folder) = newApp()
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        val key = app.crypto.setup.createRecoveryKey()
        app.crypto.setup.storeDerivedKeys(key)
        damage(File(folder, "file-key-old"))
        assertTrue(app.crypto.status().filesCanBeGivenUp)
        val model = enter(app)

        enterAll(model, key.words())
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals("they keep the key all the same", FlowDone(Kept.KEPT), model.state.value)
    }

    @Test
    fun otherWordsGetNoOfferToStartOverThatADamagedKeyFileWouldStop() {
        val (app, folder) = newApp()
        app.crypto.files.wrap("0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff", app.crypto.files.newFileKey())
        stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
        // No words bring this one back.
        damage(File(folder, "file-key-old"))
        val model = enter(app)

        enterAll(model, app.crypto.setup.createRecoveryKey().words())

        assertEquals("the offer says that the files stay", FlowFailed(SecurityProblem.FILE_KEYS_DAMAGED), model.state.value)
        assertNull("the words left memory", heldKey(model, EnterViewModel::class.java, "entered"))
    }

    @Test
    fun otherWordsAreCalledTheWrongOnesWhileTheRightOnesStillBringTheFilesBack() {
        val (app, folder) = newApp()
        val right = app.crypto.setup.createRecoveryKey()
        stoppedSetup(app, folder, right)
        // A file added after the setup stopped: the words of that setup bring its key back.
        val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
        val wrapped = app.crypto.files.wrap(fileId, app.crypto.files.newFileKey())
        // The app drops its keys from memory. One still there would repair the file.
        app.crypto.onScreenOff()
        damage(File(folder, "file-key"))
        val model = enter(app)

        enterAll(model, app.crypto.setup.createRecoveryKey().words())
        assertEquals("nobody is told to give the files up", EnterDifferentKey(null), model.state.value)
        assertNull("the words left memory", heldKey(model, EnterViewModel::class.java, "entered"))

        model.onEnterOther()
        enterAll(model, right.words())
        answer(model, PromptOutcome.SUCCEEDED)

        assertEquals(FlowDone(Kept.KEPT), model.state.value)
        // This throws if the file does not open.
        app.crypto.files.unwrap(fileId, wrapped)
    }

    @Test
    fun whileTheKeystoreFailsTheSecurityScreenDoesNotCallTheListOfKeysEmpty() {
        val (app, _) = newApp()
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        val model = SecurityViewModel(app.crypto, inline)
        app.keystoreFails = true

        model.refresh()

        assertEquals(emptyList<KeyRow>(), model.state.value.keys)
        assertTrue(model.state.value.keysUnsure)
        app.keystoreFails = false
        model.refresh()
        assertEquals(listOf(HardwareKeyKind.BACKGROUND, HardwareKeyKind.UNLOCKED), model.state.value.keys.map { it.kind })
        assertFalse(model.state.value.keysUnsure)
    }

    @Test
    fun whileTheRecordFileCannotBeReadNoScreenOffersANewRecoveryKey() {
        val (app, folder) = newApp()
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        val model = SecurityViewModel(app.crypto, inline)

        // Storage fails each read of the record file. Android still says that the file is there.
        app.keysetReadFails = { name -> name == "record" }
        model.refresh()
        assertEquals(RecoveryKeyState.SET_UP, model.state.value.recoveryKey)
        assertTrue("the screen asks to try again", model.state.value.canWriteUnreadableAgain)
        assertEquals("no new words are shown", FlowFailed(SecurityProblem.ALREADY_SET_UP), create(app).state.value)

        // Android cannot even say whether there is a record file.
        val record = File(folder, "record")
        val whole = record.readBytes()
        hideStorageUnder(record)
        model.refresh()
        assertTrue("the keys could not be read now", model.state.value.failed)
        assertEquals("no new words are shown", FlowFailed(SecurityProblem.NOT_NOW), create(app).state.value)

        app.keysetReadFails = null
        Files.delete(record.toPath())
        record.writeBytes(whole)
        model.refresh()
        assertEquals(RecoveryKeyState.SET_UP, model.state.value.recoveryKey)
        assertFalse(model.state.value.canWriteUnreadableAgain)
    }

    @Test
    fun theSecurityScreenSaysWhenASetupStopped() {
        val (app, folder) = newApp()
        stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
        val model = SecurityViewModel(app.crypto, inline)

        model.refresh()

        assertEquals(RecoveryKeyState.UNFINISHED, model.state.value.recoveryKey)
    }

    @Test
    fun whileAKeyFileOfAStoppedSetupCannotBeReadStartOverIsNotOffered() {
        val (app, folder) = newApp()
        stoppedSetup(app, folder, app.crypto.setup.createRecoveryKey())
        val model = SecurityViewModel(app.crypto, inline)
        app.keysetReadFails = { name -> name == "file-key" }

        model.refresh()

        assertTrue("the keys could not be read now", model.state.value.failed)
        app.keysetReadFails = null
        model.refresh()
        assertEquals(RecoveryKeyState.UNFINISHED, model.state.value.recoveryKey)
    }

    @Test
    fun anAppLockWhoseStateNobodyCanTellIsNotCalledOff() {
        val (app, folder) = newApp()
        app.crypto.setup.storeDerivedKeys(app.crypto.setup.createRecoveryKey())
        val model = SecurityViewModel(app.crypto, inline)
        model.refresh()
        assertFalse(model.state.value.appLockUnsure)
        cut(File(folder, "file-key"))

        model.refresh()
        assertTrue(model.state.value.appLockUnsure)

        app.screenLock = false
        model.refresh()
        assertFalse("without a screen lock it cannot be on", model.state.value.appLockUnsure)
    }

    /** A setup with [key] that stopped just before `record`: its file is gone, the others are stored. */
    private fun stoppedSetup(app: SoftwareKeysApp, folder: File, key: RecoveryKey) {
        app.crypto.setup.storeDerivedKeys(key)
        File(folder, "record").delete()
        assertTrue(app.crypto.status().setupIsUnfinished)
    }
}
