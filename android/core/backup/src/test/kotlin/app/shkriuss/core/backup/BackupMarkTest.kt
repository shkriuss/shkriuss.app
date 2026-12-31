package app.shkriuss.core.backup

import java.io.File
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [BackupMark]: what each moment of a backup and of a restore leaves for
 * the next start of the app, what the file holds, and a file that cannot be
 * written or holds something else.
 */
@RunWith(RobolectricTestRunner::class)
class BackupMarkTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var file: File
    private lateinit var mark: BackupMark

    @Before
    fun aFolder() {
        file = File(temporary.newFolder(), "mark")
        mark = BackupMark(file)
    }

    /** What the next start of the app reads: it knows nothing but the file. */
    private fun atTheNextStart(): BackupStep? = BackupMark(file).read()

    @Test
    fun atFirstThereIsNothingToSay() {
        assertNull(atTheNextStart())
        assertFalse("reading makes no file", file.exists())
    }

    @Test
    fun eachMomentOfTheWorkSaysWhatIsTrueThen() {
        val moments: List<Triple<BackupMark.() -> Unit, String, BackupStep>> = listOf(
            Triple({ backupBegins() }, "backup", BackupStep.NotFinished),
            Triple({ written(leftOut = 2) }, "not-checked 2", BackupStep.WrittenNotChecked(leftOut = 2)),
            Triple(
                { ended(BackupStep.Written(count = 1_250, files = 12, leftOut = 2)) },
                "written 1250 12 2",
                BackupStep.Written(count = 1_250, files = 12, leftOut = 2),
            ),
            Triple({ ended(BackupStep.WrittenNotChecked(leftOut = 3)) }, "not-checked 3", BackupStep.WrittenNotChecked(leftOut = 3)),
            Triple({ restoreBegins() }, "restore", BackupStep.RestoreNotFinished),
            Triple({ ended(BackupStep.Restored) }, "restored", BackupStep.Restored),
        )
        moments.forEach { (happens, line, step) ->
            mark.happens()

            assertEquals("the whole file: no name of the document and nothing of a record", line, file.readText())
            assertEquals(step, atTheNextStart())
        }
    }

    /** A file that the check refused is no backup, and a failure needs no words of its own: the backup has to be made again. */
    @Test
    fun aBackupThatFailedWasNotFinished() {
        listOf(BackupStep.NotWritten, BackupStep.NotWiped, BackupStep.NoKeys, BackupStep.FilesStillMoving, BackupStep.WrittenNotUsable).forEach {
            mark.backupBegins()
            if (it == BackupStep.WrittenNotUsable) mark.written(leftOut = 0)

            mark.ended(it)

            assertEquals("$it", BackupStep.NotFinished, atTheNextStart())
        }
    }

    @Test
    fun aRestoreThatFailedOrLeftFilesWasNotFinished() {
        val refused = BackupStep.Refused(BackupAnswer.Damaged)
        listOf(refused, BackupStep.NotRead, BackupStep.NoRoom, BackupStep.Unreadable, BackupStep.RestoredFilesLeft).forEach {
            mark.restoreBegins()

            mark.ended(it)

            assertEquals("$it", BackupStep.RestoreNotFinished, atTheNextStart())
        }
    }

    /** Nothing in the app has changed, and the question does not outlive the app: the file is picked anew. */
    @Test
    fun aRestoreThatAsksAgainLeavesNothing() {
        mark.restoreBegins()

        mark.ended(BackupStep.Question(LocalDateTime.MIN, 1, BackupSummary(1, 1, 1, 0, emptyMap())))

        assertNull(atTheNextStart())
    }

    @Test
    fun onceTheUserHasReadItThereIsNothingToSay() {
        mark.backupBegins()

        mark.remove()

        assertNull(atTheNextStart())
        assertEquals("no file is left", emptyList<String>(), file.parentFile?.list().orEmpty().toList())
    }

    @Test
    fun aFileThatHoldsSomethingElseSaysNothing() {
        val others =
            listOf("", " ", "Backup", "backup 1", "backup ", "restore 2", "written", "written 1 2", "written 1 2 x", "written 1 2 3 4", "not-checked", "later")
        others.forEach {
            file.writeText(it)

            assertNull("“$it”", atTheNextStart())
        }
    }

    /** The folder of the file cannot be made, as when the storage takes nothing any more. */
    @Test
    fun aMarkThatCannotBeWrittenStopsNothing() {
        val inNoFolder = BackupMark(File(temporary.newFile(), "mark"))

        inNoFolder.backupBegins()
        inNoFolder.ended(BackupStep.Restored)
        inNoFolder.remove()

        assertNull(inNoFolder.read())
    }

    /** What is already said stays true enough: a whole backup may be made once more, a missing one must not stay unsaid. */
    @Test
    fun aNewLineThatCannotBeWrittenLeavesTheOneBefore() {
        mark.backupBegins()
        assertTrue("stands in the way of the new file", File(file.path + ".new").mkdir())

        mark.ended(BackupStep.Written(count = 1))

        assertEquals(BackupStep.NotFinished, atTheNextStart())
    }
}
