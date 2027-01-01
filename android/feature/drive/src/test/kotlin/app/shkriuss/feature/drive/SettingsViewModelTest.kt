package app.shkriuss.feature.drive

import java.io.File
import java.util.concurrent.atomic.AtomicLong
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The section **Files** of Settings (docs/apps/drive/spec.md, "Settings"). */
@RunWith(RobolectricTestRunner::class)
class SettingsViewModelTest {
    private val models = TestModels()
    private val drive = models.drive

    @After
    fun close() = models.close()

    @Test
    fun itCountsTheFilesTheTrashAndTheFreeRoom() {
        drive.file("a.pdf", size = 7)
        models.toTrash(drive.file("b.pdf", size = 3))
        val free = AtomicLong(100)
        val settings = models.settings { free.get() }
        assertEquals(
            FilesSetting(Loading.DONE, DriveTotals(shown = FileTotals(1, 7), trash = FileTotals(1, 3)), free = 100),
            settings.files.await { it.loading == Loading.DONE },
        )
        free.set(90)
        stays { settings.files.value.free == 100L }
        settings.lookAgain()
        settings.files.await { it.free == 90L }
        free.set(80)
        drive.file("c.pdf", size = 1)
        settings.files.await { it.free == 80L && it.totals.shown == FileTotals(2, 8) }
    }

    /** The folder of the files is made with the first one, and Android answers 0 for what is not there. */
    @Test
    fun theFreeRoomIsKnownBeforeTheFirstFile() {
        val folder = File(context.noBackupFilesDir, "not/there")
        fun free(answer: (File) -> Long) = models.settings(folder, answer).files.await { it.loading == Loading.DONE }.free
        assertEquals(5L, free { if (it == folder.parentFile) 5 else 0 })
        assertEquals("Nothing is said of it then", null, free { 0 })
    }

    @Test
    fun totalsThatCannotBeReadAreReadAgain() {
        drive.file("a.pdf", size = 7)
        drive.database.sql("ALTER TABLE file RENAME TO file_away")
        val settings = models.settings { 1 }
        settings.files.await { it.loading == Loading.FAILED }
        drive.database.sql("ALTER TABLE file_away RENAME TO file")
        assertEquals(FileTotals(1, 7), settings.files.await { it.loading == Loading.DONE }.totals.shown)
    }
}
