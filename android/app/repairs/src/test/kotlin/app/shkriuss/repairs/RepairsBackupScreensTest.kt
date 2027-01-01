package app.shkriuss.repairs

import android.content.Intent
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.security.CreateRecoveryKeyActivity
import app.shkriuss.core.security.EnterRecoveryKeyActivity
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.security.SecurityActivity
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.R
import java.io.File
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The section Backup of Settings, a backup and a restore
 * (docs/apps/repairs/spec.md, "Backup contents", and Water's, "Backup and
 * restore screens" and "The recovery key when first needed"), with the real
 * activity on a phone, on Thursday 24 December 2026 at noon.
 *
 * Robolectric shows no file picker and no screen of core/security. The test
 * reads which screen Repairs opened, and closes it as the user would: with
 * the picked document, or with nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsBackupScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<RepairsActivity>

    @Before
    fun thePhone() {
        use24HourClock()
        allowNotifications()
        pickerDocuments()
    }

    @After
    fun closeTheScreen() {
        testApp.test.work.open()
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    private fun start(ready: String = words(R.string.repairs_no_things)) {
        scenario = ActivityScenario.launch(RepairsActivity::class.java)
        compose.waitForText(ready)
    }

    private fun openSettings(ready: String = words(R.string.repairs_no_things)) {
        start(ready)
        compose.openSettings()
    }

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The class of the screen of core/security that Repairs opened for a result. */
    private fun openedScreen(): String? = scenario.openedForResult()?.component?.className

    private fun things() = storedThings().map { it.name }

    // The section.

    @Test
    fun withARecoveryKeyTheTwoRowsStandWithoutANote() {
        openSettings()

        listOf(BackupR.string.backup_make_backup, BackupR.string.backup_restore_backup)
            .forEach { compose.onNode(hasText(words(it)) and hasClickAction()).assertExists() }
        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNotShown(words(BackupR.string.backup_note_unfinished))
    }

    @Test
    @Config(application = NewRepairsApp::class)
    fun withoutARecoveryKeyTheNoteSaysWhenItIsSetUp() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_no_key))).assertExists()
    }

    /** Else a row would say "Not set up" for a moment, in an app that has its recovery key. */
    @Test
    fun backupAndSecurityShowOnlyOnceTheKeysWereRead() {
        testApp.test.work.close()
        // The title of the list: the keys are not read yet.
        start(ready = words(R.string.repairs_things))
        compose.destination(R.string.repairs_settings)
        compose.waitForText(words(R.string.repairs_version))
        assertNotShown(words(BackupR.string.backup_section))
        assertNotShown(words(SecurityR.string.sec_settings_section))

        testApp.test.work.open()

        compose.waitForTheKeys()
        compose.onNode(hasContentDescription("Recovery key, Set up")).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_section))).assertExists()
    }

    // A backup.

    @Test
    fun aBackupGoesToTheFilePickerWithTheSuggestedNameAndSaysWhatItHolds() {
        val photos = List(3) { newPhoto() }
        seed {
            newEntry(newThing("Car"), photos = photos.take(2))
            newEntry(title = "Umbrella", photos = photos.drop(2))
            deleteEntry(newEntry(title = "Clean the filter"))
        }
        openSettings(ready = "Car")

        val picker = compose.makeABackup(scenario)

        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        compose.waitForText(words(BackupR.string.backup_written_title))
        compose.onNode(hasText("The backup is written and checked. It holds 2 entries and 3 photos.")).assertExists()
        assertTrue(TestDocuments.file(BACKUP_NAME).length() > 0)
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_written_title))
    }

    @Test
    fun aBackupSaysHowManyPhotosAreNotInIt() {
        val missing = newPhoto()
        val damaged = newPhoto(Color.RED)
        val unreadable = newPhoto(Color.BLUE)
        seed { newEntry(newThing("Car"), photos = listOf(missing, unreadable)) }
        streamOf(missing.id).delete()
        openSettings(ready = "Car")

        compose.makeABackup(scenario)
        compose.waitForText(
            "The backup is written and checked. It holds 1 entry and 1 photo. 1 photo is missing or damaged on this phone, or cannot be read, " +
                "and is not in this backup. Keep your older backups: they may still hold it.",
        )
        compose.tap(BackupR.string.backup_ok)

        seed { newEntry(title = "Umbrella", photos = listOf(damaged)) }
        damageTheStreamOf(damaged.id)
        compose.makeABackup(scenario)
        compose.waitForText(
            "The backup is written and checked. It holds 2 entries and 1 photo. 2 photos are missing or damaged on this phone, or cannot be read, " +
                "and are not in this backup. Keep your older backups: they may still hold them.",
        )
    }

    /** The photos are read only while Repairs is on the screen, and its gate open. */
    @Test
    fun thePhotosAreCheckedBeforeTheBackupIsWritten() {
        seed { newEntry(newThing("Car"), photos = listOf(newPhoto())) }
        openSettings(ready = "Car")
        // As if Repairs were away: the look waits before its first photo.
        testApp.repairs.onScreen(false)
        try {
            compose.makeABackup(scenario)
            compose.waitFor(
                hasContentDescription("Checking your photos") and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0%"),
            )
            assertFalse("nothing is written yet", TestDocuments.file(BACKUP_NAME).exists())
        } finally {
            testApp.repairs.onScreen(true)
        }

        compose.waitForText("The backup is written and checked. It holds 1 entry and 1 photo.")
    }

    /**
     * A tap closes every screen of Repairs and starts it anew (`RepairsApp`). A new backup is written over an older one
     * meanwhile. The entry of the tap waits for **OK**: over the dialog, its **Delete** would end the backup half way.
     */
    @Test
    fun aTapOnAReminderWhileABackupIsWrittenCutsNothingAndTheNewScreenSaysHowItEnded() {
        val id = seed { newEntry(newThing("Car"), next = NextOne(TODAY.plusDays(1), 9 * 60), photos = listOf(newPhoto())) }
        writeABackup()
        openSettings(ready = "Car")
        val answers = CountDownLatch(1)
        TestDocuments.onOpen = { mode -> if (mode == "wt") check(answers.await(60, TimeUnit.SECONDS)) { "The test never goes on" } }
        try {
            compose.makeABackup(scenario)
            compose.waitForText(words(BackupR.string.backup_writing))
            val device = NotifyTestDevice(ApplicationProvider.getApplicationContext())
            testApp.test.clock.nowMillis = device.waitingAlarms().single()
            device.fireTheAlarm()
            val tap = checkNotNull(checkNotNull(device.shown(id)) { "No reminder shows" }.tap)

            scenario.close()
            scenario = ActivityScenario.launch(tap)

            compose.waitForText(words(BackupR.string.backup_writing))
        } finally {
            answers.countDown()
        }
        compose.waitForText("The backup is written and checked. It holds 1 entry and 1 photo.")
        compose.waitForTheWork()
        val form = hasText(words(R.string.repairs_edit_entry)) and isHeading()
        compose.onAllNodes(form).assertCountEquals(0)
        compose.tap(BackupR.string.backup_ok)
        compose.waitFor(form)
        val file = TestDocuments.uri(BACKUP_NAME)
        assertTrue("a whole backup", runBlocking { testApp.repairs.backups.look(file) {} } is BackupStep.Question)
    }

    @Test
    fun aWipeThatTheStorageRefusesSaysThatNoBackupWasMade() {
        seed { deleteEntry(newEntry()) }
        openSettings()
        refuseWritesTo("entry")

        compose.makeABackup(scenario)

        compose.waitForText(words(BackupR.string.backup_not_written_title))
        compose.onNode(hasText("Repairs could not finish deleting some entries first. Try again.", substring = true)).assertExists()
        assertEquals("no file was written", 0L, TestDocuments.file(BACKUP_NAME).length())
    }

    /** A photo from before the recovery key whose key is damaged. The words name both kinds of photos that hold it up. */
    @Test
    @Config(application = NewRepairsApp::class)
    fun aPhotoThatCannotMoveToTheRecoveryKeyStopsTheBackupAndSaysWhatToDo() {
        val photo = newPhoto()
        seed { newEntry(newThing("Car"), photos = listOf(photo)) }
        damageTheKeyOf(photo.id)
        giveTheAppARecoveryKey()
        openSettings(ready = "Car")

        compose.makeABackup(scenario)

        compose.waitForText(words(BackupR.string.backup_no_keys_title))
        compose.onNode(
            hasText(
                "Repairs cannot move some photos to your recovery key yet. " +
                    "Remove the photos that are damaged or can no longer be opened, or open Recovery key in Settings.",
            ),
        ).assertExists()
    }

    @Test
    fun leavingTheFilePickerWritesNothingAndShowsNothing() {
        openSettings()

        compose.makeABackup(scenario, to = null)

        assertNotShown(words(BackupR.string.backup_writing))
        assertNotShown(words(BackupR.string.backup_written_title))
        assertEquals(0L, TestDocuments.file(BACKUP_NAME).length())
    }

    // A restore.

    @Test
    fun aRestoreAsksFirstAndThenTheListTheEntryItsPhotoAndItsReminderAreThere() {
        seed { newThing("Boiler") }
        val backup = writeABackupOfAnotherPhone {
            val car = repository.newThing("Car")
            repository.newEntry(car, next = NEXT_YEAR, photos = listOf(photo(Color.RED), photo()))
            repository.newEntry(title = "Umbrella")
        }
        openSettings(ready = "Boiler")

        compose.pickABackup(scenario, backup)

        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        val question = "Made on 24 December 2026, 12:00. It holds 2 entries and 2 photos. A restore cannot undo a deletion or an edit you made after the backup."
        compose.onNode(hasText(question)).assertExists()
        assertEquals("nothing is taken before the answer", listOf("Boiler"), things())
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        val nine = NEXT_YEAR.day.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals("it reminds", listOf(nine), NotifyTestDevice(ApplicationProvider.getApplicationContext()).waitingAlarms())
        compose.tap(BackupR.string.backup_ok)

        compose.destination(R.string.repairs_things)
        listOf("Boiler", "Car", words(R.string.repairs_other)).forEach { compose.waitFor(rowMatcher("$it, ")) }
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(photoOf(2, 2))
        compose.waitFor(hasContentDescription(photoName(2, 2)) and hasZoomActions)
    }

    /** The backup is of a later moment than what is here, and the thing was deleted by then. */
    @Test
    fun anOpenThingThatTheRestoreDeletesCloses() {
        val (car, entry) = seed { newThing("Car").let { it to newEntry(it) } }
        val earlier = document("earlier", TestDocuments.file(checkNotNull(writeABackup().lastPathSegment)).readBytes())
        testApp.test.clock.advanceBy(60_000)
        seed { deleteThing(car, setOf(entry)) }
        val later = writeABackup()
        sql("DELETE FROM entry", "DELETE FROM thing")
        runBlocking { testApp.repairs.backups.run { restore(earlier, look(earlier) {} as BackupStep.Question) {} } }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openSettings()

        compose.pickABackup(scenario, later)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.tap(BackupR.string.backup_ok)
        compose.destination(R.string.repairs_things)

        compose.waitForText(words(R.string.repairs_no_things))
        assertNotShown("Car")
    }

    @Test
    fun aRestoreThatLeftAPhotoOutSaysSoAndTheSameBackupBringsItLater() {
        val photo = newPhoto()
        seed { newEntry(newThing("Car"), photos = listOf(photo)) }
        val backup = writeABackup()
        val stream = streamOf(photo.id)
        check(stream.delete() && File(stream, "in the way").mkdirs())
        openSettings(ready = "Car")

        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)

        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(hasText("For every record, the newest edit stays. Some photos could not be moved in. Restore the same backup again to bring them.")).assertExists()
        compose.tap(BackupR.string.backup_ok)

        check(stream.deleteRecursively())
        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(hasText(words(BackupR.string.backup_restored_text))).assertExists()
        assertTrue("the photo is back", stream.isFile)
    }

    @Test
    fun cancelAtTheQuestionRestoresNothing() {
        val backup = writeABackupOfAnotherPhone { repository.newEntry(repository.newThing("Car")) }
        openSettings()

        compose.pickABackup(scenario, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.onNode(hasText("It holds 1 entry and 0 photos.", substring = true)).assertExists()
        compose.tap(BackupR.string.backup_cancel)

        assertNotShown(words(BackupR.string.backup_restore_question_title))
        assertEquals(emptyList<String>(), things())
    }

    @Test
    fun aBackupOfANewerVersionOfRepairsIsNamedAndNothingChanges() {
        val backup = writeABackupOf(OtherContent(dataVersion = 2))
        openSettings()

        compose.pickABackup(scenario, backup)

        compose.waitForText(words(BackupR.string.backup_refused_newer_title, "Repairs"))
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_refused_newer_title, "Repairs"))
    }

    // The recovery key when first needed.

    @Test
    @Config(application = NewRepairsApp::class)
    fun aBackupWithoutARecoveryKeyAsksForItAndGoesOnToTheFilePicker() {
        openSettings()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_backup_text))
        assertNull("nothing opens before the user chooses", scenario.openedForResult())
        compose.tap(words(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedScreen())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        compose.waitFor(hasContentDescription("Recovery key, Set up"))
        assertNotShown(words(BackupR.string.backup_note_no_key))
    }

    @Test
    @Config(application = NewRepairsApp::class)
    fun aRestoreWithoutARecoveryKeyAsksForItsWordsAndGoesOnToTheFilePicker() {
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_enter_title))
        compose.tap(words(SecurityR.string.sec_first_need_enter))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    }

    @Test
    @Config(application = StoppedSetupRepairsApp::class)
    fun afterASetupThatStoppedTheNoteSaysSoAndABackupOffersToFinishIt() {
        openSettings()
        compose.onNode(hasText(words(BackupR.string.backup_note_unfinished))).assertExists()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_finish_title))
        compose.tap(words(SecurityR.string.sec_first_need_open_security))

        assertEquals(SecurityActivity::class.java.name, openedScreen())
    }
}
