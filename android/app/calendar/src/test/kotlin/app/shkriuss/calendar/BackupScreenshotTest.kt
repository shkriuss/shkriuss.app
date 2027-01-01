package app.shkriuss.calendar

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.keysOfOtherWords
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.calendar.R
import app.shkriuss.feature.calendar.CalendarServices
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every dialog of a backup and a restore of Calendar, over
 * Settings, in the four standard configurations, as [CalendarScreenshotTest]
 * has the rest of Calendar. `core/backup` draws them, with the name and the
 * counts of Calendar.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedCalendarApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private lateinit var scenario: ActivityScenario<CalendarActivity>

    /** Holds the storage, so that a progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Calendar with two events, or with none, and opens Settings. */
    private fun openSettings(withEvents: Boolean = false) {
        if (withEvents) seedTwoEvents()
        use24HourClock()
        scenario = ActivityScenario.launch(CalendarActivity::class.java)
        compose.waitForText(if (withEvents) "Dentist" else words(R.string.calendar_nothing_on_this_day))
        compose.openSettings()
    }

    private fun seedTwoEvents() = seed {
        newEvent("Dentist", timed(TODAY, "14:00", "15:00"))
        newEvent("Standup", STANDUP)
    }

    /** The storage does not answer the read with that number, counted from 1. At the end of the test it fails, and nothing changes. */
    private fun holdRead(number: Int) {
        val reads = AtomicInteger()
        TestDocuments.onOpen = { mode ->
            if (mode == "r" && reads.incrementAndGet() == number) {
                held.await()
                throw FileNotFoundException("the test has ended")
            }
        }
    }

    /** Captures every window: the dialog over the screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureOnce(shows: String, name: String) {
        compose.waitForText(shows)
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    @Test
    @Config(application = NewCalendarApp::class)
    fun theRecoveryKeyFirstNeededForABackup() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        captureOnce(words(SecurityR.string.sec_first_need_set_up_title), "FirstNeedBackup")
    }

    // A backup.

    @Test
    fun writing() {
        TestDocuments.onOpen = { held.await() }
        openSettings()
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_writing), "BackupWriting")
    }

    @Test
    fun written() {
        openSettings(withEvents = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_written_title), "BackupWritten")
    }

    /** The storage refuses the wipe that comes first. */
    @Test
    fun notWiped() {
        seed { deleteEvent(newEvent("Dentist", allDay(TODAY))) }
        openSettings()
        refuseWritesTo("event")
        compose.makeABackup(scenario)
        captureOnce(words(R.string.calendar_backup_not_wiped_text), "BackupNotWiped")
    }

    @Test
    fun notWritten() {
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }
        openSettings(withEvents = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_written_text), "BackupNotWritten")
    }

    @Test
    fun writtenAndNotReadAgain() {
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }
        openSettings(withEvents = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_checked_title), "BackupNotChecked")
    }

    @Test
    fun writtenAndNotUsable() {
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode -> if (mode == "r") cutTheBackupShort() }
        openSettings(withEvents = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_usable_title), "BackupNotUsable")
    }

    private fun cutTheBackupShort() {
        val file = TestDocuments.file(BACKUP_NAME)
        file.writeBytes(file.readBytes().dropLast(10).toByteArray())
    }

    // A restore.

    @Test
    fun checking() {
        openSettings(withEvents = true)
        val backup = writeABackup()
        holdRead(1)
        compose.pickABackup(scenario, backup)
        captureOnce(words(BackupR.string.backup_checking), "BackupChecking")
    }

    @Test
    fun theQuestion() {
        openSettings(withEvents = true)
        compose.pickABackup(scenario, writeABackup())
        captureOnce(words(BackupR.string.backup_restore_question_title), "RestoreQuestion")
    }

    @Test
    fun restoring() {
        openSettings(withEvents = true)
        val backup = writeABackup()
        // The first read is the check before the question.
        holdRead(2)
        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restoring), "BackupRestoring")
    }

    @Test
    fun restored() {
        openSettings(withEvents = true)
        compose.pickABackup(scenario, writeABackup())
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restored_title), "BackupRestored")
    }

    @Test
    fun noRoom() {
        openSettings(withEvents = true)
        compose.pickABackup(scenario, writeABackup())
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        // The folder for the restore cannot be made: a file stands in its place.
        File(RuntimeEnvironment.getApplication().noBackupFilesDir, "shk-restore").apply {
            deleteRecursively()
            writeText("in the way")
        }
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_no_room_title), "RestoreNoRoom")
    }

    // A file that Calendar does not take.

    @Test
    fun notABackup() {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openSettings()
        compose.pickABackup(scenario, TestDocuments.uri("photo.jpg"))
        captureOnce(words(BackupR.string.backup_refused_not_a_backup_title), "RestoreNotABackup")
    }

    @Test
    fun ofANewerVersion() {
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 2)))
        captureOnce(words(BackupR.string.backup_refused_newer_title, "Calendar"), "RestoreNewerVersion")
    }

    @Test
    fun ofAnotherApp() {
        val water = AppName.of("water")
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 1), keysOfOtherWords(water), water))
        captureOnce(words(BackupR.string.backup_refused_other_app_title), "RestoreOtherApp")
    }

    /** The longest words of a restore. The short name of the key comes from fixed words, so it is the same in every run. */
    @Test
    fun ofOtherWords() {
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 1), keysOfOtherWords(CalendarServices.APP_NAME)))
        captureOnce(words(BackupR.string.backup_refused_other_key_title), "RestoreOtherKey")
    }

    @Test
    fun damaged() {
        openSettings(withEvents = true)
        val backup = writeABackup()
        cutTheBackupShort()
        compose.pickABackup(scenario, backup)
        captureOnce(words(BackupR.string.backup_refused_damaged_title), "RestoreDamaged")
    }

    @Test
    fun notRead() {
        TestDocuments.onOpen = { throw FileNotFoundException("the storage app refuses") }
        openSettings()
        compose.pickABackup(scenario, TestDocuments.uri(BACKUP_NAME))
        captureOnce(words(BackupR.string.backup_not_read_title), "RestoreNotRead")
    }

    @Test
    fun unreadable() {
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 1, listOf(otherRecord("note")))))
        captureOnce(words(BackupR.string.backup_unreadable_title, "Calendar"), "RestoreUnreadable")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
