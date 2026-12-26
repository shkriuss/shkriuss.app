package app.shkriuss.core.testing

import android.app.Activity
import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.security.R as SecurityR
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse

/**
 * The check that an app whose database file is damaged or lost asks what
 * to do, and changes nothing before the answer
 * (docs/architecture/data.md, "A damaged file"). The `DamagedFileTest` of
 * each app with a database calls every function that fits the app.
 *
 * The test's app class makes the damage with the functions of
 * `DamagedFiles.kt`, at their own size, before it opens the file as the
 * app does. What the two answers do is in the tests of `core/data` and
 * `core/security`: here the start of the app that follows them would end
 * the test.
 *
 * [screen] is the app's screen, [databaseName] the name of its database
 * file, and [settings] the name of its destination Settings, which stands
 * for all that is the app's own. [fileFolder] is the folder of the app's
 * encrypted files in the no-backup files folder, or null for an app that
 * stores none. It has no default, so that no app with files forgets it.
 */
class DamagedFileCheck(
    private val compose: ComposeTestRule,
    private val screen: Class<out Activity>,
    private val databaseName: String,
    private val fileFolder: String?,
    @param:StringRes private val settings: Int,
) {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val database: File get() = app.getDatabasePath(databaseName)

    /**
     * The database file is damaged ([writeDamaged]). It stays byte for
     * byte. In an app that stores files, the test's app class also leaves
     * one of them, and that stays too: a sweep with an empty database
     * would delete it.
     */
    fun aDamagedFileStays(@StringRes title: Int, @StringRes body: Int, @StringRes startEmpty: Int) {
        asksAndTakesANo(title, body, startEmpty)
        assertArrayEquals("$databaseName changed", damagedBytes(), database.readBytes())
        if (fileFolder != null) assertOneFileIsLeft(fileFolder)
    }

    /**
     * The database file is gone, and one file that its records name is not
     * ([loseDatabase]). SQLite would start a new database, and the sweep
     * of this start would then delete the file. For an app that stores
     * files.
     */
    fun theFilesOfALostDatabaseStay(@StringRes title: Int, @StringRes body: Int, @StringRes startEmpty: Int) {
        val folder = checkNotNull(fileFolder) { "An app that stores no files has none to keep" }
        asksAndTakesANo(title, body, startEmpty)
        assertNoDatabase()
        assertOneFileIsLeft(folder)
    }

    /**
     * The database file is gone, and its write-ahead file is not
     * ([loseAllButChanges]). SQLite would start a new database, and delete
     * the write-ahead file.
     */
    fun theChangesOfALostDatabaseStay(@StringRes title: Int, @StringRes body: Int, @StringRes startEmpty: Int) {
        asksAndTakesANo(title, body, startEmpty)
        assertNoDatabase()
        assertArrayEquals("$databaseName-wal changed", damagedBytes(), File("${database.path}-wal").readBytes())
    }

    /**
     * The database file is gone, and so is all else of it
     * ([loseEverything]). Without a word, the app would start as on a new
     * phone.
     */
    fun aDatabaseOfWhichNothingIsLeftIsMissed(@StringRes title: Int, @StringRes body: Int, @StringRes startEmpty: Int) {
        asksAndTakesANo(title, body, startEmpty)
        assertNoDatabase()
    }

    /** Settings deletes a damaged file that was put aside, after a question. The app itself is fine. */
    fun settingsDeletesTheFileThatWasPutAside() {
        putDamagedAside(app, databaseName, PUT_ASIDE_AT)
        ActivityScenario.launch(screen).use {
            tapText(settings)
            tapText(SecurityR.string.sec_damaged_delete)
            compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
            tapText(SecurityR.string.sec_damaged_delete_confirm)
            compose.waitForGone(hasText(words(SecurityR.string.sec_damaged_section)))
        }
        assertEquals("files that are still put aside", emptyList<String>(), File(app.noBackupFilesDir, "shk-damaged").list().orEmpty().toList())
    }

    /**
     * Starts the app. The question shows with its [title] and [body], and
     * nothing of the app's own beside it. **Start empty** asks first, with
     * the words [startEmpty], and the user says no.
     */
    private fun asksAndTakesANo(@StringRes title: Int, @StringRes body: Int, @StringRes startEmpty: Int) {
        ActivityScenario.launch(screen).use {
            compose.waitForText(words(title))
            compose.onNode(hasText(words(body))).assertExists()
            compose.onNode(hasText(words(settings))).assertDoesNotExist()

            tapText(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(startEmpty))
            tapText(SecurityR.string.sec_cancel)
        }
    }

    /** Only a shown text counts, in every app: each of these buttons and rows shows its words. */
    private fun tapText(@StringRes id: Int) = compose.tap(hasText(words(id)))

    private fun assertNoDatabase() = assertFalse("$databaseName was made again", database.exists())

    private fun assertOneFileIsLeft(folder: String) =
        assertEquals("files in $folder", 1, File(app.noBackupFilesDir, folder).list()?.size)

    private companion object {
        /** 15 November 2026, 12:00 UTC. */
        const val PUT_ASIDE_AT = 1_794_744_000_000L
    }
}
