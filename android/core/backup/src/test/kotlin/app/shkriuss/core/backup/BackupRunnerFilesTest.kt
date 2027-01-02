package app.shkriuss.core.backup

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments as PickerDocuments
import app.shkriuss.core.testing.TestIdSource
import java.io.File
import java.io.FileNotFoundException
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
 * [BackupRunner] in an app that stores files ([BackupFiles.Stored]): what
 * comes before each backup and in which order, the percent of each step,
 * the files that a backup leaves out or a restore does not bring in, and
 * the pending move of the file keys, which only the app ends.
 * [BackupRunnerTest] has what every app shares.
 */
@RunWith(RobolectricTestRunner::class)
class BackupRunnerFilesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val clock = TestClock()
    private lateinit var keys: SoftwareKeysApp
    private lateinit var app: FakeApp
    private lateinit var runner: BackupRunner
    private val document = PickerDocuments.uri("lists.shkbackup")

    /** What happened, in order: "wipe", "move", "look", each read of the records ("list"), and each opened document ("wt", "r"). */
    private val events = mutableListOf<String>()

    /** Every step the screen was told of. */
    private val steps = mutableListOf<BackupStep>()

    /** What the app does at each of the three before a backup, and at the end of a restore. */
    private var wipe: suspend () -> Boolean = { true }
    private var move: suspend () -> Unit = {}
    private var look: suspend (looked: (done: Long, total: Long) -> Unit) -> Unit = {}
    private var afterRestore: suspend () -> Unit = {}

    @Before
    fun anAppWithANoteAndAFileOfAMegabyte() {
        PickerDocuments.folder = temporary.newFolder()
        Robolectric.setupContentProvider(PickerDocuments::class.java, PickerDocuments.AUTHORITY)
        PickerDocuments.onOpen = { mode -> events += mode }
        keys = SoftwareKeysApp(temporary.newFolder(), WATER)
        app = FakeApp(temporary.newFolder()).apply {
            add(record(1), record(2, type = "file"))
            putFile(2, pattern(1_000_000))
            tellsFileBytes = true
        }
        val content = object : BackupContent by app {
            override suspend fun list(into: BackupSink) {
                events += "list"
                app.list(into)
            }

            override suspend fun restore(from: CheckedBackup) {
                app.restore(from)
                afterRestore()
            }
        }
        val stores = StoresFiles(
            move = {
                events += "move"
                move()
            },
            look = {
                events += "look"
                look(it)
            },
            wipe = {
                events += "wipe"
                wipe()
            },
        )
        runner = BackupRunner(context, keys.crypto, WATER, stores, databaseFile("files"), content, clock, { ZoneOffset.UTC }, Dispatchers.IO)
    }

    @After
    fun theDocumentsOpenAgain() {
        PickerDocuments.onOpen = {}
    }

    private fun giveKeys() {
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
    }

    private fun file() = PickerDocuments.file("lists.shkbackup")

    private fun write(): BackupStep = runBlocking { runner.write(document) { steps += it } }

    private fun look(): BackupStep = runBlocking { runner.look(document) { steps += it } }

    private fun restore(question: BackupStep.Question): BackupStep = runBlocking { runner.restore(document, question) { steps += it } }

    /** Runs [change] right before the document is opened to be read. */
    private fun beforeItIsRead(change: () -> Unit) {
        PickerDocuments.onOpen = { mode -> if (mode == "r") change() }
    }

    // What comes before a backup.

    /** An older backup in the document is whole until every file was looked at, and nothing deleted is looked at. */
    @Test
    fun theWipeTheMoveOfTheFileKeysAndTheLookAtTheFilesComeInThisOrderBeforeAnythingIsReadOrOpened() {
        giveKeys()

        assertEquals(BackupStep.Written(count = 1, files = 1), write())

        assertEquals(listOf("wipe", "move", "look", "list", "wt", "list", "r"), events)
        events.clear()
        assertEquals(BackupStep.Restored, restore(look() as BackupStep.Question))
        assertEquals("neither a look at a backup nor a restore does any of it", listOf("r", "r"), events)
    }

    @Test
    fun aWipeThatSaysNoStopsTheBackupBeforeTheMoveAndTheLook() {
        giveKeys()
        wipe = { false }

        assertEquals(BackupStep.NotWiped, write())

        assertEquals(listOf("wipe"), events)
    }

    @Test
    fun withoutARecoveryKeyNoFileIsLookedAtAndNoDocumentIsOpened() {
        assertEquals(BackupStep.NoKeys, write())

        assertEquals(listOf("wipe", "move"), events)
        assertFalse(file().exists())
    }

    /** The app's look says itself when it waits. The keys of a backup are asked for only after it. */
    @Test
    fun keysThatCannotBeUsedAfterTheLookOpenNoDocument() {
        giveKeys()
        look = { keys.phoneLocked = true }

        assertEquals(BackupStep.NoKeys, write())

        assertFalse(events.toString(), "wt" in events)
        assertFalse(file().exists())
    }

    @Test
    fun recordsThatCannotBeReadForTheLookEndTheBackupBeforeTheDocumentIsOpened() {
        giveKeys()
        write()
        val older = file().readBytes()
        events.clear()
        look = { throw SQLiteException("the disk refuses") }

        assertEquals(BackupStep.NotWritten, write())

        assertEquals(listOf("wipe", "move", "look"), events)
        assertTrue("the older backup in it is whole", older.contentEquals(file().readBytes()))
    }

    // The move of the file keys.

    /** The app made a file key before it had a recovery key. */
    private fun aFileKeyFromBeforeTheRecoveryKey() {
        keys.crypto.files.wrap(TestIdSource.idNumber(2), keys.crypto.files.newFileKey())
        giveKeys()
        assertTrue("the move is pending", keys.crypto.setup.fileKeyMoveIsPending())
    }

    @Test
    fun fileKeysThatCannotMoveYetStopTheBackupWithAStepOfTheirOwn() {
        aFileKeyFromBeforeTheRecoveryKey()

        assertEquals(BackupStep.FilesStillMoving, write())

        assertEquals("no file is read for nothing", listOf("wipe", "move"), events)
        move = { keys.crypto.setup.finishFileKeyMove(keepOld = false) }
        assertEquals("a backup lets the move go on by itself", BackupStep.Written(count = 1, files = 1), write())
    }

    /** ONLY THE APP'S OWN MOVE MAY END IT: a file whose key was not sealed again could never be opened again. */
    @Test
    fun aPendingMoveIsNeverEndedHere() {
        aFileKeyFromBeforeTheRecoveryKey()

        runner.finishPendingFileKeyMove()
        write()
        runBlocking { runner.start(this) }

        assertTrue(keys.crypto.setup.fileKeyMoveIsPending())
    }

    /** The app says twice whether it has files. If it could say two things, "Start empty" would lose them. */
    @Test
    fun anAppThatStoresFilesButNamesNoFolderForThemDoesNotStart() {
        assertThrows(IllegalArgumentException::class.java) {
            BackupRunner(context, keys.crypto, WATER, StoresFiles(), databaseFile(), app, clock, { ZoneOffset.UTC }, Dispatchers.IO)
        }
    }

    // The percent of each step.

    /**
     * The percents of [of], told one after the other: first none, while the
     * total is not known, and then from under 10 up to 100. A file of a
     * megabyte gives many.
     */
    private inline fun <reified T : BackupStep.Working> assertGoesTo100(of: List<BackupStep>) {
        val percents = of.filterIsInstance<T>().map { it.percent }
        val known = percents.dropWhile { it == null }.map { checkNotNull(it) }
        val what = "${T::class.simpleName}: $percents"
        assertTrue(what, known.first() < 10)
        assertEquals(what, 100, known.last())
        assertEquals(what, known.sorted(), known)
        assertTrue(what, known.distinct().size > 5)
    }

    @Test
    fun eachStepOfABackupIsToldAgainWithItsPercent() {
        giveKeys()
        look = { looked -> (0L..1_000L).forEach { looked(it, 1_000) } }

        assertEquals("the first dialog", BackupStep.CheckingFiles(), runner.firstStep)
        write()

        assertEquals("rounded down: 100 means done, and is told once", 1, steps.count { it == BackupStep.CheckingFiles(100) })
        assertGoesTo100<BackupStep.CheckingFiles>(steps)
        assertGoesTo100<BackupStep.Writing>(steps)
        assertGoesTo100<BackupStep.Checking>(steps)
        val kinds = steps.map { it::class }
        assertEquals("one after the other", kinds.distinct(), kinds.fold(emptyList<Any>()) { all, next -> if (all.lastOrNull() == next) all else all + next })
        assertTrue("each starts with the circle", BackupStep.Writing() in steps && BackupStep.Checking() in steps)
        assertTrue("files of this app are small: nothing has Stop", steps.none { it is BackupStep.Working && it.canStop })
    }

    @Test
    fun aLookAndARestoreAreToldAgainWithTheirPercent() {
        giveKeys()
        write()
        steps.clear()

        val question = look() as BackupStep.Question
        assertGoesTo100<BackupStep.Checking>(steps)
        assertEquals("nothing else", steps.filterIsInstance<BackupStep.Checking>(), steps)
        steps.clear()
        restore(question)

        assertGoesTo100<BackupStep.Restoring>(steps)
        assertEquals("nothing else", steps.filterIsInstance<BackupStep.Restoring>(), steps)
        assertTrue("files of this app are small: nothing has Stop", steps.none { it is BackupStep.Working && it.canStop })
    }

    @Test
    fun anAppWithoutAFileYetShowsTheCircle() {
        giveKeys()
        app.records.clear()
        app.fileIds().forEach { File(app.fileStore, it).delete() }
        look = { looked -> looked(0, 0) }

        assertEquals(BackupStep.Written(count = 0, files = 0), write())

        assertEquals(listOf(BackupStep.CheckingFiles(), BackupStep.Writing()), steps.distinct().take(2))
        assertFalse(steps.toString(), steps.any { it is BackupStep.Writing && it.percent != null })
    }

    // Files that a backup leaves out.

    @Test
    fun aBackupSaysHowManyFilesItLeftOutAlsoWhenItCouldNotBeChecked() {
        giveKeys()
        app.filesLeftOut = 3

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 3), write())
        val older = file().readBytes()

        clock.advanceBy(1)
        beforeItIsRead { file().writeBytes(older) }
        assertEquals("the storage app hands back an older copy", BackupStep.WrittenNotChecked(leftOut = 3), write())
        beforeItIsRead { throw FileNotFoundException("the storage app refuses to read") }
        assertEquals("it cannot be read again", BackupStep.WrittenNotChecked(leftOut = 3), write())
        beforeItIsRead { keys.phoneLocked = true }
        assertEquals("the phone locks", BackupStep.WrittenNotChecked(leftOut = 3), write())
    }

    // A restore.

    @Test
    fun aBackupWithFilesIsAskedAboutWithBothCountsAndRestoredWithTheFiles() {
        giveKeys()
        write()
        val before = app.snapshot()
        app.records.clear()
        app.fileIds().forEach { File(app.fileStore, it).delete() }

        val question = look() as BackupStep.Question
        assertEquals(1L, question.count)
        assertEquals(1L, question.backup.files)
        assertEquals(BackupStep.Restored, restore(question))

        assertEquals(before, app.snapshot())
    }

    /** The records are restored: "nothing has changed" would be wrong, and so would an end that names no files. */
    @Test
    fun filesThatDidNotMoveInAreSaidAtTheEndOfTheRestore() {
        giveKeys()
        write()
        val question = look() as BackupStep.Question
        app.records.clear()
        afterRestore = { throw FilesNotMovedInException() }

        assertEquals(BackupStep.RestoredFilesLeft, restore(question))

        assertEquals(2, app.records.size)
    }
}
