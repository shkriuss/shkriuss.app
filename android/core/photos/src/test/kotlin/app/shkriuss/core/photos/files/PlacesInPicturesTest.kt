package app.shkriuss.core.photos.files

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** When an app asks for the place in pictures (docs/architecture/large-files.md, "The place in a picture"). */
@RunWith(RobolectricTestRunner::class)
class PlacesInPicturesTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val preferences = app.getSharedPreferences("test", Context.MODE_PRIVATE)
    private val places get() = PlacesInPictures(app, FilesOnPhone(preferences))

    private fun keptAndAsks() = places.areKept() to places.mustAsk()

    @Test
    fun itAsksUntilAnAnswer() {
        assertEquals(false to true, keptAndAsks())
        shadowOf(app).grantPermissions("android.permission.ACCESS_MEDIA_LOCATION")
        places.answered()
        assertEquals(true to false, keptAndAsks())
    }

    /** A second question would only bother. The app says instead what is missing. */
    @Test
    fun afterANoItNeverAsksAgain() {
        places.answered()
        assertEquals(false to false, keptAndAsks())
    }

    /** As Android does with an app that was not used for months. */
    @Test
    fun itAsksAgainIfAndroidTookAYesBack() {
        shadowOf(app).grantPermissions(PlacesInPictures.PERMISSION)
        places.answered()
        shadowOf(app).denyPermissions(PlacesInPictures.PERMISSION)
        assertEquals(false to true, keptAndAsks())
    }

    @Test
    fun theAnswerCanBeChangedInAndroidsSettings() {
        val page = places.settingsIntent()
        assertEquals("android.settings.APPLICATION_DETAILS_SETTINGS" to "package:${app.packageName}", page.action to page.dataString)
    }
}
