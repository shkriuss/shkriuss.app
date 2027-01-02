package app.shkriuss.photos

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.lifecycle.Lifecycle
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.photos.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** **Trash** and **Settings**, as a user sees them (docs/apps/photos/spec.md, "Trash" and "Settings"). */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedPhotosApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosTrashTest : PhotosScreenTest() {
    /** A video that went on 8 December, and a photo that goes now. */
    private fun aTrash(): FewPhotos {
        val photos = aFewPhotos()
        at(moment("2026-12-08T12:00")) { trash(photos.video) }
        trash(photos.old)
        return photos
    }

    private fun startOnTrash() {
        start()
        compose.destination(R.string.photos_trash)
        compose.waitForTheWork()
    }

    @Test
    fun aPhotoIsRestoredFromItsMenu() {
        aTrash()
        startOnTrash()
        shows("Photos erases what is here after 30 days.")
        compose.waitFor(readsAs("Photo, July 2, 2024, 15:00, 30 days left"))
        compose.waitFor(readsAs("Video, December 24, 2026, 18:40, 12 days left"))
        assertEquals(listOf(words(DesignR.string.shk_choose), "Restore", "Erase now"), compose.actionsOf("Video, ").map { it.label })
        // Nothing here opens: a tap shows what can be done.
        compose.tap(rowMatcher("Video, "))
        compose.tap(R.string.photos_restore)
        compose.waitForText("1 restored")
        isGone(rowMatcher("Video, "))
        compose.destination(R.string.photos_photos)
        compose.waitFor(rowMatcher("Video, "))
    }

    @Test
    fun severalAreChosenAndBackEndsThatFirst() {
        aTrash()
        startOnTrash()
        compose.longPress("Video, ")
        compose.waitFor(title("1 chosen"))
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_trash)))
        compose.longPress("Video, ")
        compose.openMenu()
        compose.tap(R.string.photos_choose_all)
        compose.waitFor(title("2 chosen"))
        compose.tap(hasContentDescription(words(R.string.photos_restore)))
        compose.waitForText(words(R.string.photos_trash_is_empty))
        compose.waitForText("2 restored")
        assertTrue(pressBack())
        compose.waitFor(rowMatcher("Video, "))
    }

    @Test
    fun eraseAsksFirst() {
        aTrash()
        startOnTrash()
        compose.actionOf("Video, ", R.string.photos_erase_now)
        compose.waitForText("Erase 1 video?")
        compose.waitForText("This erases 1 video, 5 kB. You cannot undo this", substring = true)
        compose.tap(inTheDialog(R.string.photos_cancel))
        isGone(DIALOG)
        compose.waitFor(rowMatcher("Video, "))

        compose.longPress("Photo, July 2")
        compose.tap(hasContentDescription(words(R.string.photos_erase_now)))
        compose.waitForText("Erase 1 photo?")
        compose.tap(inTheDialog(R.string.photos_erase))
        isGone(DIALOG)
        isGone(rowMatcher("Photo, July 2"))
        compose.waitFor(rowMatcher("Video, "))

        compose.openMenu()
        compose.tap(R.string.photos_empty_trash)
        compose.tap(inTheDialog(R.string.photos_erase))
        compose.waitForText(words(R.string.photos_trash_is_empty))
        compose.onNode(hasContentDescription(words(DesignR.string.shk_more_options))).assertDoesNotExist()
    }

    /** The days left are counted again when Photos comes back, as on the next morning. */
    @Test
    fun whenPhotosComesBackTheDaysAreCountedFromNow() {
        aTrash()
        startOnTrash()
        scenario.moveToState(Lifecycle.State.CREATED)
        testApp.test.clock.advanceBy(2L * 24 * 60 * 60 * 1_000)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor(readsAs("Photo, July 2, 2024, 15:00, 28 days left"))
    }

    @Test
    fun settingsCountsThePhotosAndTheFreeRoom() {
        aTrash()
        start()
        compose.destination(R.string.photos_settings)
        compose.waitFor(hasText("4 photos, ", substring = true))
        compose.waitFor(hasText("In the trash: 2, ", substring = true))
        compose.waitForText("48 GB free on this phone")
        compose.waitFor(hasText(words(R.string.photos_version), substring = true))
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
        compose.waitForText("In Photos: Activity", substring = true)
        compose.onNode(hasText("ExifInterface", substring = true)).assertExists()
        compose.onNode(hasText("Apache License 2.0")).assert(isHeading())
    }

    @Test
    fun backClosesTheNoticeThenLicencesThenGoesToTheTimeline() {
        start()
        compose.openTheNoticeOfTheWordList()
        val intro = words(DesignR.string.shk_licences_intro, "Photos")
        assertTrue(pressBack())
        compose.waitForText(intro)
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_settings)))
        isGone(hasText(intro))
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.photos_photos)))
    }

    @Test
    fun licencesAndItsOpenNoticeStayWhenThePhoneIsTurned() {
        start()
        compose.openTheNoticeOfTheWordList()
        scenario.recreate()
        compose.waitFor(title("BIP-39 English word list"))
        pressBack()
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Photos"))
    }
}
