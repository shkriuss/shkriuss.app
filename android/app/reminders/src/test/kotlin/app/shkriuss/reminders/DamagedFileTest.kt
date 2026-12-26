package app.shkriuss.reminders

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import app.shkriuss.core.testing.DamagedFileCheck
import app.shkriuss.core.testing.UnlockedAppForTests
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.writeDamaged
import app.shkriuss.feature.reminders.R
import app.shkriuss.feature.reminders.RemindersServices
import app.shkriuss.feature.reminders.data.RemindersDatabase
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

    private val check by lazy {
        DamagedFileCheck(compose, RemindersActivity::class.java, RemindersDatabase.FILE_NAME, fileFolder = null, settings = R.string.reminders_settings)
    }

    /**
     * Nothing of the app's own shows, and neither the start nor a no to
     * "Start empty?" changes a byte of the file.
     */
    @Test
    @Config(application = DamagedRemindersApp::class)
    fun theAppStartsOnADamagedFileAndAsks() =
        check.aDamagedFileStays(R.string.reminders_damaged_title, R.string.reminders_damaged_body, R.string.reminders_damaged_start_empty)

    /**
     * `reminders.db` is gone, and its write-ahead file is not. SQLite would start a
     * new database, and delete the write-ahead file.
     */
    @Test
    @Config(application = RemindersAppWithOnlyChanges::class)
    fun theAppStartsWithOnlyTheLatestChangesAndAsks() =
        check.theChangesOfALostDatabaseStay(R.string.reminders_lost_title, R.string.reminders_lost_body, R.string.reminders_lost_start_empty)

    /** `reminders.db` is gone, and so is all else of it. Without a word, Reminders would start as on a new phone. */
    @Test
    @Config(application = RemindersAppWithNothingLeft::class)
    fun theAppStartsWithNothingLeftAndAsks() =
        check.aDatabaseOfWhichNothingIsLeftIsMissed(R.string.reminders_lost_title, R.string.reminders_lost_nothing_body, R.string.reminders_lost_nothing_start_empty)

    @Test
    @Config(application = UnlockedRemindersApp::class)
    fun settingsDeletesTheDamagedFileThatWasPutAside() = check.settingsDeletesTheFileThatWasPutAside()
}

/** Reminders' app class on a phone whose `reminders.db` is damaged: it opens the file as `RemindersApp` does. */
class DamagedRemindersApp : UnlockedAppForTests(RemindersServices.APP_NAME), RemindersTestApp {
    override val test: TestReminders by lazy {
        val file = RemindersDatabase.file(this)
        writeDamaged(file)
        TestReminders(this, database = RemindersDatabase.open(file), databaseFile = file)
    }
}

/** Reminders' app class on a phone that lost `reminders.db`, but not its write-ahead file: it opens the file as `RemindersApp` does. */
class RemindersAppWithOnlyChanges : UnlockedAppForTests(RemindersServices.APP_NAME), RemindersTestApp {
    override val test: TestReminders by lazy {
        loseAllButChanges(this, RemindersDatabase.FILE_NAME)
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
