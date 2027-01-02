package app.shkriuss.drive

import android.app.Activity
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.testing.openedForResult
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.R
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * How files come in and go out, as a user sees it (docs/apps/drive/spec.md,
 * "Adding files", "The line of adding" and "Saving a copy").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedDriveApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveAddingTest : DriveScreenTest() {
    private val services get() = testApp.test.services

    private val originals = hasText(words(R.string.drive_originals_title))

    private fun keepsTheScreenOn(): Boolean {
        fun View.keeps(): Boolean = keepScreenOn || (this is ViewGroup && (0 until childCount).any { getChildAt(it).keeps() })
        var keeps = false
        scenario.onActivity { keeps = it.window.decorView.keeps() }
        return keeps
    }

    // Adding.

    /** Only **Continue** counts as shown. */
    @Test
    fun theFirstTimeDriveSaysThatTheOriginalStays() {
        start()
        compose.add(R.string.drive_add_files)
        compose.waitFor(originals)
        assertNull("The picker waits", scenario.openedForResult())
        pressBackInTheWindowInFront()
        isGone(originals)
        compose.add(R.string.drive_add_files)
        compose.waitFor(originals)
        compose.tap(R.string.drive_continue)
        isGone(originals)
        val asked = compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        assertEquals("*/*", asked.type)
        assertTrue(asked.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        compose.theOpenedScreenCloses(scenario)
        compose.waitForTheWork()
        assertEquals("The picker was left", emptyList<String>(), names())

        compose.add(R.string.drive_add_files)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.onNode(originals).assertDoesNotExist()
    }

    @Test
    fun whatIsPickedComesIntoTheFolderThatShows() {
        val trips = newFolder("Trips")
        start()
        compose.openFolder("Trips")
        compose.addFiles(
            scenario,
            StorageApp.document("ticket.jpg", ByteArray(1_000) { 7 }, "image/jpeg", modifiedAt = november(3)),
            StorageApp.document("notes.txt", "a".toByteArray(), "text/plain"),
        )
        compose.waitForText("2 files added")
        compose.waitFor(rowMatcher("ticket.jpg, picture, 1 kilobyte"))
        compose.onNode(hasText(words(R.string.drive_close))).assertDoesNotExist()
        assertEquals(listOf("notes.txt", "ticket.jpg"), names(trips))
        compose.actionOfRow("ticket.jpg, ", R.string.drive_details)
        compose.waitForText("Changed November 3, 2026, 12:00")
    }

    /** Android can stop Drive behind its picker. The answer then comes to a new Drive, for the same folder. */
    @Test
    fun theAnswerOfThePickerFindsItsFolderAfterAStop() {
        val trips = newFolder("Trips")
        services.phone.files.keepOriginalsShown()
        var request = 0
        compose.stoppedByAndroid(
            before = { activity ->
                compose.openFolder("Trips")
                compose.add(R.string.drive_add_files)
                compose.waitUntil(WAIT_MILLIS) { shadowOf(activity).peekNextStartedActivityForResult() != null }
                request = shadowOf(activity).nextStartedActivityForResult.requestCode
            },
            after = { activity ->
                compose.waitFor(title("Trips"))
                val answer = pickedAnswer(StorageApp.document("notes.txt", "a".toByteArray(), "text/plain"))
                compose.runOnUiThread { assertTrue(activity.activityResultRegistry.dispatchResult(request, Activity.RESULT_OK, answer)) }
                compose.waitFor(rowMatcher("notes.txt, "))
            },
        )
        assertEquals(listOf("notes.txt"), names(trips))
    }

    @Test
    fun stopEndsTheAddingAndCloseTheLine() {
        start()
        services.adds.add(FilesPicked(listOf(HeldFile("ticket.jpg", size = 1_000), HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held))), FIRST_LEVEL)
        compose.waitForText("Adding 2 of 2")
        compose.waitFor(hasText("Film.mp4"))
        compose.waitUntil(WAIT_MILLIS) { (services.adds.state.value?.now?.written ?: 0) >= 3_000 }
        compose.waitFor(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "50%"))
        assertTrue("Android must not stop it in the middle", keepsTheScreenOn())
        compose.tap(R.string.drive_stop)
        held.countDown()
        compose.waitForText("Stopped. 1 of 2 files were added.")
        compose.waitUntil(WAIT_MILLIS) { !keepsTheScreenOn() }
        compose.tap(R.string.drive_close)
        isGone(hasText("Stopped. 1 of 2 files were added."))
        assertEquals(listOf("ticket.jpg"), names())
    }

    @Test
    fun showSaysOfEachFileWhyItWasNotAdded() {
        start()
        compose.addFiles(
            scenario,
            StorageApp.document("Disk image.iso", type = "application/octet-stream", size = 7_000_000_000),
            StorageApp.document("ticket.jpg", ByteArray(1_000), "image/jpeg"),
            StorageApp.document("Film.mp4", ByteArray(1_000), "video/mp4", size = 6_000_000),
        )
        compose.waitForText("2 files were not added")
        compose.tap(R.string.drive_show)
        fun inTheList(text: String) = hasText(text, substring = true) and hasAnyAncestor(DIALOG)
        compose.waitFor(inTheList("Larger than 4 GB."))
        compose.waitFor(inTheList("It came incomplete. Try again."))
        scenario.recreate()
        compose.waitFor(inTheList("Disk image.iso"))
        compose.tap(inTheDialog(R.string.drive_ok))
        isGone(DIALOG)
        compose.tap(R.string.drive_close)
        isGone(hasText("2 files were not added"))
        assertEquals(listOf("ticket.jpg"), names())
    }

    /** Drive keeps 500 MB of the phone free. */
    @Test
    fun aFileThatWouldFillThePhoneIsNotAdded() {
        testApp.test.free = 500_000_000
        start()
        compose.addFiles(scenario, StorageApp.document("ticket.jpg", ByteArray(1_000), "image/jpeg"))
        compose.tap(R.string.drive_show)
        compose.waitForText("Not enough room. Drive keeps 500 MB of the phone free.", substring = true)
        assertEquals(emptyList<String>(), names())
    }

    /** The file goes on while the user looks at something else. */
    @Test
    fun theAddingGoesOnInAnotherDestination() {
        start()
        services.adds.add(FilesPicked(listOf(HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held))), FIRST_LEVEL)
        compose.waitForText("Adding 1 of 1")
        compose.destination(R.string.drive_settings)
        assertTrue(keepsTheScreenOn())
        held.countDown()
        compose.waitForText("1 file added")
        compose.waitForText("1 file, 6 kB")
    }

    // Saving a copy.

    @Test
    fun aCopyGoesWhereTheUserSays() {
        val content = ByteArray(200_000) { (it % 251).toByte() }
        fileOf("House rules.txt", content)
        start()
        compose.actionOfRow("House rules.txt, ", R.string.drive_save_copy)
        val asked = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals("House rules.txt", asked.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("text/plain", asked.type)
        assertTrue(Intent.CATEGORY_OPENABLE in asked.categories)
        compose.theOpenedScreenCloses(scenario, StorageApp.document("copy.txt", type = "text/plain"))
        compose.waitForText(words(R.string.drive_copy_saved))
        isGone(DIALOG)
        assertArrayEquals(content, StorageApp.file("copy.txt").readBytes())
    }

    @Test
    fun aCopyThatTheUserDoesNotWantSaysNothing() {
        fileOf("Old letters.zip", ByteArray(10), "application/zip")
        start()
        compose.openFile("Old letters.zip")
        compose.tap(R.string.drive_save_copy)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        compose.theOpenedScreenCloses(scenario)
        compose.waitForTheWork()
        assertNull(services.snackbars.current.value)
        // And it can be asked for again.
        compose.tap(R.string.drive_save_copy)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
    }

    /** Back and a tap outside do nothing, so that a long copy is not lost by chance. */
    @Test
    fun onlyStopEndsACopy() {
        fileOf("House rules.txt", ByteArray(10))
        StorageApp.onOpen = { held.await() }
        start()
        compose.saveACopyOf("House rules.txt", scenario, StorageApp.document("copy.txt", type = "text/plain"))
        compose.waitForText(words(R.string.drive_saving_copy))
        assertTrue(keepsTheScreenOn())
        pressBackInTheWindowInFront()
        compose.onNode(hasText(words(R.string.drive_saving_copy))).assertExists()
        compose.tap(R.string.drive_stop)
        isGone(DIALOG)
        compose.waitForText(words(R.string.drive_copy_stopped))
        compose.waitUntil(WAIT_MILLIS) { !keepsTheScreenOn() }
    }

    @Test
    fun aDamagedFileSaysSoAndKeepsSaveACopy() {
        val id = fileOf("House rules.txt", ByteArray(10))
        start()
        compose.waitFor(rowMatcher("House rules.txt, text, 10 bytes"))
        damageTheStreamOf(id)
        compose.saveACopyOf("House rules.txt", scenario, StorageApp.document("copy.txt", type = "text/plain"))
        compose.waitForText(words(R.string.drive_copy_damaged_part))
        compose.waitFor(rowMatcher("House rules.txt, text, This file is damaged"))
        compose.openMenuOfRow("House rules.txt, ")
        compose.waitForText(words(R.string.drive_save_copy))
    }

    /** A phone without a picker: nothing happens, and the next press asks again. */
    @Test
    fun withoutAnAppForFilesNothingHappens() {
        fileOf("House rules.txt", ByteArray(10))
        services.phone.files.keepOriginalsShown()
        start()
        val phone = shadowOf(RuntimeEnvironment.getApplication())
        phone.checkActivities(true)
        compose.add(R.string.drive_add_files)
        compose.actionOfRow("House rules.txt, ", R.string.drive_save_copy)
        assertFalse(pressBack())
        phone.checkActivities(false)
        compose.add(R.string.drive_add_files)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        compose.theOpenedScreenCloses(scenario)
        compose.actionOfRow("House rules.txt, ", R.string.drive_save_copy)
        compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
    }
}
