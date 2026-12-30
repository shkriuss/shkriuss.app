package app.shkriuss.core.backup

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments as PickerDocuments
import app.shkriuss.core.testing.TestIdSource
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * [BackupViewModel]: which dialog shows while a backup or a restore works
 * and once it has ended, what a tap does meanwhile, which file a restore
 * takes, and what opens once the recovery key is there. The runner is a
 * real one on [FakeApp], with real keys and the documents of a test file
 * picker; [BackupRunnerTest] has its own steps.
 *
 * Everything runs on the test's thread, so each call returns once its work
 * has ended. A test does something in the middle of the work while a
 * document is opened: `wt` for the backup, `r` for its check, for a look
 * and for a restore.
 */
@RunWith(RobolectricTestRunner::class)
class BackupViewModelTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = TestClock()
    private lateinit var keys: SoftwareKeysApp
    private lateinit var app: FakeApp
    private lateinit var runner: BackupRunner
    private lateinit var model: BackupViewModel
    private val state get() = model.state.value
    private val document = PickerDocuments.uri("water.shkbackup")

    /** How often the app read its keys. */
    private var keyReads = 0

    /** The app's read of its keys. It ends a pending move of the file keys, as the read of each app does. */
    private var readKeys: suspend () -> Unit = { runner.finishPendingFileKeyMove() }

    @Before
    fun anAppWithoutARecoveryKeyAndAPlaceForDocuments() {
        PickerDocuments.folder = temporary.newFolder()
        Robolectric.setupContentProvider(PickerDocuments::class.java, PickerDocuments.AUTHORITY)
        keys = SoftwareKeysApp(temporary.newFolder(), WATER)
        app = FakeApp(temporary.newFolder())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runner = BackupRunner(context, keys.crypto, WATER, CountsNotes, databaseFile(), app, clock, { ZoneOffset.UTC }, Dispatchers.Unconfined)
        model = BackupViewModel(
            runner,
            {
                keyReads++
                readKeys()
            },
            Dispatchers.Unconfined,
        )
    }

    @After
    fun theDocumentsOpenAgain() {
        PickerDocuments.onOpen = {}
    }

    private fun giveKeys() {
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
    }

    /** Puts a backup with [records] into [to]. The app itself holds nothing afterwards. */
    private fun aBackupWith(vararg records: BackupRecord, to: Uri = document) {
        app.records.clear()
        app.add(*records)
        model.write(to)
        assertTrue("the backup of the test is written", state.step is BackupStep.Written)
        model.close()
        app.records.clear()
    }

    /** Runs [change] whenever a document is opened, and returns the modes and the dialogs that show right after it, in order. */
    private fun whileADocumentIsOpened(change: () -> Unit = {}): List<Pair<String, BackupStep?>> {
        val seen = mutableListOf<Pair<String, BackupStep?>>()
        PickerDocuments.onOpen = { mode ->
            change()
            seen += mode to state.step
        }
        return seen
    }

    private fun namesOfRecords() = app.records.keys.toList()

    // Going on, once the recovery key is there.

    @Test
    fun atFirstNoDialogShowsAndNothingOpens() {
        assertEquals(BackupScreen(step = null, open = null), state)
        assertEquals("the keys are not read by themselves", 0, keyReads)
    }

    @Test
    fun aBackupARestoreAndTheAppLockEachOpenTheirScreenOnce() {
        model.goOn(RecoveryKeyNeed.BACKUP)
        assertEquals(BackupOpen.NewDocument(runner.suggestedName()), state.open)
        model.opened()
        assertNull(state.open)

        model.goOn(RecoveryKeyNeed.RESTORE)
        assertEquals(BackupOpen.Document, state.open)
        model.opened()

        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertEquals(BackupOpen.AppLock, state.open)
        model.opened()

        assertEquals("nothing of this is a dialog", BackupScreen(), state)
        assertEquals("the keys are read before each", 3, keyReads)
    }

    @Test
    fun nothingOpensBeforeTheKeysWereReadAndASecondRequestMeanwhileIsIgnored() {
        val read = CompletableDeferred<Unit>()
        readKeys = { read.await() }

        model.goOn(RecoveryKeyNeed.RESTORE)
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertNull("the keys are not read yet", state.open)
        read.complete(Unit)
        assertEquals("only the first opens", BackupOpen.Document, state.open)
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertEquals("also until its screen has opened", BackupOpen.Document, state.open)
        assertEquals(1, keyReads)

        model.opened()
        assertNull("the second one does not come later", state.open)
        model.goOn(RecoveryKeyNeed.APP_LOCK)
        assertEquals(BackupOpen.AppLock, state.open)
    }

    @Test
    fun syncOpensNothingHereAndDoesNotStandInTheWay() {
        model.goOn(RecoveryKeyNeed.SYNC)
        assertNull(state.open)
        assertEquals(0, keyReads)

        model.goOn(RecoveryKeyNeed.APP_LOCK)

        assertEquals(BackupOpen.AppLock, state.open)
    }

    @Test
    fun aPendingMoveOfTheFileKeysHasEndedBeforeTheUserPicksThePlaceOfABackup() {
        keys.crypto.files.wrap(TestIdSource.idNumber(1), keys.crypto.files.newFileKey())
        giveKeys()
        assertFalse("while one is pending, no backup is made", keys.crypto.backups.mayMakeBackup())

        model.goOn(RecoveryKeyNeed.BACKUP)
        model.opened()
        model.write(document)

        assertEquals(BackupStep.Written(count = 0), state.step)
    }

    @Test
    fun aDialogAndAScreenThatWaitsToOpenLeaveEachOtherAlone() {
        model.goOn(RecoveryKeyNeed.APP_LOCK)

        model.write(document)
        assertEquals(BackupScreen(step = BackupStep.NoKeys, open = BackupOpen.AppLock), state)

        model.opened()
        assertEquals(BackupScreen(step = BackupStep.NoKeys, open = null), state)
    }

    // Making a backup.

    @Test
    fun aBackupShowsThatItIsWrittenThenThatItIsCheckedAndThenHowItEnded() {
        giveKeys()
        app.add(record(1), record(2))
        val seen = whileADocumentIsOpened()

        model.write(document)

        assertEquals(listOf("wt" to BackupStep.Writing(), "r" to BackupStep.Checking()), seen)
        assertEquals(BackupStep.Written(count = 2), state.step)
        model.close()
        assertEquals("OK closes the dialog, and nothing opens", BackupScreen(), state)
    }

    @Test
    fun aBackupThatFailsSaysWhy() {
        model.write(document)

        assertEquals("the app has no keys", BackupStep.NoKeys, state.step)
    }

    @Test
    fun leavingThePickerDoesNothing() {
        giveKeys()
        aBackupWith(record(1))
        val seen = whileADocumentIsOpened()

        model.write(null)
        model.look(null)

        assertNull(state.step)
        assertEquals(emptyList<Pair<String, BackupStep?>>(), seen)
    }

    @Test
    fun whileTheAppWipesFirstNoTapChangesAnythingAndAFailedWipeSaysSo() {
        giveKeys()
        app.add(record(1))
        val other = PickerDocuments.uri("other.shkbackup")
        val seen = mutableListOf<BackupStep?>()
        var wiped = false
        val wipes = WipesFirst {
            everyTap(other)
            seen += state.step
            wiped
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        runner = BackupRunner(context, keys.crypto, WATER, wipes, databaseFile(), app, clock, { ZoneOffset.UTC }, Dispatchers.Unconfined)
        model = BackupViewModel(runner, {}, Dispatchers.Unconfined)

        model.write(document)

        assertEquals("one wipe, while \"Writing the backup\" shows", listOf<BackupStep?>(BackupStep.Writing()), seen)
        assertEquals(BackupStep.NotWiped, state.step)
        model.write(document)
        assertEquals("it shows until OK", 1, seen.size)
        model.close()
        assertEquals("OK closes the dialog, and nothing opens", BackupScreen(), state)

        wiped = true
        model.write(document)
        assertEquals("tried again", BackupStep.Written(count = 1), state.step)
        assertFalse(PickerDocuments.file("other.shkbackup").exists())
    }

    // Looking at a backup and restoring it.

    @Test
    fun aGoodFileIsCheckedThenAskedAboutThenRestored() {
        giveKeys()
        aBackupWith(record(1), record(2))
        val seen = whileADocumentIsOpened()

        model.look(document)
        assertEquals(listOf("r" to BackupStep.Checking()), seen)
        assertEquals(2L, (state.step as BackupStep.Question).count)
        assertEquals("nothing is taken before the answer", 0, app.restores)

        model.restore()
        assertEquals(listOf("r" to BackupStep.Checking(), "r" to BackupStep.Restoring()), seen)
        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf(TestIdSource.idNumber(1), TestIdSource.idNumber(2)), namesOfRecords())

        model.close()
        assertNull(state.step)
    }

    @Test
    fun aFileThatIsNotTakenSaysWhyAndRestoreTakesNothing() {
        giveKeys()
        PickerDocuments.file("photo.jpg").writeText("not a backup at all")

        model.look(PickerDocuments.uri("photo.jpg"))
        model.restore()

        assertEquals(BackupStep.Refused(BackupAnswer.NotABackup), state.step)
    }

    @Test
    fun aRestoreTakesTheFileThatWasPickedLast() {
        giveKeys()
        val other = PickerDocuments.uri("other.shkbackup")
        aBackupWith(record(1))
        aBackupWith(record(2), to = other)

        model.look(document)
        model.close()
        model.look(other)
        model.restore()

        assertEquals(BackupStep.Restored, state.step)
        assertEquals(listOf(TestIdSource.idNumber(2)), namesOfRecords())
    }

    @Test
    fun cancelAtTheQuestionForgetsThePickedFile() {
        giveKeys()
        aBackupWith(record(1))
        model.look(document)

        model.close()
        assertNull(state.step)
        model.restore()

        assertNull("Restore has nothing to restore any more", state.step)
        assertEquals(0, app.restores)
    }

    @Test
    fun aFileThatHoldsAnotherBackupByNowIsAskedAboutAgainAndCanThenBeRestored() {
        giveKeys()
        aBackupWith(record(1))
        val older = PickerDocuments.file("water.shkbackup").readBytes()
        clock.advanceBy(60_000)
        aBackupWith(record(1), record(2))
        val newer = PickerDocuments.file("water.shkbackup").readBytes()
        PickerDocuments.file("water.shkbackup").writeBytes(older)
        model.look(document)
        assertEquals(1L, (state.step as BackupStep.Question).count)

        PickerDocuments.file("water.shkbackup").writeBytes(newer)
        model.restore()
        assertEquals("asked again, with what the file holds now", 2L, (state.step as BackupStep.Question).count)
        assertEquals("nothing is taken before the new answer", 0, app.restores)

        model.restore()
        assertEquals(BackupStep.Restored, state.step)
        assertEquals(2, app.records.size)
    }

    // A tap while something shows already.

    /** How often [everyTap] was called. */
    private var taps = 0

    /**
     * Every tap that a user could make: all of them do nothing while the
     * app works. If one started new work, that would open a document and
     * come back here: after ten times it ends, and the test fails.
     */
    private fun everyTap(other: Uri) {
        if (++taps > 10) return
        model.write(other)
        model.look(other)
        model.restore()
        model.close()
    }

    @Test
    fun whileABackupIsWrittenAndCheckedNoTapChangesAnything() {
        giveKeys()
        val other = PickerDocuments.uri("other.shkbackup")
        app.add(record(1))
        val seen = whileADocumentIsOpened { everyTap(other) }

        model.write(document)

        assertEquals("one backup and its check", listOf("wt" to BackupStep.Writing(), "r" to BackupStep.Checking()), seen)
        assertEquals(BackupStep.Written(count = 1), state.step)
        assertFalse(PickerDocuments.file("other.shkbackup").exists())
    }

    @Test
    fun whileAPickedFileIsCheckedAndRestoredNoTapChangesAnything() {
        giveKeys()
        val other = PickerDocuments.uri("other.shkbackup")
        aBackupWith(record(1))
        val seen = whileADocumentIsOpened { everyTap(other) }

        model.look(document)
        assertTrue(state.step is BackupStep.Question)
        model.restore()

        assertEquals("one look and one restore", listOf("r" to BackupStep.Checking(), "r" to BackupStep.Restoring()), seen)
        assertEquals(BackupStep.Restored, state.step)
        assertEquals(1, app.restores)
    }

    @Test
    fun whileADialogWaitsForItsAnswerNoOtherWorkStarts() {
        giveKeys()
        val other = PickerDocuments.uri("other.shkbackup")
        aBackupWith(record(1))
        aBackupWith(record(2), to = other)

        model.look(document)
        val question = state.step
        val seen = whileADocumentIsOpened()
        model.write(other)
        model.look(other)
        assertEquals("the question stays", question, state.step)
        assertEquals(emptyList<Pair<String, BackupStep?>>(), seen)

        model.restore()
        assertEquals(listOf(TestIdSource.idNumber(1)), namesOfRecords())
        model.write(other)
        model.look(other)
        model.restore()
        assertEquals("the end shows until OK", BackupStep.Restored, state.step)
        assertEquals("only the restore read a file", listOf("r" to BackupStep.Restoring()), seen)
    }
}
