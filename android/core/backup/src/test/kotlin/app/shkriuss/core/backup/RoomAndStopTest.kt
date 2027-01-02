package app.shkriuss.core.backup

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments as PickerDocuments
import java.io.File
import java.io.FileNotFoundException
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowParcelFileDescriptor

/**
 * An app with large files ([LargeFiles]): the free room is looked at before
 * a restore puts anything aside, and **Stop** ends a backup, its check and
 * the reading of a restore (docs/architecture/backup-format.md, "Work that
 * goes on"). [BackupWordsTest] has the words, and [BackupRunnerFilesTest]
 * what every app with files shares.
 *
 * As in [RunningBackupTest], everything runs on the test's thread where a
 * test names no other, and a test does something in the middle of the work
 * while a document is opened.
 */
@RunWith(RobolectricTestRunner::class)
class RoomAndStopTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = TestClock()
    private val document = PickerDocuments.uri("drive.shkbackup")
    private val staging get() = File(context.noBackupFilesDir, "shk-restore")
    private lateinit var keys: SoftwareKeysApp
    private lateinit var app: FakeApp

    /** What is free on the phone, and how often the app asked. */
    private var free = Long.MAX_VALUE
    private var looksAtTheRoom = 0
    private val large = LargeFiles(
        {
            looksAtTheRoom++
            free
        },
        KEEP_FREE,
    )

    @Before
    fun anAppWithANoteAndAFileOfAMegabyte() {
        PickerDocuments.folder = temporary.newFolder()
        Robolectric.setupContentProvider(PickerDocuments::class.java, PickerDocuments.AUTHORITY)
        keys = SoftwareKeysApp(temporary.newFolder(), WATER)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        app = FakeApp(temporary.newFolder()).apply {
            add(record(1), record(2, type = "file"))
            putFile(2, pattern(1_000_000))
            tellsFileBytes = true
        }
    }

    @After
    fun theDocumentsOpenAgain() {
        PickerDocuments.onOpen = {}
    }

    private fun runner(ofBackups: AppBackup = StoresFiles(large = large), work: CoroutineContext = Dispatchers.Unconfined) =
        BackupRunner(context, keys.crypto, WATER, ofBackups, databaseFile("files"), app, clock, { ZoneOffset.UTC }, work)

    /** Runs [then] whenever a document is opened in [mode]. */
    private fun whenOpened(mode: String, then: () -> Unit) {
        PickerDocuments.onOpen = { if (it == mode) then() }
    }

    private fun lengthOfTheBackup(): Long = PickerDocuments.file("drive.shkbackup").length()

    /** The document holds a backup of the app, and the app is empty. */
    private fun aBackupAndAnEmptyApp() {
        assertEquals(BackupStep.Written(count = 1, files = 1), runBlocking { runner().write(document) {} })
        app.records.clear()
        app.fileIds().forEach { File(app.fileStore, it).delete() }
    }

    private fun assertTheAppIsEmpty() {
        assertEquals(0, app.restores)
        assertEquals(emptyMap<String, String>(), app.snapshot())
        assertEquals("nothing is left in staging", emptyList<String>(), staging.list().orEmpty().toList())
    }

    /** What the app would say if Android stopped it now and it started again. */
    private fun saidAtTheNextStart(): BackupStep? = runner().running.run {
        start()
        step.value
    }

    // The room.

    @Test
    fun aBackupThatDoesNotFitIsRefusedBeforeTheQuestion() = runBlocking {
        aBackupAndAnEmptyApp()
        free = KEEP_FREE + lengthOfTheBackup() - 1
        val steps = mutableListOf<BackupStep>()

        val noRoom = runner().look(document) { steps += it } as BackupStep.NotEnoughRoom

        assertEquals(1, noRoom.missing)
        assertEquals("the whole file was read", BackupStep.Checking(100, canStop = true), steps.last())
        free++
        assertEquals("with one byte more it fits, and the same backup shows", noRoom.question, runner().look(document) {})
        assertTheAppIsEmpty()
    }

    /**
     * The look is the only way to check an older backup by hand, and
     * several dialogs send the user there. On a phone that is more than
     * half full with the files of the app, no backup of it fits. Whoever
     * makes room by erasing files that are "in the backup" must know that
     * the backup is whole.
     */
    @Test
    fun onAPhoneWithoutRoomACutOrChangedBackupIsStillDamaged() = runBlocking {
        aBackupAndAnEmptyApp()
        free = 0
        val whole = PickerDocuments.file("drive.shkbackup").readBytes()
        val middle = whole.size / 2
        val broken = mapOf(
            "cut in the middle" to whole.copyOf(middle),
            "without its last byte" to whole.copyOf(whole.size - 1),
            "one byte changed" to whole.copyOf().also { it[middle] = (it[middle] + 1).toByte() },
        )

        broken.forEach { (what, bytes) ->
            PickerDocuments.file("drive.shkbackup").writeBytes(bytes)
            assertEquals(what, BackupStep.Refused(BackupAnswer.Damaged), runner().look(document) {})
        }
        assertEquals(0, looksAtTheRoom)
        PickerDocuments.file("drive.shkbackup").writeBytes(whole)
        app.cannotRead = "end"
        assertTrue("so do the app's own checks", runCatching { runner().look(document) {} }.exceptionOrNull() is CannotReadException)
        app.cannotRead = null
        assertTrue(runner().look(document) {} is BackupStep.NotEnoughRoom)
        assertTheAppIsEmpty()
    }

    /** Between the question and the answer, the phone can have filled up. */
    @Test
    fun theRoomIsLookedAtAgainBeforeTheRestorePutsAnythingAside() = runBlocking {
        aBackupAndAnEmptyApp()
        val runner = runner()
        val question = runner.look(document) {} as BackupStep.Question
        free = 0

        val steps = mutableListOf<BackupStep>()

        assertEquals(BackupStep.NotEnoughRoom(KEEP_FREE + lengthOfTheBackup(), question), runner.restore(document, question) { steps += it })

        assertEquals("the file was read again", BackupStep.Checking(100, canStop = true), steps.last())
        assertTheAppIsEmpty()
        free = Long.MAX_VALUE
        assertEquals(BackupStep.Restored, runner.restore(document, question) {})
        assertEquals(1, app.fileIds().size)
    }

    /**
     * While the question shows, a storage app that syncs can put an older
     * and longer backup in the document, or a part of one. Whoever erases
     * files to make room must not read the date and the contents of the
     * backup that is not there any more.
     */
    @Test
    fun withoutRoomARestoreSaysWhatTheFileHoldsNow() = runBlocking {
        aBackupAndAnEmptyApp()
        val older = PickerDocuments.file("drive.shkbackup").readBytes()
        clock.nowMillis += 86_400_000
        app.add(record(3))
        assertEquals(BackupStep.Written(count = 1, files = 0), runner().write(document) {})
        app.records.clear()
        val runner = runner()
        free = KEEP_FREE + lengthOfTheBackup()
        val question = runner.look(document) {} as BackupStep.Question

        PickerDocuments.file("drive.shkbackup").writeBytes(older)
        val noRoom = runner.restore(document, question) {} as BackupStep.NotEnoughRoom
        assertEquals(KEEP_FREE + older.size - free, noRoom.missing)
        assertEquals(question.madeAt.minusDays(1), noRoom.question.madeAt)
        assertEquals(1, noRoom.question.backup.files)

        PickerDocuments.file("drive.shkbackup").writeBytes(older.copyOf(older.size - 1))
        assertEquals(BackupStep.Refused(BackupAnswer.Damaged), runner.restore(document, question) {})

        PickerDocuments.file("drive.shkbackup").writeBytes(older)
        var opened = 0
        whenOpened("r") { if (++opened == 2) free = Long.MAX_VALUE }
        assertEquals("there is room again, so it asks about this one", noRoom.question, runner.restore(document, question) {})
        assertTheAppIsEmpty()
    }

    /** Android stopped a restore of many gigabytes. What it put aside goes at the next start, and the same backup fits again. */
    @Test
    fun whatAStoppedRestoreLeftIsDeletedBeforeTheLookAtTheRoom() {
        aBackupAndAnEmptyApp()
        val length = lengthOfTheBackup()
        val left = File(staging, "a-stopped-restore/file-0").apply {
            checkNotNull(parentFile).mkdirs()
            writeBytes(pattern(1_000))
        }
        val threads = LastFirst()
        val leavesRoom = StoresFiles(large = LargeFiles({ KEEP_FREE + length - left.length() }, KEEP_FREE))
        val runner = runner(leavesRoom, threads)
        runner.start(CoroutineScope(Dispatchers.Unconfined))

        runner.running.look(document)
        threads.runAll()

        assertTrue("${runner.running.step.value}", runner.running.step.value is BackupStep.Question)
        assertFalse(left.exists())
    }

    /** What is wrong with the file matters more than the room: making room for a photo would help nobody. */
    @Test
    fun aFileThatIsNoBackupOfTheAppIsNamedFirst() = runBlocking {
        aBackupAndAnEmptyApp()
        free = 0
        keys = SoftwareKeysApp(temporary.newFolder(), WATER)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())

        val answer = (runner().look(document) {} as BackupStep.Refused).answer
        assertTrue("$answer", answer is BackupAnswer.OtherRecoveryKey)
        PickerDocuments.file("drive.shkbackup").writeBytes(pattern(5_000))
        assertEquals(BackupStep.Refused(BackupAnswer.NotABackup), runner().look(document) {})
        assertEquals(0, looksAtTheRoom)
    }

    /** The check after a backup puts nothing on the phone, and a backup is what makes room there. */
    @Test
    fun aBackupIsWrittenAndCheckedOnAFullPhone() = runBlocking {
        free = 0

        assertEquals(BackupStep.Written(count = 1, files = 1), runner().write(document) {})

        assertEquals(0, looksAtTheRoom)
    }

    /** A storage app that streams its files names no length. Then the room shows while the file is read. */
    @Test
    @Config(shadows = [StreamedDocuments::class])
    fun aDocumentThatDoesNotSayItsLengthIsReadAllTheSame() = runBlocking {
        aBackupAndAnEmptyApp()
        free = 0
        val steps = mutableListOf<BackupStep>()

        val question = runner().look(document) { steps += it } as BackupStep.Question

        assertEquals("no percent is known", setOf(BackupStep.Checking(canStop = true)), steps.toSet())
        assertEquals(BackupStep.Restored, runner().restore(document, question) {})
        assertEquals(1, app.fileIds().size)
        assertEquals(0, looksAtTheRoom)
    }

    /** Opened documents that are streams: Android knows the length of none. */
    @Implements(ParcelFileDescriptor::class)
    class StreamedDocuments : ShadowParcelFileDescriptor() {
        @Implementation
        public override fun getStatSize(): Long = -1
    }

    @Test
    fun theMissingRoomIsNeverNegativeOrWrong() {
        fun missing(free: Long, bytes: Long) = LargeFiles({ free }, keepFree = 100).missingFor(bytes)

        assertEquals(0, missing(free = 1_100, bytes = 1_000))
        assertEquals(1, missing(free = 1_099, bytes = 1_000))
        assertEquals("the phone is below what stays free already", 1_060, missing(free = 40, bytes = 1_000))
        assertEquals("an empty file", 0, missing(free = 100, bytes = 0))
        assertEquals("a storage app can name any length", Long.MAX_VALUE, missing(free = 0, bytes = Long.MAX_VALUE))
    }

    // Stop, while it writes.

    @Test
    fun aBackupThatIsStoppedSaysSoAtOnceAndLeavesNoBackup() {
        val runner = runner()
        val model = BackupViewModel(runner, {}, Dispatchers.Unconfined)
        whenOpened("wt") {
            model.stop()
            assertEquals("before the storage app answers", BackupStep.Stopped, model.state.value.step)
        }

        model.write(document)

        assertEquals(BackupStep.Stopped, model.state.value.step)
        assertEquals("until the user has read it", BackupStep.NotFinished, saidAtTheNextStart())
        model.close()
        assertNull(model.state.value.step)
        assertNull(saidAtTheNextStart())
        model.look(document)
        assertTrue("${model.state.value.step}", model.state.value.step is BackupStep.Refused)
        model.close()
        PickerDocuments.onOpen = {}
        model.write(document)
        assertEquals("the next one is made as always", BackupStep.Written(count = 1, files = 1), model.state.value.step)
    }

    /**
     * The app reads its records once before the document is opened, which
     * cuts off an older backup in it. A **Stop** until then saves that one.
     */
    @Test
    fun aBackupThatIsStoppedBeforeTheDocumentIsOpenedLeavesTheOlderOneWhole() {
        aBackupAndAnEmptyApp()
        val older = PickerDocuments.file("drive.shkbackup").readBytes()
        val model = BackupViewModel(runner(), {}, Dispatchers.Unconfined)
        val opened = mutableListOf<String>()
        PickerDocuments.onOpen = { opened += it }
        var lists = 0
        app.beforeTheEnd = {
            lists++
            assertEquals(BackupStep.Writing(canStop = true), model.state.value.step)
            model.stop()
            assertEquals("at once", BackupStep.Stopped, model.state.value.step)
        }

        model.write(document)

        assertEquals("only the read before the document is opened", 1, lists)
        assertEquals(emptyList<String>(), opened)
        assertArrayEquals(older, PickerDocuments.file("drive.shkbackup").readBytes())
        assertEquals(BackupStep.Stopped, model.state.value.step)
        model.close()
        assertNull(saidAtTheNextStart())
        model.look(document)
        assertTrue("as the dialog said, it can be checked", model.state.value.step is BackupStep.Question)
    }

    /** With the last bytes the document would be a backup, and "No backup was made" would be wrong. */
    @Test
    fun theVeryEndOfABackupCannotBeStopped() {
        val threads = LastFirst()
        val runner = runner(work = threads)
        val told = mutableListOf<BackupStep?>()
        val watching = CoroutineScope(Dispatchers.Unconfined).launch {
            runner.running.step.collect {
                told += it
                if (it is BackupStep.Writing && !it.canStop) runner.running.stop()
            }
        }

        runner.running.write(document)
        threads.runAll()
        watching.cancel()

        assertEquals(BackupStep.Written(count = 1, files = 1), told.last())
        assertEquals("the end was told", 1, told.count { it == BackupStep.Writing(100, canStop = false) })
    }

    @Test
    fun aCheckThatIsStoppedLeavesTheBackupThatWasWritten() {
        app.filesLeftOut = 3
        val runner = runner()
        val model = BackupViewModel(runner, {}, Dispatchers.Unconfined)
        whenOpened("r") {
            assertEquals(BackupStep.Checking(canStop = true), model.state.value.step)
            model.stop()
        }

        model.write(document)

        assertEquals(BackupStep.WrittenNotChecked(leftOut = 3), model.state.value.step)
        assertEquals(BackupStep.WrittenNotChecked(leftOut = 3), saidAtTheNextStart())
        PickerDocuments.onOpen = {}
        assertTrue(runBlocking { runner().look(document) {} } is BackupStep.Question)
    }

    // Stop, before a restore and while it reads.

    @Test
    fun aLookThatIsStoppedForgetsTheFile() {
        aBackupAndAnEmptyApp()
        val model = BackupViewModel(runner(), {}, Dispatchers.Unconfined)
        whenOpened("r") { model.stop() }

        model.look(document)

        assertEquals(BackupStep.RestoreStopped, model.state.value.step)
        model.restore()
        assertEquals("there is no question to answer", BackupStep.RestoreStopped, model.state.value.step)
        model.close()
        assertNull(model.state.value.step)
        assertTheAppIsEmpty()
    }

    @Test
    fun aRestoreThatIsStoppedWhileItReadsChangesNothing() {
        aBackupAndAnEmptyApp()
        val model = BackupViewModel(runner(), {}, Dispatchers.Unconfined)
        model.look(document)
        whenOpened("r") {
            assertEquals(BackupStep.Restoring(canStop = true), model.state.value.step)
            model.stop()
        }

        model.restore()

        assertEquals(BackupStep.RestoreStopped, model.state.value.step)
        assertTheAppIsEmpty()
        model.close()
        assertNull(saidAtTheNextStart())
    }

    /** **Stop** and **OK** can both come before the restore has begun on its thread. What it notes then must go too. */
    @Test
    fun aRestoreThatIsStoppedBeforeItBeginsLeavesNothingToSay() {
        aBackupAndAnEmptyApp()
        val threads = LastFirst()
        val model = BackupViewModel(runner(work = threads), {}, Dispatchers.Unconfined)
        model.look(document)
        threads.runAll()

        model.restore()
        model.stop()
        model.close()
        threads.runAll()

        assertNull(saidAtTheNextStart())
        assertTheAppIsEmpty()
    }

    /** From here on the app holds a part of the backup, and only the end of the restore makes it whole. */
    @Test
    fun onceARestoreWritesItCannotBeStopped() {
        aBackupAndAnEmptyApp()
        val model = BackupViewModel(runner(), {}, Dispatchers.Unconfined)
        model.look(document)
        app.beforeTheEnd = {
            assertEquals(BackupStep.Restoring(100, canStop = false), model.state.value.step)
            model.stop()
            assertEquals(BackupStep.Restoring(100, canStop = false), model.state.value.step)
        }

        model.restore()

        assertEquals(BackupStep.Restored, model.state.value.step)
        assertEquals(1, app.fileIds().size)
    }

    // A storage app that does not answer.

    private fun BackupViewModel.waitFor(what: (BackupStep?) -> Boolean) = runBlocking { withTimeout(30_000) { state.first { what(it.step) } } }

    private fun waitUntil(what: String, holds: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (!holds()) {
            assertTrue(what, System.nanoTime() < end)
            Thread.sleep(5)
        }
    }

    /** The next backup must not lose its mark to the one before, and must not write beside it. */
    @Test
    fun theDialogGoesWhileTheStorageAppHangsAndTheNextBackupWaitsForTheOneBefore() {
        val hangs = CountDownLatch(1)
        val asked = CountDownLatch(1)
        val opens = mutableListOf<String>()
        PickerDocuments.onOpen = { mode ->
            synchronized(opens) { opens += mode }
            if (opens.size == 1) {
                asked.countDown()
                hangs.await(30, TimeUnit.SECONDS)
            }
        }
        val model = BackupViewModel(runner(work = Dispatchers.IO), {}, Dispatchers.Unconfined)
        model.write(document)
        asked.await(30, TimeUnit.SECONDS)

        model.stop()
        assertEquals(BackupStep.Stopped, model.state.value.step)
        model.close()
        assertNull(model.state.value.step)
        waitUntil("the user has read it") { saidAtTheNextStart() == null }
        model.write(PickerDocuments.uri("next.shkbackup"))
        assertTrue("${model.state.value.step}", model.state.value.step is BackupStep.CheckingFiles)
        Thread.sleep(300)
        assertEquals("nothing else is opened yet", listOf("wt"), synchronized(opens) { opens.toList() })
        hangs.countDown()

        model.waitFor { it is BackupStep.Written }
        assertEquals(BackupStep.Written(count = 1, files = 1), saidAtTheNextStart())
        assertEquals(listOf("wt", "wt", "r"), opens)
    }

    @Test
    fun aStorageAppThatFailsAfterStopSaysNothingMore() {
        val model = BackupViewModel(runner(), {}, Dispatchers.Unconfined)
        whenOpened("wt") {
            model.stop()
            throw FileNotFoundException("the storage app refuses")
        }

        model.write(document)

        assertEquals(BackupStep.Stopped, model.state.value.step)
    }

    // What stays as it is.

    @Test
    fun anAppWithSmallFilesCannotBeStoppedAndNeverLooksAtTheRoom() {
        free = 0
        val model = BackupViewModel(runner(StoresFiles()), {}, Dispatchers.Unconfined)
        PickerDocuments.onOpen = {
            val shows = model.state.value.step
            model.stop()
            assertEquals(shows, model.state.value.step)
        }

        model.write(document)
        assertEquals(BackupStep.Written(count = 1, files = 1), model.state.value.step)
        model.close()
        model.look(document)
        model.restore()

        assertEquals(BackupStep.Restored, model.state.value.step)
        assertEquals(0, looksAtTheRoom)
    }

    @Test
    fun stopWithNothingToStopDoesNothing() {
        val model = BackupViewModel(runner(), {}, Dispatchers.Unconfined)
        model.stop()
        assertNull(model.state.value.step)

        model.write(document)
        model.stop()

        assertEquals("too late", BackupStep.Written(count = 1, files = 1), model.state.value.step)
    }

    // The end of a restore.

    /** Everything is in, but a power loss could still take it: the user must not delete the backup yet. */
    @Test
    fun aRestoreThatThePhoneDidNotConfirmAsksToKeepTheBackup() {
        aBackupAndAnEmptyApp()
        val model = BackupViewModel(runner(), {}, Dispatchers.Unconfined)
        model.look(document)
        app.beforeTheEnd = { throw NotStoredForGoodException() }

        model.restore()

        assertEquals(BackupStep.RestoredKeepBackup, model.state.value.step)
        assertEquals(1, app.fileIds().size)
        assertEquals("a stop now says to restore once more", BackupStep.RestoreNotFinished, saidAtTheNextStart())
    }

    private companion object {
        const val KEEP_FREE = 500_000_000L
    }
}
