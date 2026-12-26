package app.shkriuss.reminders

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.RemindersServices
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Reminders on a phone whose `reminders.db` is damaged (docs/apps/water/spec.md, "A
 * damaged file"), and Settings with a file that was put aside. What the
 * two answers do is in the tests of `core/data` and `core/security`: here
 * the start of the app that follows them would end the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DamagedFileTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file.
     */
    @Test
    @Config(application = DamagedRemindersApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        ActivityScenario.launch(RemindersActivity::class.java).use {
            compose.waitForText(words(R.string.reminders_damaged_title))
            compose.onNodeWithText(words(R.string.reminders_damaged_body)).assertExists()
            compose.onNodeWithText(words(R.string.reminders_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.reminders_damaged_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertArrayEquals((context as DamagedRemindersApp).damaged, context.getDatabasePath(RemindersDatabase.FILE_NAME).readBytes())
    }

    /**
     * `reminders.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = RemindersAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() {
        ActivityScenario.launch(RemindersActivity::class.java).use {
            compose.waitForText(words(R.string.reminders_lost_title))
            compose.onNodeWithText(words(R.string.reminders_lost_body)).assertExists()
            compose.onNodeWithText(words(R.string.reminders_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.reminders_lost_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        val file = context.getDatabasePath(RemindersDatabase.FILE_NAME)
        assertFalse(file.exists())
        assertArrayEquals((context as RemindersAppWithOnlyChanges).left, File("${file.path}-wal").readBytes())
    }

    /** `reminders.db` is gone, and so is all else of it. Without a word, Reminders would start as on a new phone. */
    @Test
    @Config(application = RemindersAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() {
        ActivityScenario.launch(RemindersActivity::class.java).use {
            compose.waitForText(words(R.string.reminders_lost_title))
            compose.onNodeWithText(words(R.string.reminders_lost_nothing_body)).assertExists()
            compose.onNodeWithText(words(R.string.reminders_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.reminders_lost_nothing_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertFalse(context.getDatabasePath(RemindersDatabase.FILE_NAME).exists())
    }

    @Test
    @Config(application = UnlockedRemindersApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() {
        putDamagedAside(context, RemindersDatabase.FILE_NAME, THE_DAY_BEFORE)
        ActivityScenario.launch(RemindersActivity::class.java).use {
            compose.tap(R.string.reminders_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
            compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
            compose.tap(SecurityR.string.sec_damaged_delete_confirm)
            compose.waitForGone(hasText(words(SecurityR.string.sec_damaged_section)))
        }

        assertEquals(0, File(context.noBackupFilesDir, "shk-damaged").listFiles().orEmpty().size)
    }

    private companion object {
        /** 15 November 2026, 12:00 UTC. */
        const val THE_DAY_BEFORE = 1_794_744_000_000L
    }
}

/** Reminders' app class on a phone whose `reminders.db` is damaged: it opens the file as `RemindersApp` does. */
class DamagedRemindersApp : UnlockedAppForTests(RemindersServices.APP_NAME), RemindersTestApp {
    /** The bytes of the damaged file. */
    lateinit var damaged: ByteArray
        private set

    override val test: TestReminders by lazy {
        val file = RemindersDatabase.file(this)
        damaged = writeDamaged(file)
        TestReminders(this, database = RemindersDatabase.open(file), databaseFile = file)
    }
}

/** Reminders' app class on a phone that lost `reminders.db`, but not its write-ahead file: it opens the file as `RemindersApp` does. */
class RemindersAppWithOnlyChanges : UnlockedAppForTests(RemindersServices.APP_NAME), RemindersTestApp {
    /** The bytes of the write-ahead file. */
    lateinit var left: ByteArray
        private set

    override val test: TestReminders by lazy {
        left = loseAllButChanges(this, RemindersDatabase.FILE_NAME).readBytes()
        val file = RemindersDatabase.file(this)
        TestReminders(this, database = RemindersDatabase.open(file), databaseFile = file)
    }
}

/** Reminders' app class on a phone that lost `reminders.db` and all else of it, after an earlier start: it opens the file as `RemindersApp` does. */
class RemindersAppWithNothingLeft : UnlockedAppForTests(RemindersServices.APP_NAME), RemindersTestApp {
    override val test: TestReminders by lazy {
        loseEverything(this, RemindersDatabase.FILE_NAME)
        val file = RemindersDatabase.file(this)
        TestReminders(this, database = RemindersDatabase.open(file), databaseFile = file)
    }
}
