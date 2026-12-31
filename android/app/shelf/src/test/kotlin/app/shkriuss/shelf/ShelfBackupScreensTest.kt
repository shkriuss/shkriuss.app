package app.shkriuss.shelf

import android.content.Intent
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.security.CreateRecoveryKeyActivity
import app.shkriuss.core.security.EnterRecoveryKeyActivity
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.security.SecurityActivity
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.shelf.R
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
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
 * (docs/apps/shelf/spec.md, "Backup contents", and Water's, "Backup and
 * restore screens" and "The recovery key when first needed"), with the real
 * activity on a phone, on Wednesday 16 December 2026 at 12:00.
 *
 * Robolectric shows no file picker and no screen of core/security. The test
 * reads which screen Shelf opened, and closes it as the user would: with
 * the picked document, or with nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedShelfApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfBackupScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<ShelfActivity>

    /** Holds a backup, so that its dialog stays. Let go at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun closeTheScreen() {
        held.countDown()
        testApp.test.work.open()
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    private fun start(ready: String = words(R.string.shelf_no_items_yet)) {
        use24HourClock()
        scenario = ActivityScenario.launch(ShelfActivity::class.java)
        compose.waitForText(ready)
    }

    private fun openSettings(ready: String = words(R.string.shelf_no_items_yet)) {
        start(ready)
        compose.openSettings()
    }

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The class of the screen of core/security that Shelf opened for a result. */
    private fun openedScreen(): String? = scenario.openedForResult()?.component?.className

    private fun names() = storedItems().map { it.name }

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
    @Config(application = NewShelfApp::class)
    fun withoutARecoveryKeyTheNoteSaysWhenItIsSetUp() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_no_key))).assertExists()
    }

    /** Else a row would say "Not set up" for a moment, in an app that has its recovery key. */
    @Test
    fun backupAndSecurityShowOnlyOnceTheKeysWereRead() {
        testApp.test.work.close()
        // The title of Items: its rows are read in the same place as the keys.
        start(ready = words(R.string.shelf_items))
        compose.destination(R.string.shelf_settings)
        compose.waitForText(words(R.string.shelf_version))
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
        val (first, second, third) = threePhotos()
        seed {
            newChair(photos = listOf(first, second))
            newItem("Drill", photos = listOf(third))
            deleteItem(newItem("Tent"))
        }
        openSettings(ready = "Folding chair")

        val picker = compose.makeABackup(scenario)

        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        compose.waitForText(words(BackupR.string.backup_written_title))
        // The place is in it too, and is not named.
        compose.onNode(hasText("The backup is written and checked. It holds 2 items and 3 photos.")).assertExists()
        assertTrue(TestDocuments.file(BACKUP_NAME).length() > 0)
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_written_title))
    }

    @Test
    fun aBackupSaysThatAPhotoIsNotInIt() {
        val (gone, here) = threePhotos()
        seed { newChair(photos = listOf(gone, here)) }
        removeTheStreamOf(gone.id)
        openSettings(ready = "Folding chair")

        compose.makeABackup(scenario)

        compose.waitForText(
            "The backup is written and checked. It holds 1 item and 1 photo. " +
                "1 photo is missing or damaged on this phone, or cannot be read, and is not in this backup. " +
                "Keep your older backups: they may still hold it.",
        )
    }

    /** One is not on the phone, and the stream of the other is damaged. Also when the file could not be read again. */
    @Test
    fun aBackupSaysOfSeveralPhotosThatTheyAreNotInItAlsoIfItCouldNotBeChecked() {
        val (gone, damaged, here) = threePhotos()
        seed { newChair(photos = listOf(gone, damaged, here)) }
        removeTheStreamOf(gone.id)
        damageTheStreamOf(damaged.id)
        openSettings(ready = "Folding chair")
        val leftOut = "2 photos are missing or damaged on this phone, or cannot be read, and are not in this backup. " +
            "Keep your older backups: they may still hold them."

        compose.makeABackup(scenario)
        compose.waitForText("The backup is written and checked. It holds 1 item and 1 photo. $leftOut")
        compose.tap(BackupR.string.backup_ok)

        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }
        compose.makeABackup(scenario)
        compose.waitForText(words(BackupR.string.backup_not_checked_title))
        compose.onNode(hasText(leftOut, substring = true)).assertExists()
    }

    /** The photos are read only while Shelf is on the screen, and its gate open. */
    @Test
    fun thePhotosAreCheckedBeforeTheBackupIsWritten() {
        seed { newChair(photos = listOf(newPhoto())) }
        openSettings(ready = "Folding chair")
        val services = testApp.test.services
        TestDocuments.onOpen = { mode -> if (mode == "wt") held.await() }
        // As if Shelf were away: the look waits before its first photo.
        services.onScreen(false)
        try {
            compose.makeABackup(scenario)
            compose.waitFor(
                hasContentDescription(words(R.string.shelf_backup_checking_photos)) and
                    SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0%"),
            )
            assertFalse("nothing is written yet", TestDocuments.file(BACKUP_NAME).exists())
        } finally {
            services.onScreen(true)
        }

        compose.waitForText(words(BackupR.string.backup_writing))
        assertNotShown(words(R.string.shelf_backup_checking_photos))
        held.countDown()
        compose.waitForText("The backup is written and checked. It holds 1 item and 1 photo.")
    }

    @Test
    fun aWipeThatTheStorageRefusesSaysThatNoBackupWasMade() {
        seed { deleteItem(newItem("Tent")) }
        openSettings()
        refuseWritesTo("item")

        compose.makeABackup(scenario)

        compose.waitForText(words(BackupR.string.backup_not_written_title))
        compose.onNode(hasText("Shelf could not finish deleting some items first. Try again.", substring = true)).assertExists()
        assertEquals("no file was written", 0L, TestDocuments.file(BACKUP_NAME).length())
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
    fun aRestoreAsksFirstAndThenShelfShowsTheItemsWithTheirPlaceAndPhotos() {
        val (first, second) = threePhotos()
        val backup = writeABackupOfAnotherPhone {
            newChair(photos = listOf(first, second))
            newItem("Drill")
        }
        seed { newItem("Tent") }
        openSettings(ready = "Tent")

        compose.pickABackup(scenario, backup)

        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        // The date is in the phone's format; the phone of the test is set to American English.
        val question = "Made on December 16, 2026, 12:00. It holds 2 items and 2 photos. " +
            "A restore cannot undo a deletion or an edit you made after the backup."
        compose.onNode(hasText(question)).assertExists()
        assertEquals("nothing is taken before the answer", listOf("Tent"), names())
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(hasText(words(BackupR.string.backup_restored_text))).assertExists()
        compose.tap(BackupR.string.backup_ok)

        // Settings and Items show them at once.
        compose.waitForText("2 photos, ", substring = true)
        compose.destination(R.string.shelf_items)
        listOf("Drill", "Folding chair, ", "Tent").forEach { compose.waitFor(rowMatcher(it)) }
        compose.openItem("Folding chair, ")
        compose.waitFor(readsAs("Photo 2 of 2"))
        compose.swipeTheSheetDown()
        compose.openPlace("Storage room")
        compose.waitFor(rowMatcher("Folding chair, "))
    }

    @Test
    fun cancelAtTheQuestionRestoresNothing() {
        val backup = writeABackupOfAnotherPhone { newItem("Drill") }
        openSettings()

        compose.pickABackup(scenario, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.onNode(hasText("It holds 1 item and 0 photos.", substring = true)).assertExists()
        compose.tap(BackupR.string.backup_cancel)

        assertNotShown(words(BackupR.string.backup_restore_question_title))
        assertEquals(emptyList<String>(), names())
    }

    /** A folder stands where the stream of the photo goes, so the photo cannot move in. */
    @Test
    fun aRestoreThatLeftAPhotoOutSaysSoAndTheSameBackupBringsItLater() {
        val photo = newPhoto()
        val backup = writeABackupOfAnotherPhone { newChair(photos = listOf(photo)) }
        val stream = testApp.test.services.repository.files.store.stream(photo.id)
        assertTrue(File(stream, "in the way").mkdirs())
        openSettings()

        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)

        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(
            hasText("For every record, the newest edit stays. Some photos could not be moved in. Restore the same backup again to bring them."),
        ).assertExists()
        compose.tap(BackupR.string.backup_ok)
        assertEquals(listOf("Folding chair"), names())

        assertTrue(stream.deleteRecursively())
        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(hasText(words(BackupR.string.backup_restored_text))).assertExists()
        assertTrue("the photo is there", stream.isFile)
    }

    @Test
    fun aBackupOfANewerVersionOfShelfIsNamedAndNothingChanges() {
        val backup = writeABackupOf(OtherContent(dataVersion = 2))
        openSettings()

        compose.pickABackup(scenario, backup)

        compose.waitForText(words(BackupR.string.backup_refused_newer_title, "Shelf"))
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_refused_newer_title, "Shelf"))
    }

    // The recovery key when first needed.

    /** The photo was made before the recovery key: its key moves to it first, and then a backup can be made. */
    @Test
    @Config(application = NewShelfApp::class)
    fun aBackupWithoutARecoveryKeyAsksForItAndGoesOnToTheFilePicker() {
        seed { newChair(photos = listOf(newPhoto())) }
        openSettings(ready = "Folding chair")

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
        compose.theOpenedScreenCloses(scenario, picked = TestDocuments.uri(BACKUP_NAME))
        compose.waitForText("The backup is written and checked. It holds 1 item and 1 photo.")
    }

    @Test
    @Config(application = NewShelfApp::class)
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
    @Config(application = StoppedSetupShelfApp::class)
    fun afterASetupThatStoppedTheNoteSaysSoAndABackupOffersToFinishIt() {
        openSettings()
        compose.onNode(hasText(words(BackupR.string.backup_note_unfinished))).assertExists()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_finish_title))
        compose.tap(words(SecurityR.string.sec_first_need_open_security))

        assertEquals(SecurityActivity::class.java.name, openedScreen())
    }

    /** The words of the dialog name what helps: such a photo can be removed. */
    @Test
    @Config(application = NewShelfApp::class)
    fun aPhotoWhoseKeyCannotMoveToTheRecoveryKeyStopsTheBackup() {
        val photo = newPhoto()
        seed { newChair(photos = listOf(photo)) }
        damageTheKeyOf(photo.id)
        giveTheAppARecoveryKey()
        openSettings(ready = "Folding chair")

        compose.makeABackup(scenario)

        compose.waitForText(
            "Shelf cannot move some photos to your recovery key yet. Remove the photos that are damaged or can no longer be opened, " +
                "or open Recovery key in Settings.",
        )
        assertEquals(0L, TestDocuments.file(BACKUP_NAME).length())
    }

    private fun threePhotos() = listOf(newPhoto(), newPhoto(Color.RED), newPhoto(Color.BLUE))
}
