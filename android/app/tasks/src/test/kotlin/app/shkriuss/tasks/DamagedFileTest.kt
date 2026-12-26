package app.shkriuss.tasks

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
import app.shkriuss.feature.tasks.R
import app.shkriuss.feature.tasks.TasksServices
import app.shkriuss.feature.tasks.data.TasksDatabase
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
 * Tasks on a phone whose `tasks.db` is damaged (docs/apps/water/spec.md, "A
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
    @Config(application = DamagedTasksApp::class)
    fun theAppStartsOnADamagedFileAndAsks() {
        ActivityScenario.launch(TasksActivity::class.java).use {
            compose.waitForText(words(R.string.tasks_damaged_title))
            compose.onNodeWithText(words(R.string.tasks_damaged_body)).assertExists()
            compose.onNodeWithText(words(R.string.tasks_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.tasks_damaged_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertArrayEquals((context as DamagedTasksApp).damaged, context.getDatabasePath(TasksDatabase.FILE_NAME).readBytes())
    }

    /**
     * `tasks.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = TasksAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() {
        ActivityScenario.launch(TasksActivity::class.java).use {
            compose.waitForText(words(R.string.tasks_lost_title))
            compose.onNodeWithText(words(R.string.tasks_lost_body)).assertExists()
            compose.onNodeWithText(words(R.string.tasks_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.tasks_lost_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        val file = context.getDatabasePath(TasksDatabase.FILE_NAME)
        assertFalse(file.exists())
        assertArrayEquals((context as TasksAppWithOnlyChanges).left, File("${file.path}-wal").readBytes())
    }

    /** `tasks.db` is gone, and so is all else of it. Without a word, Tasks would start as on a new phone. */
    @Test
    @Config(application = TasksAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() {
        ActivityScenario.launch(TasksActivity::class.java).use {
            compose.waitForText(words(R.string.tasks_lost_title))
            compose.onNodeWithText(words(R.string.tasks_lost_nothing_body)).assertExists()
            compose.onNodeWithText(words(R.string.tasks_settings)).assertDoesNotExist()

            compose.tap(SecurityR.string.sec_damaged_start_empty)
            compose.waitForText(words(R.string.tasks_lost_nothing_start_empty))
            compose.tap(SecurityR.string.sec_cancel)
        }

        assertFalse(context.getDatabasePath(TasksDatabase.FILE_NAME).exists())
    }

    @Test
    @Config(application = UnlockedTasksApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() {
        putDamagedAside(context, TasksDatabase.FILE_NAME, THE_DAY_BEFORE)
        ActivityScenario.launch(TasksActivity::class.java).use {
            compose.tap(R.string.tasks_settings)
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

/** Tasks' app class on a phone whose `tasks.db` is damaged: it opens the file as `TasksApp` does. */
class DamagedTasksApp : UnlockedAppForTests(TasksServices.APP_NAME), TasksTestApp {
    /** The bytes of the damaged file. */
    lateinit var damaged: ByteArray
        private set

    override val test: TestTasks by lazy {
        val file = TasksDatabase.file(this)
        damaged = writeDamaged(file)
        TestTasks(this, database = TasksDatabase.open(file), databaseFile = file)
    }
}

/** Tasks' app class on a phone that lost `tasks.db`, but not its write-ahead file: it opens the file as `TasksApp` does. */
class TasksAppWithOnlyChanges : UnlockedAppForTests(TasksServices.APP_NAME), TasksTestApp {
    /** The bytes of the write-ahead file. */
    lateinit var left: ByteArray
        private set

    override val test: TestTasks by lazy {
        left = loseAllButChanges(this, TasksDatabase.FILE_NAME).readBytes()
        val file = TasksDatabase.file(this)
        TestTasks(this, database = TasksDatabase.open(file), databaseFile = file)
    }
}

/** Tasks' app class on a phone that lost `tasks.db` and all else of it, after an earlier start: it opens the file as `TasksApp` does. */
class TasksAppWithNothingLeft : UnlockedAppForTests(TasksServices.APP_NAME), TasksTestApp {
    override val test: TestTasks by lazy {
        loseEverything(this, TasksDatabase.FILE_NAME)
        val file = TasksDatabase.file(this)
        TestTasks(this, database = TasksDatabase.open(file), databaseFile = file)
    }
}
