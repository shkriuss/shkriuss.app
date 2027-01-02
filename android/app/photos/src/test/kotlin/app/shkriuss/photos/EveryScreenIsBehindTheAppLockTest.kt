package app.shkriuss.photos

import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.AppLockCheck
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.data.PhotosDatabase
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

/**
 * With the app lock on and Photos locked, every activity of its merged
 * manifest shows the lock screen and nothing of its own, but for the
 * screens of core/security (docs/architecture/security-screens.md, "Every
 * screen is behind the gate").
 *
 * The other tests open each dialog and menu of Photos, let the app lock,
 * and check that only the lock screen shows, in every window. One that is
 * added gets a test here too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = LockedPhotosApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryScreenIsBehindTheAppLockTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    /** Holds a photo that is being added, so that what shows meanwhile stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aStorageApp() = StorageApp.start()

    @After
    fun letTheWorkEnd() = held.countDown()

    @Test
    fun everyScreenShowsOnlyTheLockScreen() {
        val checked = AppLockCheck.checkEveryScreen(compose)
        assertTrue("The own screen of Photos is among those checked: $checked", PhotosActivity::class.java.name in checked)
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theTimelineGoesWhenTheAppLocks() = withAFewPhotos(inAWindowOfItsOwn = false) {}

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theMenuOfTheTimelineGoesWhenTheAppLocks() = withAFewPhotos {
        compose.openMenu()
        compose.waitForText(words(R.string.photos_go_to_a_date))
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun goToADateGoesWhenTheAppLocks() = withAFewPhotos {
        compose.openMenu()
        compose.tap(R.string.photos_go_to_a_date)
        compose.waitFor(DIALOG)
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theMenuWhilePhotosAreChosenGoesWhenTheAppLocks() = withAFewPhotos {
        compose.longPress("Video, ")
        compose.openMenu()
        compose.waitForText(words(R.string.photos_choose_all))
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theMenuOfAddGoesWhenTheAppLocks() = openThenLock {
        compose.tap(R.string.photos_add)
        compose.waitForText(words(R.string.photos_add_photos))
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theDialogAboutTheOriginalsGoesWhenTheAppLocks() = openThenLock {
        compose.pressAdd()
        compose.waitForText(words(R.string.photos_originals_title))
    }

    /** The name of a photo shows in it. */
    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theLineOfAddingGoesWhenTheAppLocks() = openThenLock(inAWindowOfItsOwn = false) {
        testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held))), null)
        compose.waitForText("Film.mp4")
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun thePhotosThatWereNotAddedGoWhenTheAppLocks() = openThenLock {
        compose.addPhotos(checkNotNull(shown), StorageApp.document("Wedding.mp4", type = "video/mp4", size = 7_000_000_000))
        compose.tap(R.string.photos_show)
        compose.waitFor(DIALOG)
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theTrashGoesWhenTheAppLocks() = withATrash(inAWindowOfItsOwn = false) {}

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theMenuOfAPhotoInTheTrashGoesWhenTheAppLocks() = withATrash {
        compose.tap(rowMatcher("Video, "))
        compose.waitForText(words(R.string.photos_restore))
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theMenuOfTheTrashGoesWhenTheAppLocks() = withATrash {
        compose.openMenu()
        compose.waitForText(words(R.string.photos_empty_trash))
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theMenuWhilePhotosOfTheTrashAreChosenGoesWhenTheAppLocks() = withATrash {
        compose.longPress("Video, ")
        compose.waitFor(hasContentDescription(words(R.string.photos_restore)))
        compose.openMenu()
        compose.waitForText(words(R.string.photos_choose_all))
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theQuestionOfEraseGoesWhenTheAppLocks() = withATrash {
        compose.actionOf("Video, ", R.string.photos_erase_now)
        compose.waitForText("Erase 1 video?")
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theQuestionAboutADamagedFileGoesWhenTheAppLocks() = openThenLock {
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
    }

    @Test
    @Config(application = AppLockOnPhotosApp::class)
    fun theQuestionOfDeletingADamagedFileGoesWhenTheAppLocks() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), PhotosDatabase.FILE_NAME, testApp.test.clock.nowMillis)
        openThenLock {
            compose.destination(R.string.photos_settings)
            compose.tap(SecurityR.string.sec_damaged_delete)
        }
    }

    private val app get() = ApplicationProvider.getApplicationContext<AppLockOnPhotosApp>()

    /** The screen of the test that runs now, for the answer of a picker. */
    private var shown: ActivityScenario<PhotosActivity>? = null

    /** [openThenLock] in a Photos that holds some photos and a video. */
    private fun withAFewPhotos(inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        aFewPhotos()
        openThenLock(inAWindowOfItsOwn) {
            compose.waitFor(rowMatcher("Video, "))
            open()
        }
    }

    /** [openThenLock] with a video in the trash, which shows. */
    private fun withATrash(inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        trash(aFewPhotos().video)
        openThenLock(inAWindowOfItsOwn) {
            compose.destination(R.string.photos_trash)
            compose.waitFor(rowMatcher("Video, "))
            open()
        }
    }

    /**
     * Starts Photos with the app open, does [open], checks that something
     * opened in a window of its own, turns the screen off so that the app
     * locks, and checks that only the lock screen shows.
     * [inAWindowOfItsOwn] is false for what Photos shows in place of
     * something else, such as the trash: it opens no window.
     */
    private fun openThenLock(inAWindowOfItsOwn: Boolean = true, open: () -> Unit) {
        ActivityScenario.launch(PhotosActivity::class.java).use { scenario ->
            shown = scenario
            compose.waitFor(title(words(R.string.photos_photos)))
            val windowsBefore = windows()
            open()
            compose.waitForIdle()
            if (inAWindowOfItsOwn) assertTrue("A dialog or a menu opened in a window of its own", windows() > windowsBefore)

            // The screen turns off, so the app locks.
            shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
            app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
            shadowOf(Looper.getMainLooper()).idle()
            AppLockCheck.checkLockedNow(compose, PhotosActivity::class.java.name)
        }
    }

    private fun windows(): Int = compose.onAllNodes(isRoot()).fetchSemanticsNodes().size
}
