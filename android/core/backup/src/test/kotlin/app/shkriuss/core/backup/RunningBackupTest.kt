package app.shkriuss.core.backup

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.security.RecoveryKeyNeed
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments as PickerDocuments
import app.shkriuss.core.testing.TestIdSource
import java.io.File
import java.io.FileNotFoundException
import java.time.ZoneOffset
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
 * [RunningBackup]: a backup, a look and a restore go on when Android ends
 * their screen, the next screen shows their dialog, and only one runs at a
 * time. When Android stops the app, its next start says what the user was
 * not told. The app keeps its access to the picked document until the end.
 *
 * A [Screen] is the [BackupViewModel] of one activity. Everything runs on
 * the test's thread, so each call returns once its work has ended. A test
 * does something in the middle of the work while a document is opened: `wt`
 * for the backup, `r` for its check, for a look and for a restore.
 */
@RunWith(RobolectricTestRunner::class)
class RunningBackupTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phone = GrantsOfDocuments(InstrumentationRegistry.getInstrumentation().targetContext)
    private val clock = TestClock()
    private lateinit var keys: SoftwareKeysApp
    private lateinit var app: FakeApp
    private lateinit var runner: BackupRunner
    private val document = PickerDocuments.uri("notes.shkbackup")
    private val markFile get() = File(phone.noBackupFilesDir, "shk-backup-mark")

    /** Android's record of what the app may open without a screen: what the app passed on to itself. */
    private class GrantsOfDocuments(phone: Context) : ContextWrapper(phone) {
        val kept = mutableMapOf<Uri, Int>()

        /** Set to have Android refuse, with the address of the document in its message. */
        var refuses = false

        /** False once the screen that opened the picker is gone. The app can then pass on only what it has kept. */
        var hasTheScreen: () -> Boolean = { true }

        override fun grantUriPermission(toPackage: String, uri: Uri, modeFlags: Int) {
            if (refuses || !hasTheScreen() && uri !in kept) throw SecurityException("No permission to $uri")
            assertEquals(packageName, toPackage)
            kept[uri] = modeFlags
        }

        override fun revokeUriPermission(targetPackage: String, uri: Uri, modeFlags: Int) {
            if (refuses) throw SecurityException("No permission to $uri")
            assertEquals(packageName, targetPackage)
            assertEquals(READ or WRITE, modeFlags)
            kept.remove(uri)
        }
    }

    /** One activity of the app, with its ViewModel. */
    private inner class Screen {
        private val store = ViewModelStore()
        val model: BackupViewModel =
            ViewModelProvider.create(store, viewModelFactory { initializer { BackupViewModel(runner, {}, Dispatchers.Unconfined) } })[BackupViewModel::class]
        val step get() = model.state.value.step

        /** Android ends the activity for good, as for a tap on a reminder. */
        fun ends() = store.clear()
    }

    @Before
    fun anAppWithKeysAndAPlaceForDocuments() {
        PickerDocuments.folder = temporary.newFolder()
        Robolectric.setupContentProvider(PickerDocuments::class.java, PickerDocuments.AUTHORITY)
        keys = SoftwareKeysApp(temporary.newFolder(), WATER)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        app = FakeApp(temporary.newFolder())
        runner = runner()
    }

    @After
    fun theDocumentsOpenAgain() {
        PickerDocuments.onOpen = {}
    }

    private fun runner(ofBackups: AppBackup = CountsNotes, work: CoroutineContext = Dispatchers.Unconfined): BackupRunner {
        val file = if (ofBackups.files is BackupFiles.Stored) databaseFile("scans") else databaseFile()
        return BackupRunner(phone, keys.crypto, WATER, ofBackups, file, app, clock, { ZoneOffset.UTC }, work)
    }

    /** What the app would say if Android stopped it now and it started again: it has only its files then. */
    private fun saidAtTheNextStart(): BackupStep? = runner().running.run {
        start()
        step.value
    }

    /** Runs [then] whenever a document is opened in [mode]. */
    private fun whenOpened(mode: String, then: () -> Unit) {
        PickerDocuments.onOpen = { if (it == mode) then() }
    }

    /** The document holds a backup of records 1 and 2, and the app nothing. */
    private fun aBackupOfTwo() {
        app.add(record(1), record(2))
        Screen().model.apply {
            write(document)
            close()
        }
        app.records.clear()
    }

    private fun isAWholeBackup(): Boolean = Screen().run {
        model.look(document)
        (step is BackupStep.Question).also { model.close() }
    }

    // The screen ends.

    @Test
    fun aBackupGoesOnWhenItsScreenEndsAndTheNextScreenSaysHowItEnded() {
        app.add(record(1), record(2))
        val first = Screen()
        lateinit var second: Screen
        whenOpened("wt") {
            first.ends()
            second = Screen()
            assertEquals("the next screen shows the dialog at once", BackupStep.Writing(), second.step)
        }

        first.model.write(document)

        assertEquals(BackupStep.Written(count = 2), second.step)
        second.model.close()
        assertNull(second.step)
        assertTrue(isAWholeBackup())
    }

    /** The wipe, the move of the keys and the look come before the document is opened. In an app with files they take a while. */
    @Test
    fun aBackupGoesOnFromItsFirstMomentOn() {
        val looked = CompletableDeferred<Unit>()
        runner = runner(StoresFiles(look = { looked.await() }))
        val first = Screen()
        first.model.write(document)
        assertEquals(BackupStep.CheckingFiles(), first.step)

        first.ends()
        val second = Screen()
        assertEquals(BackupStep.CheckingFiles(), second.step)
        looked.complete(Unit)

        assertEquals(BackupStep.Written(count = 0), second.step)
        second.model.close()
        assertTrue(isAWholeBackup())
    }

    @Test
    fun aFailureIsSaidOnTheNextScreenToo() {
        val first = Screen()
        whenOpened("wt") {
            first.ends()
            throw FileNotFoundException("the storage app refuses")
        }

        first.model.write(document)

        assertEquals(BackupStep.NotWritten, Screen().step)
    }

    @Test
    fun aRestoreGoesOnFromTheLookToItsEndEachOnAnotherScreen() {
        aBackupOfTwo()
        val first = Screen()
        whenOpened("r") { first.ends() }
        first.model.look(document)

        val second = Screen()
        assertEquals("the question waits for an answer", 2L, (second.step as BackupStep.Question).count)
        assertEquals(0, app.restores)
        whenOpened("r") { second.ends() }
        second.model.restore()

        val third = Screen()
        assertEquals(BackupStep.Restored, third.step)
        assertEquals(listOf(TestIdSource.idNumber(1), TestIdSource.idNumber(2)), app.records.keys.toList())
        third.model.close()
        assertNull(third.step)
    }

    @Test
    fun filesThatDidNotMoveInAreSaidOnTheNextScreenToo() {
        aBackupOfTwo()
        app.failure = null
        runner = runner(StoresFiles())
        val first = Screen()
        first.model.look(document)
        whenOpened("r") {
            first.ends()
            app.failure = FilesNotMovedInException()
        }

        first.model.restore()

        assertEquals(BackupStep.RestoredFilesLeft, Screen().step)
    }

    // One at a time, on every screen of the app.

    @Test
    fun whileOneRunsAnotherScreenStartsNothingAndClosesNothing() {
        app.add(record(1))
        val other = PickerDocuments.uri("other.shkbackup")
        val first = Screen()
        val second = Screen()
        var taps = 0
        PickerDocuments.onOpen = {
            // A third would be one that began meanwhile, and its taps would begin the next: the test would never end.
            if (++taps <= 2) {
                val shows = second.step
                second.model.write(other)
                second.model.look(other)
                second.model.restore()
                second.model.close()
                assertEquals(shows, second.step)
                assertEquals(shows, first.step)
            }
        }

        first.model.write(document)

        assertEquals("the backup and its check, and nothing else", 2, taps)
        assertEquals(BackupStep.Written(count = 1), second.step)
        assertFalse(PickerDocuments.file("other.shkbackup").exists())
        second.model.close()
        assertNull("one dialog, closed on each screen", first.step)
    }

    /** What the user tapped in a notification opens after the dialog, never over it. */
    @Test
    fun whatWaitsForTheDialogGoesOnOnceTheUserHasClosedIt() {
        val looked = CompletableDeferred<Unit>()
        runner = runner(StoresFiles(look = { looked.await() }))
        runner.running.start()
        val screen = Screen()
        val wentOn = mutableListOf<BackupStep?>()
        fun waits() = CoroutineScope(Dispatchers.Unconfined).launch {
            screen.model.untilNoDialogShows()
            wentOn += screen.step
        }
        waits()
        assertEquals("with no dialog, at once", listOf<BackupStep?>(null), wentOn)

        screen.model.write(document)
        waits()
        looked.complete(Unit)
        assertEquals(BackupStep.Written(count = 0), screen.step)
        assertEquals("not while it works, and not before OK", 1, wentOn.size)
        screen.model.close()

        assertEquals(listOf<BackupStep?>(null, null), wentOn)
    }

    /** A tap on a notification can start the app. Its screen can then be faster than the start that reads what to say. */
    @Test
    fun whatWaitsForTheDialogAlsoWaitsForTheStartOfTheApp() {
        markFile.writeText("backup")
        val threads = LastFirst()
        runner = runner(work = threads)
        runner.start(CoroutineScope(threads))
        val screen = Screen()
        val wentOn = mutableListOf<BackupStep?>()
        CoroutineScope(Dispatchers.Unconfined).launch {
            screen.model.untilNoDialogShows()
            wentOn += screen.step
        }
        assertNull("the start has not read it yet", screen.step)
        assertEquals(emptyList<BackupStep?>(), wentOn)

        threads.runAll()
        assertEquals(BackupStep.NotFinished, screen.step)
        assertEquals("not before OK", emptyList<BackupStep?>(), wentOn)
        screen.model.close()

        assertEquals(listOf<BackupStep?>(null), wentOn)
    }

    /** What a screen opens is its own: two file pickers for one tap would be one too many. */
    @Test
    fun onlyTheScreenOfTheTapOpensTheFilePicker() {
        val first = Screen()
        val second = Screen()

        first.model.goOn(RecoveryKeyNeed.BACKUP)

        assertEquals(BackupOpen.NewDocument(runner.suggestedName()), first.model.state.value.open)
        assertNull(second.model.state.value.open)
    }

    // Android stops the app.

    @Test
    fun anAppThatStoppedWhileItMadeABackupSaysHowFarItCame() {
        app.add(record(1), record(2))
        app.filesLeftOut = 3
        val said = mutableListOf<Pair<String, BackupStep?>>()
        runner = runner(
            StoresFiles(
                wipe = {
                    said += "wipe" to saidAtTheNextStart()
                    true
                },
                look = { said += "look" to saidAtTheNextStart() },
            ),
        )
        PickerDocuments.onOpen = { said += it to saidAtTheNextStart() }
        val screen = Screen()

        screen.model.write(document)
        said += "ended" to saidAtTheNextStart()
        screen.model.close()
        said += "closed" to saidAtTheNextStart()

        assertEquals(
            listOf(
                "wipe" to BackupStep.NotFinished,
                "look" to BackupStep.NotFinished,
                "wt" to BackupStep.NotFinished,
                "r" to BackupStep.WrittenNotChecked(leftOut = 3),
                "ended" to BackupStep.Written(count = 2, leftOut = 3),
                "closed" to null,
            ),
            said,
        )
    }

    @Test
    fun anAppThatStoppedWhileItRestoredSaysSoAndOneThatOnlyLookedSaysNothing() {
        aBackupOfTwo()
        val said = mutableListOf<BackupStep?>()
        PickerDocuments.onOpen = { said += saidAtTheNextStart() }
        val screen = Screen()

        screen.model.look(document)
        said += saidAtTheNextStart()
        screen.model.restore()
        said += saidAtTheNextStart()
        screen.model.close()
        said += saidAtTheNextStart()

        assertEquals(listOf(null, null, BackupStep.RestoreNotFinished, BackupStep.Restored, null), said)
    }

    @Test
    fun aFailureThatNobodyReadIsSaidAtTheNextStart() {
        whenOpened("wt") { throw FileNotFoundException("the storage app refuses") }
        val screen = Screen()

        screen.model.write(document)

        assertEquals(BackupStep.NotWritten, screen.step)
        assertEquals(BackupStep.NotFinished, saidAtTheNextStart())
        screen.model.close()
        assertNull(saidAtTheNextStart())
    }

    /** It shows at every start until the user has read it, and then never again. */
    @Test
    fun whatTheStartSaysStaysUntilOkAndThenABackupCanBeMade() {
        markFile.writeText("backup")
        repeat(2) { assertEquals(BackupStep.NotFinished, saidAtTheNextStart()) }

        val screen = Screen()
        assertNull("nothing is read before the start", screen.step)
        runner.start(CoroutineScope(Dispatchers.Unconfined))
        assertEquals("also on a screen that is there already", BackupStep.NotFinished, screen.step)
        screen.model.write(document)
        assertEquals("the dialog is read first", BackupStep.NotFinished, screen.step)
        screen.model.close()
        assertNull(screen.step)
        assertNull(saidAtTheNextStart())

        screen.model.write(document)
        assertEquals(BackupStep.Written(count = 0), screen.step)
    }

    @Test
    fun aStartWithNothingToSayShowsNoDialogAndTakesNoneAway() {
        assertNull(saidAtTheNextStart())
        val screen = Screen()
        whenOpened("wt") {
            // The start read its files late, and the user was faster.
            runner.running.start()
            assertEquals(BackupStep.Writing(), screen.step)
        }

        screen.model.write(document)

        assertEquals(BackupStep.Written(count = 0), screen.step)
    }

    /** The last dialog shows while the work still has its last step to do. The mark does not wait for that: the app may be closed right after **OK**. */
    @Test
    fun okForgetsABackupThatEndedAtOnce() {
        var waiting: Runnable? = null
        var holds = true
        val inPlaceOnceLetGo = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = if (holds) waiting = block else block.run()
        }
        runner = runner(work = inPlaceOnceLetGo)
        app.add(record(1))
        val screen = Screen()
        var saidAfterOk: BackupStep? = BackupStep.NotWritten
        val watching = CoroutineScope(Dispatchers.Unconfined).launch {
            screen.model.state.first { it.step is BackupStep.Written }
            screen.model.close()
            saidAfterOk = saidAtTheNextStart()
        }

        screen.model.write(document)
        holds = false
        checkNotNull(waiting).run()

        assertTrue(watching.isCompleted)
        assertNull(saidAfterOk)
    }

    /** Closing with no dialog, as a second quick tap on OK does, must not take away what a slow start is about to say. */
    @Test
    fun closingNothingForgetsNothing() {
        markFile.writeText("backup")

        Screen().model.close()

        assertEquals(BackupStep.NotFinished, saidAtTheNextStart())
    }

    @Test
    fun aBackupRightAfterOkIsNotForgottenWithTheOneBefore() {
        val threads = LastFirst()
        runner = runner(work = threads)
        val screen = Screen()
        screen.model.write(document)
        threads.runAll()
        assertEquals(BackupStep.Written(count = 0), screen.step)
        var said: BackupStep? = null
        whenOpened("wt") {
            said = saidAtTheNextStart()
            assertTrue("the access of the new one stays too", document in phone.kept)
        }

        screen.model.close()
        screen.model.write(document)
        threads.runAll()

        assertEquals(BackupStep.Written(count = 0), screen.step)
        assertEquals(BackupStep.NotFinished, said)
        assertEquals("the OK of the first one took nothing of the second", BackupStep.Written(count = 0), saidAtTheNextStart())
    }

    // The access to the picked document.

    /** Opens a document only for a screen that is there, or once the app has passed the access on to itself, as Android does. */
    private fun androidAsksForAccess(isThere: () -> Boolean) {
        phone.hasTheScreen = isThere
        PickerDocuments.onOpen = { mode ->
            val needed = if (mode == "r") READ else READ or WRITE
            val kept = phone.kept[document] ?: 0
            if (!isThere() && kept and needed != needed) throw SecurityException("No permission to $document")
        }
    }

    @Test
    fun theDocumentOpensAgainForTheCheckAfterTheScreenHasEnded() {
        var isThere = true
        val screen = Screen()
        androidAsksForAccess { isThere }
        val opens = PickerDocuments.onOpen
        PickerDocuments.onOpen = { mode ->
            opens(mode)
            screen.ends()
            isThere = false
        }

        screen.model.write(document)

        assertEquals("checked, too", BackupStep.Written(count = 0), Screen().step)
        assertEquals("the access is given back", emptyMap<Uri, Int>(), phone.kept)
    }

    @Test
    fun theDocumentOpensForWritingAfterTheScreenHasEnded() {
        var isThere = true
        val looked = CompletableDeferred<Unit>()
        runner = runner(StoresFiles(look = { looked.await() }))
        val screen = Screen()
        androidAsksForAccess { isThere }
        screen.model.write(document)

        screen.ends()
        isThere = false
        looked.complete(Unit)

        assertEquals(BackupStep.Written(count = 0), Screen().step)
        assertEquals(emptyMap<Uri, Int>(), phone.kept)
    }

    /** The tap on a reminder can come before the work has its first turn on another thread. */
    @Test
    fun theAccessIsKeptBeforeTheWorkHasItsFirstTurn() {
        val threads = LastFirst()
        runner = runner(work = threads)
        var isThere = true
        val screen = Screen()
        androidAsksForAccess { isThere }
        screen.model.write(document)

        screen.ends()
        isThere = false
        threads.runAll()

        assertEquals(BackupStep.Written(count = 0), Screen().step)
        assertEquals(emptyMap<Uri, Int>(), phone.kept)
    }

    @Test
    fun cancelAtTheQuestionTakesNothingFromTheNextWorkOnTheSameDocument() {
        aBackupOfTwo()
        val threads = LastFirst()
        runner = runner(work = threads)
        var isThere = true
        val screen = Screen()
        androidAsksForAccess { isThere }
        screen.model.look(document)
        threads.runAll()

        screen.model.close()
        screen.model.write(document)
        screen.ends()
        isThere = false
        threads.runAll()

        assertEquals(BackupStep.Written(count = 0), Screen().step)
        assertEquals(emptyMap<Uri, Int>(), phone.kept)
    }

    /** With the last dialog the user can begin the next work, perhaps on the same document: its access must not go with this one's. */
    @Test
    fun theAccessIsGivenBackBeforeTheLastDialogShows() {
        val threads = LastFirst()
        runner = runner(work = threads)
        val screen = Screen()
        val keptAtTheEnd = mutableListOf<Set<Uri>>()
        val watching = CoroutineScope(Dispatchers.Unconfined).launch {
            runner.running.step.collect { if (it is BackupStep.Written) keptAtTheEnd += phone.kept.keys.toSet() }
        }

        screen.model.write(document)
        threads.runAll()
        watching.cancel()

        assertEquals(listOf(emptySet<Uri>()), keptAtTheEnd)
    }

    @Test
    fun theDocumentOpensAgainForTheRestoreAfterTheScreenOfTheLookHasEnded() {
        aBackupOfTwo()
        var isThere = true
        val screen = Screen()
        androidAsksForAccess { isThere }
        screen.model.look(document)
        assertEquals("only to read it, while the question shows", mapOf(document to READ), phone.kept)

        screen.ends()
        isThere = false
        val next = Screen()
        next.model.restore()

        assertEquals(BackupStep.Restored, next.step)
        assertEquals(emptyMap<Uri, Int>(), phone.kept)
    }

    @Test
    fun cancelAtTheQuestionAndAFileThatIsRefusedGiveTheAccessBack() {
        aBackupOfTwo()
        val screen = Screen()
        screen.model.look(document)
        assertEquals(setOf(document), phone.kept.keys)
        screen.model.close()
        assertEquals(emptyMap<Uri, Int>(), phone.kept)

        PickerDocuments.file("photo.jpg").writeText("no backup")
        screen.model.look(PickerDocuments.uri("photo.jpg"))

        assertEquals(BackupStep.Refused(BackupAnswer.NotABackup), screen.step)
        assertEquals(emptyMap<Uri, Int>(), phone.kept)
    }

    /** In an app with large files, **Stop** ends the dialog at once. The work ends later, and gives the access back then. */
    @Test
    fun aStoppedWorkGivesTheAccessBackButNeverThatOfTheNextOne() {
        aBackupOfTwo()
        val threads = LastFirst()
        runner = runner(StoresFiles(large = LargeFiles({ Long.MAX_VALUE }, keepFree = 0)), work = threads)
        val screen = Screen()
        screen.model.look(document)
        screen.model.stop()
        assertEquals(BackupStep.RestoreStopped, screen.step)
        screen.model.close()
        assertEquals("the work has not ended", setOf(document), phone.kept.keys)
        threads.runAll()
        assertEquals(emptyMap<Uri, Int>(), phone.kept)

        screen.model.look(document)
        screen.model.stop()
        screen.model.close()
        screen.model.look(document)
        whenOpened("r") { assertTrue("the second one has the same document", document in phone.kept) }
        threads.runAll()

        assertEquals(2L, (screen.step as BackupStep.Question).count)
        assertEquals("the question goes on with it", setOf(document), phone.kept.keys)
        screen.model.restore()
        screen.model.stop()
        threads.runAll()
        assertEquals(BackupStep.RestoreStopped, screen.step)
        assertEquals(0, app.restores)
        assertEquals(emptyMap<Uri, Int>(), phone.kept)
    }

    /** The next work keeps the access to its own document. That of the stopped one must go all the same, or it stays as long as the app. */
    @Test
    fun aStoppedWorkGivesTheAccessBackWhileTheNextOneHasAnotherDocument() {
        aBackupOfTwo()
        val other = PickerDocuments.uri("other.shkbackup")
        PickerDocuments.file("other.shkbackup").writeBytes(PickerDocuments.file("notes.shkbackup").readBytes())
        val threads = LastFirst()
        runner = runner(StoresFiles(large = LargeFiles({ Long.MAX_VALUE }, keepFree = 0)), work = threads)
        val screen = Screen()
        screen.model.look(document)
        screen.model.stop()
        screen.model.close()
        screen.model.look(other)
        assertEquals("the first one has not ended", setOf(document, other), phone.kept.keys)

        threads.runAll()

        assertEquals(2L, (screen.step as BackupStep.Question).count)
        assertEquals("the question goes on with it", setOf(other), phone.kept.keys)
        screen.model.close()
        threads.runAll()
        assertEquals(emptyMap<Uri, Int>(), phone.kept)
    }

    @Test
    fun anAccessThatAndroidDoesNotPassOnStopsNothingWhileTheScreenIsThere() {
        phone.refuses = true
        app.add(record(1))
        val screen = Screen()

        screen.model.write(document)

        assertEquals(BackupStep.Written(count = 1), screen.step)
    }

    private companion object {
        const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
        const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
