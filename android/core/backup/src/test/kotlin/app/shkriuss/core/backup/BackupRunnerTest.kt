package app.shkriuss.core.backup

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments as PickerDocuments
import app.shkriuss.core.testing.TestIdSource
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * [BackupRunner]: the step that each backup, look and restore ends with,
 * for every result and every failure of [Backups], what it does for an app
 * that stores no files, and the wipe before a backup in an app that wipes.
 * The app here is [FakeApp], which counts its
 * records of the type `note`, with real keys on the stand-in for the
 * Keystore and the documents of a test file picker.
 */
@RunWith(RobolectricTestRunner::class)
class BackupRunnerTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = TestClock()
    private var zone: ZoneId = ZoneOffset.UTC
    private lateinit var keyFolder: File
    private lateinit var keys: SoftwareKeysApp
    private lateinit var app: FakeApp
    private lateinit var content: OwnChecks
    private lateinit var runner: BackupRunner
    private val document = PickerDocuments.uri("notes.shkbackup")
    private val stagingFolder get() = File(context.noBackupFilesDir, "shk-restore")

    /** The records and files of [app], with checks of its own that refuse as an app's do. */
    private class OwnChecks(private val app: FakeApp) : BackupContent by app {
        /** The app's checks refuse every backup from now on. */
        var refuses = false

        /** Runs inside a restore, before the app takes the first record. */
        var onRestore: suspend () -> Unit = {}

        override fun checker(dataVersion: Int): BackupChecker {
            if (refuses) throw UnreadableBackupException("the test says so")
            return app.checker(dataVersion)
        }

        override suspend fun restore(from: CheckedBackup) {
            onRestore()
            app.restore(from)
        }
    }

    @Before
    fun anAppWithKeysAndAPlaceForDocuments() {
        PickerDocuments.folder = temporary.newFolder()
        Robolectric.setupContentProvider(PickerDocuments::class.java, PickerDocuments.AUTHORITY)
        keyFolder = temporary.newFolder()
        keys = SoftwareKeysApp(keyFolder, WATER)
        app = FakeApp(temporary.newFolder())
        content = OwnChecks(app)
        runner = BackupRunner(context, keys.crypto, WATER, CountsNotes, databaseFile(), content, clock, { zone }, Dispatchers.IO)
    }

    @After
    fun theDocumentsOpenAgain() {
        PickerDocuments.onOpen = {}
    }

    private companion object {
        /** Friday 13 November 2026, 23:30 UTC. */
        val HALF_AN_HOUR_BEFORE_MIDNIGHT: Long = LocalDateTime.of(2026, 11, 13, 23, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
    }

    private fun giveKeys() {
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
    }

    private fun file() = PickerDocuments.file("notes.shkbackup")

    private fun write(checking: () -> Unit = {}): BackupStep = runBlocking { runner.write(document) { if (it is BackupStep.Checking) checking() } }

    private fun look(): BackupStep = runBlocking { runner.look(document) {} }

    private fun restore(question: BackupStep.Question): BackupStep = runBlocking { runner.restore(document, question) {} }

    /** Runs [change] right before the document is opened to be read, as a storage app that does something of its own then. */
    private fun beforeItIsRead(change: () -> Unit) {
        PickerDocuments.onOpen = { mode -> if (mode == "r") change() }
    }

    /** Writes a backup that holds [records] and nothing else, and looks at it. The app itself then holds nothing. */
    private fun askedAbout(vararg records: BackupRecord): BackupStep.Question {
        app.records.clear()
        app.add(*records)
        write()
        app.records.clear()
        return look() as? BackupStep.Question ?: error("The backup of the test is not taken")
    }

    // Making a backup.

    @Test
    fun aBackupIsWrittenThenCheckedAndCountsTheRecordsTheAppCountsWithoutTheDeletedOnes() {
        giveKeys()
        app.add(record(1), record(2), record(3, deletedAt = TestClock.START_MILLIS + 3), record(4, type = "label"))
        val order = mutableListOf<String>()
        PickerDocuments.onOpen = { mode -> order += mode }

        val ended = write(checking = { order += "checking" })

        assertEquals(BackupStep.Written(count = 2), ended)
        assertEquals("written, then the screen is told, then read again", listOf("wt", "checking", "r"), order)
    }

    @Test
    fun aBackupWithNothingThatTheAppCountsCountsNone() {
        giveKeys()
        app.add(record(1, deletedAt = TestClock.START_MILLIS + 1), record(2, type = "label"))

        assertEquals(BackupStep.Written(count = 0), write())
        assertEquals(0L, (look() as BackupStep.Question).count)
    }

    @Test
    fun aBackupThatTheAppsOwnChecksRefuseIsNotUsable() {
        giveKeys()
        app.add(record(1))
        content.refuses = true

        assertEquals(BackupStep.WrittenNotUsable, write())
    }

    @Test
    fun aBackupWhoseEndIsLostIsNotUsable() {
        giveKeys()
        app.add(record(1))
        beforeItIsRead { file().writeBytes(file().readBytes().dropLast(10).toByteArray()) }

        assertEquals(BackupStep.WrittenNotUsable, write())
    }

    @Test
    fun aBackupThatCannotBeReadAgainIsNotChecked() {
        giveKeys()
        app.add(record(1))
        beforeItIsRead { throw FileNotFoundException("the storage app refuses to read") }

        assertEquals(BackupStep.WrittenNotChecked(), write())
    }

    @Test
    fun aBackupWhosePhoneLocksBeforeTheCheckIsNotChecked() {
        giveKeys()
        app.add(record(1))
        beforeItIsRead { keys.phoneLocked = true }

        assertEquals(BackupStep.WrittenNotChecked(), write())
    }

    @Test
    fun anOlderBackupThatTheStorageAppHandsBackIsNotTheOneJustWritten() {
        giveKeys()
        app.add(record(1))
        write()
        val older = file().readBytes()
        clock.advanceBy(1)
        beforeItIsRead { file().writeBytes(older) }

        assertEquals("the same records, made a millisecond earlier", BackupStep.WrittenNotChecked(), write())
    }

    @Test
    fun aDocumentThatCannotBeWrittenIsNotWrittenAndNotChecked() {
        giveKeys()
        var checked = false
        PickerDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }

        assertEquals(BackupStep.NotWritten, write(checking = { checked = true }))
        assertFalse(checked)
    }

    @Test
    fun recordsThatCannotBeReadEndTheBackupBeforeTheDocumentIsOpened() {
        giveKeys()
        app.add(record(1))
        write()
        val older = file().readBytes()
        app.failure = SQLiteException("the disk refuses")

        assertEquals(BackupStep.NotWritten, write())
        assertTrue("the older backup in it is whole", older.contentEquals(file().readBytes()))
    }

    @Test
    fun withoutUsableKeysNoBackupIsMadeAndNoDocumentIsOpened() {
        var opened = 0
        PickerDocuments.onOpen = { opened++ }
        assertEquals("no recovery key yet", BackupStep.NoKeys, write())

        giveKeys()
        keys.phoneLocked = true
        assertEquals("a locked phone", BackupStep.NoKeys, write())

        assertEquals(0, opened)
    }

    @Test
    fun theSuggestedNameHasTheNameOfTheAppAndTheDayInThePhonesTimeZoneNow() {
        clock.nowMillis = HALF_AN_HOUR_BEFORE_MIDNIGHT
        assertEquals("water-2026-11-13.shkbackup", runner.suggestedName())

        zone = ZoneOffset.ofHours(1)

        assertEquals("water-2026-11-14.shkbackup", runner.suggestedName())
    }

    // An app that wipes what was deleted.

    /** What happened, in order: "wipe", each read of the records ("list"), and each document that was opened ("wt", "r"). */
    private val events = mutableListOf<String>()

    /** From now on the app wipes with [wipe] before each backup. */
    private fun theAppWipes(wipe: suspend () -> Boolean) {
        val listed = object : BackupContent by content {
            override suspend fun list(into: BackupSink) {
                events += "list"
                content.list(into)
            }
        }
        val wipes = WipesFirst {
            events += "wipe"
            wipe()
        }
        runner = BackupRunner(context, keys.crypto, WATER, wipes, databaseFile(), listed, clock, { zone }, Dispatchers.IO)
        PickerDocuments.onOpen = { mode -> events += mode }
    }

    @Test
    fun theWipeRunsBeforeTheRecordsAreReadAndOnlyBeforeABackup() {
        giveKeys()
        app.add(record(1), record(2, content = "deleted words", deletedAt = TestClock.START_MILLIS + 2))
        theAppWipes {
            app.add(record(2, content = "", deletedAt = TestClock.START_MILLIS + 2))
            true
        }

        assertEquals(BackupStep.Written(count = 1), write(checking = { events += "checking" }))

        assertEquals("the records are read once before the document is opened", listOf("wipe", "list", "wt", "list", "checking", "r"), events)
        events.clear()
        val question = look() as BackupStep.Question
        assertEquals(BackupStep.Restored, restore(question))
        assertEquals("neither a look nor a restore wipes", listOf("r", "r"), events)
        events.clear()
        assertEquals(BackupStep.Written(count = 1), write())
        assertEquals("each backup wipes", "wipe", events.first())
    }

    /** The app decides. Budget goes on when only the write-ahead file could not be cut, Notes and Meals do not. */
    @Test
    fun aWipeThatSaysNoStopsTheBackupBeforeAnythingIsReadOrOpened() {
        giveKeys()
        app.add(record(1))
        write()
        val older = file().readBytes()
        theAppWipes { false }

        assertEquals(BackupStep.NotWiped, write(checking = { events += "checking" }))

        assertEquals(listOf("wipe"), events)
        assertTrue("the older backup in it is whole", older.contentEquals(file().readBytes()))
    }

    @Test
    fun aWipeThatTheDatabaseRefusesStopsTheBackupToo() {
        giveKeys()
        app.add(record(1))
        theAppWipes { throw SQLiteException("the disk is full") }

        assertEquals(BackupStep.NotWiped, write(checking = { events += "checking" }))

        assertEquals(listOf("wipe"), events)
        assertFalse(file().exists())
    }

    @Test
    fun aRecordThatIsStillNotWipedAfterTheWipeStopsTheBackupBeforeTheDocumentIsOpened() {
        giveKeys()
        app.add(record(1))
        write()
        val older = file().readBytes()
        theAppWipes { true }
        app.failure = NotWipedException()

        assertEquals(BackupStep.NotWiped, write(checking = { events += "checking" }))

        assertEquals(listOf("wipe", "list"), events)
        assertTrue("the older backup in it is whole", older.contentEquals(file().readBytes()))
    }

    /** The records are read a second time, into the document. What was deleted between the two reads must not go in either. */
    @Test
    fun aRecordThatIsDeletedWhileTheBackupIsWrittenLeavesNoBackup() {
        giveKeys()
        app.add(record(1))
        theAppWipes { true }
        app.failure = NotWipedException()
        app.listsThatWork = 1

        assertEquals(BackupStep.NotWiped, write(checking = { events += "checking" }))

        assertEquals(listOf("wipe", "list", "wt", "list"), events)
        assertEquals("the unfinished file is never taken for a backup", BackupStep.Refused(BackupAnswer.Damaged), look())
    }

    // Looking at a backup.

    @Test
    fun aGoodBackupGivesTheQuestionWithItsTimeInThePhonesTimeZoneNow() {
        giveKeys()
        clock.nowMillis = HALF_AN_HOUR_BEFORE_MIDNIGHT
        app.add(record(1), record(2, type = "label"))
        write()
        zone = ZoneOffset.ofHours(4)

        val question = look() as BackupStep.Question

        assertEquals(LocalDateTime.of(2026, 11, 14, 3, 30), question.madeAt)
        assertEquals(1L, question.count)
        assertEquals(BackupSummary(1, clock.nowMillis, records = 2, files = 0, notDeleted = mapOf("note" to 1L, "label" to 1L)), question.backup)
        assertEquals("a look takes nothing", 0, app.restores)
    }

    @Test
    fun aFileThatIsNotTakenGivesItsAnswer() {
        giveKeys()
        app.add(record(1))
        write()
        val good = file().readBytes()

        file().writeBytes("a photo".toByteArray())
        assertEquals(BackupStep.Refused(BackupAnswer.NotABackup), look())
        file().writeBytes(good.dropLast(1).toByteArray())
        assertEquals(BackupStep.Refused(BackupAnswer.Damaged), look())
        file().writeBytes(good)
        keys.phoneLocked = true
        assertEquals(BackupStep.Refused(BackupAnswer.NoKeysNow), look())
    }

    @Test
    fun aBackupOfAnotherKeyOrAnotherAppNamesIt() {
        giveKeys()
        val other = SoftwareKeysApp(temporary.newFolder(), WATER)
        other.crypto.setup.storeDerivedKeys(other.crypto.setup.createRecoveryKey())
        runBlocking { BackupRunner(context, other.crypto, WATER, CountsNotes, databaseFile(), app, clock, { zone }, Dispatchers.IO).write(document) {} }
        assertEquals(BackupStep.Refused(BackupAnswer.OtherRecoveryKey(other.crypto.backups.keyId())), look())

        val tasks = AppName.of("tasks")
        val ofTasks = SoftwareKeysApp(temporary.newFolder(), tasks)
        ofTasks.crypto.setup.storeDerivedKeys(ofTasks.crypto.setup.createRecoveryKey())
        runBlocking { BackupRunner(context, ofTasks.crypto, tasks, CountsNotes, databaseFile(), app, clock, { zone }, Dispatchers.IO).write(document) {} }
        assertEquals(BackupStep.Refused(BackupAnswer.OtherApp("tasks")), look())
    }

    @Test
    fun aBackupThatTheAppsOwnChecksRefuseIsUnreadableBeforeTheQuestion() {
        giveKeys()
        app.add(record(1))
        write()
        content.refuses = true

        assertEquals(BackupStep.Unreadable, look())
    }

    @Test
    fun aDocumentThatCannotBeReadIsNotRead() {
        giveKeys()
        app.add(record(1))
        write()
        beforeItIsRead { throw FileNotFoundException("the storage app refuses") }

        assertEquals(BackupStep.NotRead, look())
    }

    // Restoring a backup.

    @Test
    fun aRestoreTakesTheBackupOfTheQuestionThroughTheStagingFolder() {
        giveKeys()
        val question = askedAbout(record(1), record(2))
        var staged = emptyList<String>()
        content.onRestore = { staged = stagingFolder.list().orEmpty().toList() }

        assertEquals(BackupStep.Restored, restore(question))

        assertEquals(setOf(TestIdSource.idNumber(1), TestIdSource.idNumber(2)), app.records.keys)
        assertTrue("the backup is put aside in shk-restore", staged.isNotEmpty())
        assertEquals("and nothing is left there", emptyList<String>(), stagingFolder.list().orEmpty().toList())
    }

    @Test
    fun aDocumentThatNowHoldsAnotherBackupIsAskedAboutAgainAndNothingIsTaken() {
        giveKeys()
        val question = askedAbout(record(1))
        clock.advanceBy(60_000)
        app.add(record(1), record(2))
        write()
        app.records.clear()

        val again = restore(question)

        assertEquals(BackupStep.Question(question.madeAt.plusMinutes(1), 2, question.backup.copy(madeAt = clock.nowMillis, records = 2, notDeleted = mapOf("note" to 2L))), again)
        assertEquals(0, app.restores)
        assertEquals("the new answer takes it", BackupStep.Restored, restore(again as BackupStep.Question))
        assertEquals(2, app.records.size)
    }

    @Test
    fun aRestoreThatFindsAnotherFileInTheDocumentGivesItsAnswerAndTakesNothing() {
        giveKeys()
        val question = askedAbout(record(1))
        file().writeBytes(file().readBytes().dropLast(1).toByteArray())

        assertEquals(BackupStep.Refused(BackupAnswer.Damaged), restore(question))
        assertEquals(0, app.restores)
    }

    @Test
    fun whatTheAppCannotReadWhileItRestoresIsUnreadable() {
        giveKeys()
        val question = askedAbout(record(1))
        content.onRestore = { throw UnreadableBackupException("the test says so") }

        assertEquals(BackupStep.Unreadable, restore(question))
    }

    @Test
    fun aDatabaseThatRefusesTheRecordsHasNoRoom() {
        giveKeys()
        val question = askedAbout(record(1))
        content.onRestore = { throw SQLiteException("the disk is full") }

        assertEquals(BackupStep.NoRoom, restore(question))
    }

    @Test
    fun aBackupThatCannotBePutAsideHasNoRoom() {
        giveKeys()
        val question = askedAbout(record(1))
        // The staging folder cannot be made: a file stands in its place.
        stagingFolder.deleteRecursively()
        stagingFolder.writeText("in the way")

        assertEquals(BackupStep.NoRoom, restore(question))
        assertEquals(0, app.restores)
    }

    @Test
    fun aDocumentThatCannotBeReadAtTheRestoreIsNotRead() {
        giveKeys()
        val question = askedAbout(record(1))
        beforeItIsRead { throw FileNotFoundException("the storage app refuses") }

        assertEquals(BackupStep.NotRead, restore(question))
        assertEquals(0, app.restores)
    }

    @Test
    fun aRestoreIsNotCutWhenItsScreenGoesAway() = runBlocking {
        giveKeys()
        val question = askedAbout(record(1))
        val inside = CompletableDeferred<Unit>()
        val gone = CompletableDeferred<Unit>()
        var wentOn = false
        content.onRestore = {
            inside.complete(Unit)
            gone.await()
            yield()
            wentOn = true
        }

        val screen = launch { runner.restore(document, question) {} }
        val leaves = async(Dispatchers.Default) {
            inside.await()
            screen.cancel()
            gone.complete(Unit)
        }
        joinAll(screen, leaves)

        assertTrue("the app's restore ran to its end", wentOn)
        assertEquals(1, app.records.size)
    }

    @Test
    fun everyDocumentIsOpenedAndTheAppWipesWhereTheAppSaysAndNotOnTheThreadThatAsked() {
        giveKeys()
        app.add(record(1))
        val executor = Executors.newSingleThreadExecutor()
        try {
            val worker = executor.submit(Callable { Thread.currentThread() }).get()
            val opened = mutableListOf<Pair<String, Thread>>()
            val wipes = WipesFirst {
                opened += "the wipe" to Thread.currentThread()
                true
            }
            runner = BackupRunner(context, keys.crypto, WATER, wipes, databaseFile(), content, clock, { zone }, executor.asCoroutineDispatcher())
            PickerDocuments.onOpen = { mode -> opened += mode to Thread.currentThread() }

            write()
            val question = look() as BackupStep.Question
            assertEquals(BackupStep.Restored, restore(question))

            val modes = listOf("the wipe", "wt", "r", "r", "r")
            assertEquals("a backup, its check, the look and the restore", modes.map { it to worker }, opened)
        } finally {
            executor.shutdown()
        }
    }

    /** What a restore left that the app stopped in the middle of. */
    private fun aStoppedRestore() = File(stagingFolder, "a-stopped-restore/records").apply {
        checkNotNull(parentFile).mkdirs()
        writeText("left")
    }

    @Test
    fun theStartEmptiesTheStagingFolder() {
        val left = aStoppedRestore()

        runBlocking { runner.start(this) }

        assertFalse(left.exists())
    }

    /** Else it could delete what the new restore puts aside, and the first screen would wait for thousands of files. */
    @Test
    fun theStartDoesNotHoldTheAppAndARestoreWaitsUntilItHasEnded() {
        giveKeys()
        val question = askedAbout(record(1))
        val left = aStoppedRestore()
        val start = HeldFirst(Dispatchers.IO)
        runner = BackupRunner(context, keys.crypto, WATER, CountsNotes, databaseFile(), content, clock, { zone }, start)
        var opened = 0
        beforeItIsRead { opened++ }
        var leftWhenRestored = true
        content.onRestore = { leftWhenRestored = left.exists() }

        runBlocking {
            val scope = CoroutineScope(Job())
            runner.start(scope)
            assertTrue("the start goes on while its work still waits", left.exists())
            val restore = async(Dispatchers.Default) { runner.restore(document, question) {} }
            delay(300)
            assertFalse("the restore waits for it", restore.isCompleted)
            assertEquals(0, opened)
            start.goOn()

            assertEquals(BackupStep.Restored, restore.await())
            scope.cancel()
        }

        assertFalse("nothing was left once the restore took the records", leftWhenRestored)
        assertEquals(1, app.records.size)
    }

    @Test
    fun aRestoreWithoutAStartWaitsForNothing() {
        giveKeys()

        assertEquals(BackupStep.Restored, restore(askedAbout(record(1))))
    }

    // An app that stores no files. BackupRunnerFilesTest has one that stores some.

    /** A backup of records alone takes a moment: its dialog shows a circle, and never "Checking your files". */
    @Test
    fun anAppWithoutFilesIsToldEachStepOnceWithoutAPercent() {
        giveKeys()
        app.add(record(1, content = "words ".repeat(50_000)))
        val steps = mutableListOf<BackupStep>()

        assertEquals(BackupStep.Writing(), runner.firstStep)
        runBlocking { runner.write(document) { steps += it } }
        assertEquals(listOf(BackupStep.Writing(), BackupStep.Checking()), steps)
        steps.clear()
        runBlocking {
            val question = runner.look(document) { steps += it } as BackupStep.Question
            assertEquals(BackupStep.Restored, runner.restore(document, question) { steps += it })
        }

        assertEquals("the caller shows the first step itself", emptyList<BackupStep>(), steps)
    }

    /** The app says twice whether it has files. If it could say two things, its files would be lost. */
    @Test
    fun anAppThatSaysItHasNoFilesButNamesAFolderForThemDoesNotStart() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupRunner(context, keys.crypto, WATER, CountsNotes, databaseFile("photos"), content, clock, { zone }, Dispatchers.IO)
        }
    }

    /** The app holds a file, and its own checks take it, as in an app that forgot to refuse one. */
    private fun aBackupWithAFile() {
        app.add(record(1), record(2, type = "file"))
        app.putFile(2, pattern(100))
    }

    @Test
    fun anAppWithoutFilesNeverTakesABackupThatHoldsOne() {
        giveKeys()
        aBackupWithAFile()

        assertEquals("it could not be restored", BackupStep.WrittenNotUsable, write())
        assertEquals(BackupStep.Unreadable, look())
    }

    @Test
    fun aBackupWithAFileThatTakesThePlaceOfTheAskedOneIsRefusedToo() {
        giveKeys()
        val question = askedAbout(record(1))
        aBackupWithAFile()
        write()

        assertEquals(BackupStep.Unreadable, restore(question))
        assertEquals(0, app.restores)
    }

    /** The app made a file key before it had a recovery key. */
    private fun aFileKeyFromBeforeTheRecoveryKey() {
        keys.crypto.files.wrap(TestIdSource.idNumber(1), keys.crypto.files.newFileKey())
        giveKeys()
        assertTrue("the move is pending", keys.crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aPendingMoveOfTheFileKeysEndsAtOnceAndThenABackupCanBeMade() {
        aFileKeyFromBeforeTheRecoveryKey()
        assertEquals("until then none is made", BackupStep.NoKeys, write())

        runner.finishPendingFileKeyMove()

        assertFalse(keys.crypto.setup.fileKeyMoveIsPending())
        assertEquals("the old keys are not kept", emptyList<String>(), keyFolder.list().orEmpty().filter { it.startsWith("file-key-") })
        assertEquals(BackupStep.Written(count = 0), write())
        // With none pending it does nothing.
        runner.finishPendingFileKeyMove()
        assertEquals(BackupStep.Written(count = 0), write())
    }

    @Test
    fun withoutTheKeysOfARecoveryKeyThePendingMoveIsLeftAlone() {
        aFileKeyFromBeforeTheRecoveryKey()
        assertTrue(File(keyFolder, "record").delete())

        runner.finishPendingFileKeyMove()

        assertTrue(keys.crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun aPendingMoveStaysWhileTheOldKeysCannotBeRead() {
        aFileKeyFromBeforeTheRecoveryKey()
        keys.keysetReadFails = { name -> name == "file-key-old" }

        assertThrows(BlobException::class.java) { runner.finishPendingFileKeyMove() }

        keys.keysetReadFails = null
        assertTrue(keys.crypto.setup.fileKeyMoveIsPending())
    }
}
