package app.shkriuss.drive

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.drive.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** **Trash** and **Settings**, as a user sees them (docs/apps/drive/spec.md, "Trash" and "Settings"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedDriveApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveTrashTest : DriveScreenTest() {
    /** A folder with two files that went on 28 November, and a file that goes now. */
    private fun aTrash(): FewThings {
        val things = aFewThings()
        at(november(28)) { trash(things.trips) }
        trash(file("Old map.pdf", 830_000))
        return things
    }

    private fun startOnTrash() {
        start()
        compose.destination(R.string.drive_trash)
        compose.waitForTheWork()
    }

    @Test
    fun anItemIsRestoredFromItsMenu() {
        aTrash()
        startOnTrash()
        shows("Drive erases what is here after 30 days.")
        compose.waitFor(readsAs("Old map.pdf, 830 kilobytes, 30 days left"))
        compose.waitFor(readsAs("Trips, 3 files, 1.3 gigabytes, 12 days left"))
        assertEquals(listOf("Restore", "Erase now", "Choose"), compose.actionsOfRow("Trips, ").map { it.label })
        // Nothing here opens: a tap shows what can be done.
        compose.tap(rowMatcher("Trips, "))
        compose.tap(R.string.drive_restore)
        compose.waitForText("Restored to Files")
        isGone(rowMatcher("Trips, "))
        compose.destination(R.string.drive_files)
        compose.waitFor(rowOfFolder("Trips"))
    }

    @Test
    fun severalAreChosenAndBackEndsThatFirst() {
        aTrash()
        startOnTrash()
        compose.longPress("Trips, ")
        compose.waitFor(title("1 chosen"))
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.drive_trash)))
        compose.longPress("Trips, ")
        compose.openMenu()
        compose.tap(R.string.drive_choose_all)
        compose.waitFor(title("2 chosen"))
        compose.tap(hasContentDescription(words(R.string.drive_restore)))
        compose.waitForText(words(R.string.drive_trash_is_empty))
        assertTrue(pressBack())
        compose.waitFor(rowMatcher("Old map.pdf, "))
    }

    @Test
    fun eraseAsksFirst() {
        aTrash()
        startOnTrash()
        compose.actionOfRow("Trips, ", R.string.drive_erase_now)
        compose.waitForText("Erase 1 item?")
        compose.waitForText("This erases 3 files, 1.3 GB. You cannot undo this", substring = true)
        compose.tap(inTheDialog(R.string.drive_cancel))
        isGone(DIALOG)
        compose.waitFor(rowMatcher("Trips, "))

        compose.longPress("Old map.pdf, ")
        compose.tap(hasContentDescription(words(R.string.drive_erase_now)))
        compose.waitForText("Erase 1 item?")
        compose.tap(inTheDialog(R.string.drive_erase))
        isGone(DIALOG)
        isGone(rowMatcher("Old map.pdf, "))
        compose.waitFor(rowMatcher("Trips, "))

        compose.openMenu()
        compose.tap(R.string.drive_empty_trash)
        compose.tap(inTheDialog(R.string.drive_erase))
        compose.waitForText(words(R.string.drive_trash_is_empty))
        compose.onNode(hasContentDescription(words(app.shkriuss.core.design.R.string.shk_more_options))).assertDoesNotExist()
    }

    /** The days left are counted again when Drive comes back, as on the next morning. */
    @Test
    fun whenDriveComesBackTheDaysAreCountedFromNow() {
        aTrash()
        startOnTrash()
        scenario.moveToState(Lifecycle.State.CREATED)
        testApp.test.clock.advanceBy(2L * 24 * 60 * 60 * 1_000)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor(rowMatcher("Old map.pdf, 830 kilobytes, 28 days left"))
    }

    @Test
    fun settingsCountsTheFilesAndTheFreeRoom() {
        aTrash()
        start()
        compose.destination(R.string.drive_settings)
        compose.waitForText("5 files, 72 MB")
        compose.waitForText("In the trash: 4 files, 1.3 GB")
        compose.waitForText("48 GB free on this phone")
        compose.waitFor(hasText(words(R.string.drive_version), substring = true))
        scenario.moveToState(Lifecycle.State.CREATED)
        testApp.test.free = 2_000_000_000
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForText("2 GB free on this phone")
    }

    @Test
    fun licencesListsEveryPartByNameAndATapShowsItsNoticeAndItsLicence() {
        start()
        compose.openLicences()
        listOf(
            "AndroidX libraries",
            "BIP-39 English word list",
            "Jetpack Compose and Material 3",
            "Kotlin standard library",
            "kotlinx.coroutines",
            "Protocol Buffers, inside Tink",
            "Tink for Java",
        ).forEach { compose.onNode(hasText(it) and hasClickAction()).assertExists() }

        compose.tap("AndroidX libraries")
        compose.waitForText("In Drive: Activity", substring = true)
        compose.onNode(hasText("Apache License 2.0")).assert(isHeading())
    }

    @Test
    fun backClosesTheNoticeThenLicencesThenGoesToFiles() {
        start()
        compose.openTheNoticeOfTheWordList()
        val intro = words(DesignR.string.shk_licences_intro, "Drive")
        assertTrue(pressBack())
        compose.waitForText(intro)
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.drive_settings)))
        isGone(hasText(intro))
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.drive_files)))
    }

    /** In a low window, Licences is out of sight until Settings scrolls. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun settingsIsWhereItWasWhenLicencesCloses() {
        aTrash()
        start()
        compose.destination(R.string.drive_settings)
        val licences = hasText(words(DesignR.string.shk_licences)) and hasClickAction()
        compose.waitFor(licences)
        compose.onNode(licences).assertIsNotDisplayed()
        compose.onNode(licences).performScrollTo()
        val place = compose.onNode(licences).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        compose.tap(licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Drive"))
        pressBack()
        compose.waitFor(licences)
        assertEquals(place, compose.onNode(licences).fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun licencesAndItsOpenNoticeStayWhenThePhoneIsTurned() {
        start()
        compose.openTheNoticeOfTheWordList()
        scenario.recreate()
        compose.waitFor(title("BIP-39 English word list"))
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Drive"))
    }
}
