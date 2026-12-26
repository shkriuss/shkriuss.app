package app.shkriuss.tasks

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.tasks.R
import app.shkriuss.feature.tasks.TasksServices
import app.shkriuss.feature.tasks.data.TasksDatabase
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

    private val check by lazy {
        DamagedFileCheck(compose, TasksActivity::class.java, TasksDatabase.FILE_NAME, fileFolder = null, settings = R.string.tasks_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file.
     */
    @Test
    @Config(application = DamagedTasksApp::class)
    fun theAppStartsOnADamagedFileAndAsks() =
        check.aDamagedFileStays(R.string.tasks_damaged_title, R.string.tasks_damaged_body, R.string.tasks_damaged_start_empty)

    /**
     * `tasks.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = TasksAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.tasks_lost_title, R.string.tasks_lost_body, R.string.tasks_lost_start_empty)

    /** `tasks.db` is gone, and so is all else of it. Without a word, Tasks would start as on a new phone. */
    @Test
    @Config(application = TasksAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.tasks_lost_title, R.string.tasks_lost_nothing_body, R.string.tasks_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedTasksApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()
}

/** Tasks' app class on a phone whose `tasks.db` is damaged: it opens the file as `TasksApp` does. */
class DamagedTasksApp : UnlockedAppForTests(TasksServices.APP_NAME), TasksTestApp {
    override val test: TestTasks by lazy {
        val file = TasksDatabase.file(this)
        writeDamaged(file)
        TestTasks(this, database = TasksDatabase.open(file), databaseFile = file)
    }
}

/** Tasks' app class on a phone that lost `tasks.db`, but not its write-ahead file: it opens the file as `TasksApp` does. */
class TasksAppWithOnlyChanges : UnlockedAppForTests(TasksServices.APP_NAME), TasksTestApp {
    override val test: TestTasks by lazy {
        loseAllButChanges(this, TasksDatabase.FILE_NAME)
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
