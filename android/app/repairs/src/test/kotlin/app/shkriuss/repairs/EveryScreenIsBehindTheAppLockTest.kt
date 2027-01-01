package app.shkriuss.repairs

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.money.R as MoneyR
import app.shkriuss.core.security.LOCK_SCREEN_TEST_TAG
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.data.RepairsDatabase
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBiometricPrompt

/**
 * Every screen of Repairs is behind the app lock
 * (docs/architecture/security-screens.md, "Every screen is behind the
 * gate"), and so is every sheet, dialog and menu.
 *
 * - With the app locked from the start, every activity of the merged
 *   manifest except those of core/security shows the lock screen and
 *   nothing of its own.
 * - With the app open, each test opens one sheet, dialog, menu or screen,
 *   turns the screen off so that the app locks, and fails unless only the
 *   lock screen shows, in every window.
 * - A tap on a reminder opens its form only after the unlock.
 *
 * One dialog is not here: the one for the moment the recovery key is first
 * needed. The app lock needs the recovery key, so that dialog never shows
 * while the lock is on. core/security checks it, drawn inside a gate
 * (`FirstNeedBehindTheAppLockTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = AppLockOnRepairsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** Holds a copy or a backup that is being written, so that its progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    /** The screen of the test that runs now, for the result of a file picker. */
    private var shown: ActivityScenario<RepairsActivity>? = null

    @Before
    fun thePhone() {
        pickerDocuments()
        use24HourClock()
        allowNotifications()
    }

    @After
    fun letTheWorkEnd() {
        held.countDown()
        TestDocuments.onOpen = {}
        shown?.close()
    }

    @Test
    @Config(application = LockedRepairsApp::class)
    fun everyScreenShowsTheLockScreenAndNothingOfItsOwn() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        // The merged manifest was read: the launcher screen is among the screens checked.
        assertTrue(checked.toString(), RepairsActivity::class.java.name in checked)
    }

    // Screens in place of another.

    @Test
    fun theOpenThingGoes() = openThenLock(inAWindowOfItsOwn = false) { openTheCar() }

    @Test
    fun nextGoes() = openThenLock(inAWindowOfItsOwn = false) {
        compose.destination(R.string.repairs_next)
        compose.waitFor(rowMatcher("Oil change, "))
    }

    @Test
    fun thePhotoViewGoes() = openThenLock(inAWindowOfItsOwn = false) { openThePhotoView() }

    // Dialogs and menus of a thing.

    @Test
    fun theDialogNewThingGoes() = openThenLock {
        compose.tap(R.string.repairs_new_thing)
        compose.waitFor(field(R.string.repairs_name))
    }

    @Test
    fun theMenuOfAThingGoes() = openThenLock {
        openTheCar()
        compose.openMenu()
        compose.waitForText(words(R.string.repairs_delete_thing))
    }

    @Test
    fun theDialogRenameThingGoes() = openThenLock {
        openTheCar()
        compose.openMenu()
        compose.tap(R.string.repairs_rename)
        compose.waitFor(field(R.string.repairs_name))
    }

    @Test
    fun theQuestionOfDeleteThingGoes() = openThenLock {
        openTheCar()
        compose.openMenu()
        compose.tap(R.string.repairs_delete_thing)
        compose.waitForText("Delete the thing Car?")
    }

    // The form.

    @Test
    fun theFormOfANewEntryGoes() = openThenLock {
        openTheCar()
        compose.openNewEntry()
    }

    @Test
    fun theFormOfAnEntryGoes() = openThenLock { openTheForm() }

    @Test
    fun theDialogThingOfTheFormGoes() = openThenLock {
        openTheForm()
        openRow(R.string.repairs_thing)
    }

    @Test
    fun theDatePickerOfTheFormGoes() = openThenLock {
        openTheForm()
        openRow(R.string.repairs_date)
    }

    @Test
    fun theDatePickerOfTheNextOneGoes() = openThenLock {
        openTheForm()
        openRow(R.string.repairs_next_day_spoken)
    }

    @Test
    fun theTimePickerOfTheNextOneGoes() = openThenLock {
        openTheForm()
        openRow(R.string.repairs_next_time_spoken)
    }

    @Test
    fun theCurrencyDialogGoes() = openThenLock {
        openTheForm()
        compose.tap(rowMatcher("${words(R.string.repairs_currency)}, "))
        compose.waitFor(hasText(words(MoneyR.string.money_search_currencies), substring = true))
    }

    @Test
    fun theQuestionBeforeAChangedFormClosesGoes() = openThenLock {
        openTheForm()
        compose.type(R.string.repairs_what_was_done, "Oil and filter")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.repairs_discard_question))
    }

    // Photos.

    @Test
    fun theMenuOfThePhotoViewGoes() = openThenLock {
        openThePhotoView()
        compose.openMenu()
        compose.waitForText(words(R.string.repairs_save_copy))
    }

    @Test
    fun theProgressDialogOfSaveACopyGoes() {
        // The storage does not answer, so "Saving a copy" stays on the screen.
        TestDocuments.onOpen = { held.await() }
        openThenLock {
            openThePhotoView()
            compose.openMenu()
            compose.tap(R.string.repairs_save_copy)
            val scenario = checkNotNull(shown)
            compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
            compose.theOpenedScreenCloses(scenario, document("copy.jpg"))
            compose.waitForText(words(R.string.repairs_saving_copy))
        }
    }

    // The question for notifications, and a damaged file.

    @Test
    fun theQuestionForNotificationsGoes() {
        allowNotifications(false)
        openThenLock {
            compose.tap(R.string.repairs_allow)
            compose.waitForText(words(R.string.repairs_question_text))
        }
    }

    @Test
    fun theQuestionAboutADamagedFileGoes() = openThenLock {
        findDamaged(testApp.repairs.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
    }

    @Test
    fun theQuestionOfDeletingADamagedFileGoes() {
        putDamagedAside(app, RepairsDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.destination(R.string.repairs_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
        }
    }

    // A backup and a restore.

    /** The photos are checked only while Repairs is on the screen: as if it were away, the look waits before its first one. */
    @Test
    fun theProgressDialogOfTheLookThroughThePhotosGoes() = openThenLock {
        compose.openSettings()
        testApp.repairs.onScreen(false)
        compose.makeABackup(checkNotNull(shown))
        compose.waitFor(hasContentDescription(words(R.string.repairs_backup_checking_photos)))
    }

    @Test
    fun theProgressDialogOfABackupGoes() {
        // The storage does not answer, so "Writing the backup" stays on the screen.
        TestDocuments.onOpen = { held.await() }
        openThenLock {
            compose.openSettings()
            compose.makeABackup(checkNotNull(shown))
            compose.waitForText(words(BackupR.string.backup_writing))
        }
    }

    @Test
    fun theDialogBackupWrittenGoes() = openThenLock {
        compose.openSettings()
        compose.makeABackup(checkNotNull(shown))
        compose.waitForText(words(BackupR.string.backup_written_title))
    }

    @Test
    fun theQuestionBeforeARestoreGoes() = openThenLock { openTheQuestionBeforeARestore() }

    @Test
    fun theDialogBackupRestoredGoes() = openThenLock {
        openTheQuestionBeforeARestore()
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
    }

    @Test
    fun theAnswerForAFileThatRepairsDoesNotTakeGoes() = openThenLock {
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), document("photo.jpg", ByteArray(100)))
        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
    }

    // Licences.

    @Test
    fun licencesGoes() = openThenLock(inAWindowOfItsOwn = false) { compose.openLicences() }

    @Test
    fun anOpenNoticeOfLicencesGoes() = openThenLock(inAWindowOfItsOwn = false) {
        compose.openLicences()
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
    }

    // A tap on a reminder.

    @Test
    fun aTapWhileLockedOpensTheFormAfterTheUnlockAndNothingBefore() {
        val id = seed { newEntry(newThing("Car"), next = NEXT_YEAR) }
        lockTheApp()
        // The user turned the screen on again to tap the notification.
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        shown = ActivityScenario.launch(Intent(app, RepairsActivity::class.java).setIdentifier(id))
        AppLockCheck.checkLockedNow(compose, RepairsActivity::class.java.name)

        unlock()

        compose.waitFor(heading(R.string.repairs_edit_entry))
        compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change"))
        compose.onNode(hasText("Car") and isHeading()).assertExists()
    }

    /** The backup belongs to the app, not to the screen that began it: its dialog waits for the unlock on the next one too. */
    @Test
    fun aBackupThatOutlivesItsScreenShowsNothingBeforeTheUnlock() {
        TestDocuments.onOpen = { mode -> if (mode == "wt") held.await() }
        openThenLock {
            compose.openSettings()
            compose.makeABackup(checkNotNull(shown))
            compose.waitForText(words(BackupR.string.backup_writing))
        }
        checkNotNull(shown).close()
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        shown = ActivityScenario.launch(RepairsActivity::class.java)
        AppLockCheck.checkLockedNow(compose, RepairsActivity::class.java.name)

        held.countDown()
        compose.waitUntil(WAIT_MILLIS) { TestDocuments.file(BACKUP_NAME).length() > 0 }
        compose.waitForTheWork()
        AppLockCheck.checkLockedNow(compose, RepairsActivity::class.java.name)

        unlock()
        compose.waitForText(words(BackupR.string.backup_written_title))
    }

    private fun openTheCar() = compose.openThing("Car")

    /** Picks a backup that another phone wrote. */
    private fun openTheQuestionBeforeARestore() {
        val backup = writeABackupOfAnotherPhone { repository.newEntry(repository.newThing("Boiler"), photos = listOf(photo())) }
        compose.openSettings()
        compose.pickABackup(checkNotNull(shown), backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
    }

    /** Opens the form of the oil change of the car, once its fields show. */
    private fun openTheForm() {
        openTheCar()
        compose.openEntry("Oil change")
        compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change"))
    }

    /** Taps the row of the form that TalkBack reads with the words of string [name] first, and waits for its dialog. */
    private fun openRow(name: Int) {
        val before = compose.onAllNodes(isDialog()).fetchSemanticsNodes().size
        compose.tap(rowMatcher("${words(name)}, "))
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(isDialog()).fetchSemanticsNodes().size > before }
    }

    /** Opens the form of the oil change, then its first photo. */
    private fun openThePhotoView() {
        openTheForm()
        compose.tap(photoOf(1, 1))
        compose.waitFor(hasText(photoName(1, 1)) and isHeading())
        compose.waitFor(hasContentDescription(photoName(1, 1)) and hasZoomActions)
    }

    /** The user answers the system prompt of the lock screen. */
    private fun unlock() {
        compose.waitUntil(WAIT_MILLIS) { ShadowBiometricPrompt.getCurrentPrompt() != null }
        compose.runOnIdle { ShadowBiometricPrompt.authenticateCurrentSessionSuccessfully() }
        compose.waitForGone(hasTestTag(LOCK_SCREEN_TEST_TAG))
    }

    /** The screen turns off, so the app locks. */
    private fun lockTheApp() {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * Starts Repairs with the app open and one thing, Car, with an oil
     * change, a photo and a next one. It does [open], checks that something
     * opened in a window of its own, locks the app, and checks that only
     * the lock screen shows. [inAWindowOfItsOwn] is false for a screen that
     * shows in place of another.
     */
    private fun openThenLock(inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        seed { newEntry(newThing("Car"), next = NEXT_YEAR, photos = listOf(newPhoto())) }
        shown = ActivityScenario.launch(RepairsActivity::class.java)
        compose.waitForText("Car")
        val windowsBefore = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
        open()
        compose.waitForIdle()
        val windows = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
        if (inAWindowOfItsOwn) assertTrue("A sheet, a dialog or a menu opened in a window of its own", windows > windowsBefore)

        lockTheApp()

        AppLockCheck.checkLockedNow(compose, RepairsActivity::class.java.name)
    }
}
