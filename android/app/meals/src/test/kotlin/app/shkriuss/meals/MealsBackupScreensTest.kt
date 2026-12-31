package app.shkriuss.meals

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkSpacing
import app.shkriuss.core.security.AppLockActivity
import app.shkriuss.core.security.CreateRecoveryKeyActivity
import app.shkriuss.core.security.EnterRecoveryKeyActivity
import app.shkriuss.core.security.SecurityActivity
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.data.MealEntity
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The sections Backup and Security of Settings, a backup and a restore
 * with their progress, the moment the recovery key is first needed, and
 * Licences (docs/apps/meals/spec.md, "Settings" and "Backup contents", and
 * Water's spec, "Settings screen", "Backup and restore screens", "The
 * recovery key when first needed" and "Licences"), with the real activity,
 * on Wednesday 16 December 2026 at 13:05 UTC.
 *
 * Robolectric shows no file picker and no screen of core/security. The
 * test reads which screen Meals opened, and closes it as the user would:
 * with the picked document, or with nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedMealsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MealsBackupScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MealsActivity>

    private val document = TestDocuments.uri(BACKUP_NAME)

    /** Holds a backup or a restore, so that its dialog stays. Let go at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Meals on Today, waits until it shows [ready], and opens Settings. The two sections show once the keys were read. */
    private fun openSettings(ready: String = words(R.string.meals_no_meals_today)) {
        use24HourClock()
        scenario = ActivityScenario.launch(MealsActivity::class.java)
        compose.waitForText(ready)
        compose.tap(destination(words(R.string.meals_settings)))
        compose.waitForSettings()
    }

    private fun assertNotShown(text: String) = compose.onAllNodes(hasText(text)).assertCountEquals(0)

    /** The class of the screen of core/security that Meals opened for a result. */
    private fun openedScreen(): String? = scenario.openedForResult()?.component?.className

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Taps [row] of Settings and picks [chosen] in the file picker that Meals opens with [action]. */
    private fun pick(row: Int, action: String, chosen: Uri = document) {
        compose.tap(row)
        compose.waitForOpened(scenario) { it.action == action }
        compose.theOpenedScreenCloses(scenario, chosen)
    }

    /** True if a view of Meals' window keeps the screen on now. */
    private fun keepsTheScreenOn(): Boolean {
        var on = false
        scenario.onActivity { activity -> on = anyKeepsTheScreenOn(activity.window.decorView) }
        return on
    }

    private fun anyKeepsTheScreenOn(view: View): Boolean =
        view.keepScreenOn || (view is ViewGroup && (0 until view.childCount).any { anyKeepsTheScreenOn(view.getChildAt(it)) })

    /** The progress bar of the dialog with [words], at [percent], as TalkBack reads it. */
    private fun progressBar(words: String, percent: String): SemanticsMatcher =
        hasContentDescription(words) and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, percent)

    /** The names of the meals that are not deleted. */
    private fun storedNames(): List<String> = runBlocking {
        testApp.test.database.meals().changedSince(0, Int.MAX_VALUE).filter { it.record.deletedAt == null }.map { it.name }.sorted()
    }

    /** Two meals, one with two photos and one with one, and a deleted meal: two meals and three photos count. */
    private fun twoMealsAndThreePhotos() = seed {
        newMeal("Khachapuri", note = "With an egg", photos = listOf(newPhoto(), newPhoto(Color.rgb(60, 140, 60))))
        newMeal("Soup", kind = MealKind.DINNER, minute = 19 * 60, photos = listOf(newPhoto(Color.rgb(200, 60, 40))))
        wipe(checkNotNull(deleteMeal(newMeal("Cake", kind = MealKind.SNACK, minute = 10 * 60))))
    }

    // What Settings shows.

    @Test
    fun withARecoveryKeyThereIsNoNoteAndTheRowsSayTheirState() {
        openSettings()

        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNotShown(words(BackupR.string.backup_note_unfinished))
        compose.onNode(hasContentDescription("Recovery key, Set up") and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription("App lock, Off") and hasClickAction()).assertExists()
        SECTIONS.forEach { compose.onNode(hasText(words(it))).assert(isHeading()) }
        listOf(BackupR.string.backup_make_backup, BackupR.string.backup_restore_backup, DesignR.string.shk_licences).forEach {
            compose.onNode(hasText(words(it)) and hasClickAction()).assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
        }
    }

    @Test
    fun theSectionsComeInTheOrderOfTheSpec() {
        openSettings()

        // Photos, then Backup, Sync, Security and About, top to bottom.
        val tops = SECTIONS.map { compose.onNode(hasText(words(it)) and isHeading()).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    @Config(application = NewMealsApp::class)
    fun withNoRecoveryKeyTheNoteSaysWhenItIsSetUpAndTheRowsStayEnabled() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_no_key))).assertExists()
        assertTrue(
            "the note is text, not a button",
            compose.onAllNodes(hasText(words(BackupR.string.backup_note_no_key)) and hasClickAction()).fetchSemanticsNodes().isEmpty(),
        )
        compose.onNode(hasContentDescription("Recovery key, Not set up")).assertExists()
        compose.onNode(hasContentDescription("App lock, Off")).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_make_backup)) and hasClickAction()).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_restore_backup)) and hasClickAction()).assertExists()
    }

    @Test
    @Config(application = StoppedSetupMealsApp::class)
    fun afterASetupThatStoppedTheNoteAndTheRowSaySo() {
        openSettings()

        compose.onNode(hasText(words(BackupR.string.backup_note_unfinished))).assertExists()
        compose.onNode(hasContentDescription("Recovery key, Setup not finished")).assertExists()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_finish_title))
        compose.tap(words(SecurityR.string.sec_first_need_open_security))
        assertEquals(SecurityActivity::class.java.name, openedScreen())
    }

    /** Broken storage: Android cannot even say whether the key file is there. Then nothing says that there is no recovery key. */
    @Test
    fun aRecoveryKeyThatNobodyCanLookAtSaysSoAndEverythingElseShows() {
        val record = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/record")
        assertTrue(record.delete())
        // Linux refuses each look at a link to itself with an error of its own, never with "not found".
        Files.createSymbolicLink(record.toPath(), record.toPath())

        openSettings()

        compose.onNode(hasContentDescription("Recovery key, Could not be read now") and hasClickAction()).assertExists()
        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNotShown(words(BackupR.string.backup_note_unfinished))
        compose.onNode(hasText(words(BackupR.string.backup_make_backup)) and hasClickAction()).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_restore_backup)) and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription("App lock, Off") and hasClickAction()).assertExists()
    }

    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun withTheAppLockOnTheRowSaysOn() {
        openSettings()

        compose.onNode(hasContentDescription("App lock, On")).assertExists()
    }

    @Test
    fun recoveryKeyAlwaysOpensTheSecurityScreenAndAppLockItsScreen() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_recovery_key)
        scenario.onActivity { assertEquals(SecurityActivity::class.java.name, shadowOf(it).nextStartedActivity.component?.className) }

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitUntil(5_000) {
            var opened: Intent? = null
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { assertEquals(AppLockActivity::class.java.name, shadowOf(it).nextStartedActivity.component?.className) }
    }

    // A backup.

    @Test
    fun aBackupGoesToTheFilePickerWithTheSuggestedNameAndSaysHowManyMealsAndPhotosItHolds() {
        twoMealsAndThreePhotos()
        openSettings(ready = "Khachapuri")

        compose.tap(BackupR.string.backup_make_backup)
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("application/octet-stream", picker.type)
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE))

        compose.theOpenedScreenCloses(scenario, document)

        compose.waitForText(words(BackupR.string.backup_written_title))
        compose.onNode(hasText("The backup is written and checked. It holds 2 meals and 3 photos.")).assertExists()
        assertTrue(TestDocuments.file(BACKUP_NAME).length() > 0)
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_written_title))
    }

    @Test
    fun aBackupSaysHowManyPhotosAreNotInIt() {
        val photo = newPhoto()
        seed { newMeal("Khachapuri", photos = listOf(photo, newPhoto(Color.rgb(60, 140, 60)))) }
        removeTheStreamOf(photo.id)
        openSettings(ready = "Khachapuri")

        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)

        compose.waitForText(
            "The backup is written and checked. It holds 1 meal and 1 photo. " +
                "1 photo is missing or damaged on this phone, or cannot be read, and is not in this backup. " +
                "Keep your older backups: they may still hold it.",
        )
    }

    /** One is not on the phone, and the stream of the other is damaged: both are said, and the whole photo is in the backup. */
    @Test
    fun aBackupSaysOfSeveralPhotosThatTheyAreNotInIt() {
        val gone = newPhoto()
        val damaged = newPhoto(Color.rgb(200, 60, 40))
        seed {
            newMeal("Khachapuri", photos = listOf(gone, newPhoto(Color.rgb(60, 140, 60))))
            newMeal("Soup", kind = MealKind.DINNER, minute = 19 * 60, photos = listOf(damaged))
        }
        removeTheStreamOf(gone.id)
        damageTheStreamOf(damaged.id)
        openSettings(ready = "Khachapuri")

        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)

        compose.waitForText(
            "The backup is written and checked. It holds 2 meals and 1 photo. " +
                "2 photos are missing or damaged on this phone, or cannot be read, and are not in this backup. " +
                "Keep your older backups: they may still hold them.",
        )
    }

    @Test
    fun aBackupThatCouldNotBeCheckedSaysAlsoHowManyPhotosAreNotInIt() {
        val photo = newPhoto()
        seed { newMeal("Khachapuri", photos = listOf(photo)) }
        removeTheStreamOf(photo.id)
        openSettings(ready = "Khachapuri")
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }

        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)

        compose.waitForText(words(BackupR.string.backup_not_checked_title))
        compose.onNode(
            hasText(
                "The backup is written. Meals could not read the file again to check it. " +
                    "To check it, choose Restore a backup, pick the file, and cancel at the question. " +
                    "1 photo is missing or damaged on this phone, or cannot be read, and is not in this backup. " +
                    "Keep your older backups: they may still hold it.",
            ),
        ).assertExists()
    }

    /** The photos are read only while Meals is on the screen, and its gate open. */
    @Test
    fun thePhotosAreCheckedBeforeTheBackupIsWritten() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        openSettings(ready = "Khachapuri")
        val services = testApp.test.services
        TestDocuments.onOpen = { mode -> if (mode == "wt") held.await() }
        // As if Meals were away: the look waits before its first photo.
        services.onScreen(false)
        try {
            pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
            compose.waitFor(progressBar(words(R.string.meals_backup_checking_photos), "0%"))
            assertTrue(keepsTheScreenOn())
            assertFalse("nothing is written yet", TestDocuments.file(BACKUP_NAME).exists())
        } finally {
            services.onScreen(true)
        }

        compose.waitForText(words(BackupR.string.backup_writing))
        assertNotShown(words(R.string.meals_backup_checking_photos))
        held.countDown()
        compose.waitForText("The backup is written and checked. It holds 1 meal and 1 photo.")
    }

    @Test
    fun aWipeThatTheDatabaseRefusesSaysNoBackupWasWritten() {
        seed { deleteMeal(newMeal("Khachapuri", note = "With an egg")) }
        openSettings()
        // As on a full disk: the wipe before the backup cannot write.
        refuseWritesTo(MealEntity.TABLE)

        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)

        compose.waitForText(words(BackupR.string.backup_not_written_title))
        compose.onNode(hasText(words(R.string.meals_backup_not_wiped_text))).assertExists()
        assertEquals("no file was written", 0L, TestDocuments.file(BACKUP_NAME).length())
    }

    @Test
    fun theScreenStaysOnWhileABackupIsWritten() {
        openSettings()
        // The storage does not answer, so "Writing the backup" stays on screen.
        TestDocuments.onOpen = { held.await() }
        assertFalse(keepsTheScreenOn())

        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_writing))

        assertTrue(keepsTheScreenOn())
        held.countDown()
        compose.waitForText(words(BackupR.string.backup_written_title))
        assertFalse("not once it ended", keepsTheScreenOn())
    }

    @Test
    fun leavingTheFilePickerWritesNothingAndShowsNothing() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }

        compose.theOpenedScreenCloses(scenario)

        assertNotShown(words(BackupR.string.backup_writing))
        assertNotShown(words(BackupR.string.backup_written_title))
        assertEquals(0L, TestDocuments.file(BACKUP_NAME).length())
    }

    // A restore.

    @Test
    fun aRestoreChecksTheFileAsksAndThenTakesItWithItsPhotos() {
        twoMealsAndThreePhotos()
        writeABackup()
        // As a new phone with the same recovery words: the database starts empty.
        (testApp as UnlockedMealsApp).startOnAPhoneWithNoData()
        assertEquals(emptyList<String>(), storedNames())
        // Sync is on: a restore pokes the Sync app, which sends the restored records. Turning it on pokes once.
        runBlocking { testApp.test.services.sync.setOn(true) }
        val pokes = testApp.test.syncApp.pokes
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        assertEquals("every file is offered: storage apps name the type differently", "*/*", picker.type)
        compose.theOpenedScreenCloses(scenario, document)

        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.onNode(
            // The date is in the phone's format; the test's phone is set to American English.
            hasText(
                "Made on December 16, 2026, 13:05. It holds 2 meals and 3 photos. " +
                    "A restore cannot undo a deletion or an edit you made after the backup.",
            ),
        ).assertExists()
        compose.onNode(hasText(words(BackupR.string.backup_cancel)) and hasClickAction()).assertExists()

        compose.tap(BackupR.string.backup_restore)

        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(hasText(words(BackupR.string.backup_restored_text))).assertExists()
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_restored_title))
        assertEquals(listOf("Khachapuri", "Soup"), storedNames())
        compose.waitUntil(5_000) { pokes.get() == 2 }
        // Settings and Today show them at once: they read the database through a flow.
        compose.waitForText("3 photos", substring = true)
        compose.tap(destination(words(R.string.meals_today)))
        compose.waitForText("Khachapuri")
        compose.waitForText("Soup")
    }

    @Test
    fun aRestoreShowsAProgressBarAndKeepsTheScreenOnUntilItEnds() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        writeABackup()
        openSettings(ready = "Khachapuri")
        // The streams are held, so the restore waits after it has read the whole file.
        val streams = testApp.test.services.repository.streams
        runBlocking { streams.lock() }
        try {
            pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT)
            compose.tap(BackupR.string.backup_restore)
            compose.waitFor(progressBar(words(BackupR.string.backup_restoring), "100%"))
            assertTrue(keepsTheScreenOn())
        } finally {
            streams.unlock()
        }
        compose.waitForText(words(BackupR.string.backup_restored_title))
        assertFalse(keepsTheScreenOn())
    }

    /** A folder stands where the stream of the photo goes, so the photo cannot move in. */
    @Test
    fun aRestoreThatLeftAPhotoOutSaysSoAndTheSameBackupBringsItLater() {
        val photo = newPhoto()
        seed { newMeal("Khachapuri", photos = listOf(photo)) }
        writeABackup()
        val stream = testApp.test.services.repository.store.stream(photo.id)
        removeTheStreamOf(photo.id)
        assertTrue(File(stream, "in the way").mkdirs())
        openSettings(ready = "Khachapuri")

        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT)
        compose.tap(BackupR.string.backup_restore)

        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(
            hasText(
                "For every record, the newest edit stays. " +
                    "Some photos could not be moved in. Restore the same backup again to bring them.",
            ),
        ).assertExists()
        compose.tap(BackupR.string.backup_ok)

        assertTrue(stream.deleteRecursively())
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        compose.onNode(hasText(words(BackupR.string.backup_restored_text))).assertExists()
        assertTrue("the photo is back", stream.isFile)
    }

    @Test
    fun cancelAtTheQuestionClosesItAndRestoresNothing() {
        seed { newMeal("Khachapuri") }
        writeABackup()
        // As a new phone: the backup holds a meal that this one does not have, so a restore would bring it.
        (testApp as UnlockedMealsApp).startOnAPhoneWithNoData()
        openSettings()

        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        compose.tap(BackupR.string.backup_cancel)

        assertNotShown(words(BackupR.string.backup_restore_question_title))
        // A restore would take a moment: nothing comes for a second.
        val end = System.currentTimeMillis() + 1_000
        while (System.currentTimeMillis() < end) {
            compose.waitForIdle()
            assertNotShown(words(BackupR.string.backup_restored_title))
            assertEquals(emptyList<String>(), storedNames())
            Thread.sleep(50)
        }
    }

    @Test
    fun aFileThatIsNoBackupIsNamedAndNothingChanges() {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openSettings()

        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("photo.jpg"))

        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
        compose.onNode(hasText(words(BackupR.string.backup_refused_not_a_backup_text, "Meals"))).assertExists()
        compose.tap(BackupR.string.backup_ok)
        assertNotShown(words(BackupR.string.backup_refused_not_a_backup_title))
    }

    // The recovery key when first needed.

    @Test
    @Config(application = NewMealsApp::class)
    fun aBackupWithNoRecoveryKeyAsksFirstAndGoesOnToTheFilePickerWithoutAnotherTap() {
        openSettings()

        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_backup_text))).assertExists()
        // A key made in another app, such as Water, is entered with "I already have one".
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_other_app))).assertExists()
        assertNull("nothing is opened before the user chooses", scenario.openedForResult())

        compose.tap(words(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedScreen())
        // The flow stores the keys, then its screen closes.
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals(BACKUP_NAME, picker.getStringExtra(Intent.EXTRA_TITLE))
        compose.waitFor(hasContentDescription("Recovery key, Set up"))
        assertNotShown(words(BackupR.string.backup_note_no_key))
    }

    @Test
    @Config(application = NewMealsApp::class)
    fun aKeyOfAnotherAppIsEnteredWithIAlreadyHaveOneAndLeavingTheFlowLeavesSettingsAsItWas() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.tap(words(SecurityR.string.sec_first_need_have_one))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())

        compose.theOpenedScreenCloses(scenario)

        assertNull("no file picker", scenario.openedForResult())
        assertNotShown(words(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasContentDescription("Recovery key, Not set up")).assertExists()
    }

    @Test
    @Config(application = NewMealsApp::class)
    fun aRestoreWithNoRecoveryKeyAsksForTheWordsAndGoesOnToTheFilePicker() {
        openSettings()

        compose.tap(BackupR.string.backup_restore_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_enter_title))
        assertNotShown(words(SecurityR.string.sec_first_need_create))
        assertNotShown(words(SecurityR.string.sec_first_need_other_app))
        compose.tap(words(SecurityR.string.sec_first_need_enter))
        assertEquals(EnterRecoveryKeyActivity::class.java.name, openedScreen())
        giveTheAppARecoveryKey()
        compose.theOpenedScreenCloses(scenario)

        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    }

    @Test
    @Config(application = NewMealsApp::class)
    fun theAppLockWithNoRecoveryKeyAsksFirstAndNotNowClosesIt() {
        openSettings()

        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_app_lock_text))).assertExists()
        compose.onNode(hasText(words(SecurityR.string.sec_first_need_other_app))).assertExists()
        compose.tap(words(SecurityR.string.sec_first_need_not_now))

        assertNotShown(words(SecurityR.string.sec_first_need_set_up_title))
        assertNull(scenario.openedForResult())
    }

    /** Turning sync on belongs to the section "Sync": Meals goes on there, and not with a backup. */
    @Test
    @Config(application = NewMealsApp::class)
    fun syncWithNoRecoveryKeyAsksFirstThenTurnsOnWithoutAnotherTap() {
        openSettings()

        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        compose.tap(words(SecurityR.string.sec_first_need_create))
        assertEquals(CreateRecoveryKeyActivity::class.java.name, openedScreen())
        // The screen of core/security covers Meals, which so starts again after it.
        scenario.moveToState(Lifecycle.State.CREATED)
        giveTheAppARecoveryKey()
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.theOpenedScreenCloses(scenario)

        compose.waitUntil(30_000) { runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn == true } }
        compose.waitFor(hasContentDescription("Recovery key, Set up"))
        assertNotShown(words(BackupR.string.backup_note_no_key))
        assertNull("no file picker opens", scenario.openedForResult())
    }

    // Licences.

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        openSettings()

        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Meals"))
        listOf(
            "AndroidX libraries",
            "BIP-39 English word list",
            "Jetpack Compose and Material 3",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "Protocol Buffers, inside Tink",
            "Tink for Java",
        ).forEach {
            compose.onNode(hasText(it) and hasClickAction()).assertHeightIsAtLeast(ShkSpacing.MinTouchTarget)
        }

        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.onNode(hasText(words(DesignR.string.shk_licence_notice))).assert(isHeading())
        compose.onNode(hasText("MIT License")).assert(isHeading())
        compose.onNode(hasText("Permission is hereby granted, free of charge", substring = true)).assertExists()

        // Back closes the notice, then Licences, then goes to Today.
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Meals"))
        pressBack()
        compose.waitForText(words(R.string.meals_version))
        assertNotShown(words(DesignR.string.shk_licences_intro, "Meals"))
        pressBack()
        compose.waitForText(words(R.string.meals_no_meals_today))
    }

    @Test
    fun theNoticeOfAndroidXNamesMeals() {
        openSettings()
        compose.tap(DesignR.string.shk_licences)

        compose.tap("AndroidX libraries")

        compose.waitForText("In Meals: Activity", substring = true)
    }

    @Test
    @Config(application = UnlockedMealsApp::class, qualifiers = TABLET)
    fun onATabletTheNoticeOpensBesideTheList() {
        openSettings()

        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_choose_a_part))

        compose.tap("Tink for Java")
        compose.waitForText("Copyright 2017 Google Inc.", substring = true)
        compose.onNode(hasText("AndroidX libraries") and hasClickAction()).assertExists()
        compose.onNode(hasText("Apache License 2.0") and isHeading()).assertExists()

        // Scroll far down one notice, then open another beside the list: it opens at its top.
        compose.onNode(hasText("END OF TERMS AND CONDITIONS", substring = true)).performScrollTo()
        compose.tap("Kotlin standard library")
        compose.waitForText("Copyright 2010-2024 JetBrains", substring = true)
        compose.onNode(hasText(words(DesignR.string.shk_licence_notice)) and isHeading()).assertIsDisplayed()
    }

    private companion object {
        /** The sections of Settings, in their order. */
        val SECTIONS = listOf(
            R.string.meals_section_photos,
            BackupR.string.backup_section,
            SyncR.string.appsync_section,
            SecurityR.string.sec_settings_section,
            R.string.meals_section_about,
        )
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
