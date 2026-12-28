package app.shkriuss.core.photos

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The three system screens that an app starts for its photos, and what it
 * takes from their answers (docs/apps/meals/spec.md, "Taking a photo",
 * "Choosing photos" and "Saving a copy"): only documents of another app's
 * provider, never a file path and never a provider of the app's own.
 */
@RunWith(RobolectricTestRunner::class)
class PhotoIntentsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** A provider of the test app itself, as the camera provider is an app's own. */
    private val ownAuthority get() = app.packageName + ".camera"

    @Before
    fun theAppHasItsOwnProvider() {
        shadowOf(app.packageManager).addOrUpdateProvider(
            ProviderInfo().apply {
                authority = ownAuthority
                packageName = app.packageName
                name = CameraProvider::class.java.name
            },
        )
    }

    @Test
    fun theCameraWritesIntoTheCaptureFileWithReadAndWriteGrantedForThatAddressOnly() {
        val capture = Uri.parse("content://$ownAuthority/capture.jpg")
        val intent = PhotoIntents.takeIntent(capture)

        assertEquals(MediaStore.ACTION_IMAGE_CAPTURE, intent.action)
        @Suppress("DEPRECATION")
        assertEquals(capture, intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT))
        // The grant goes with the clip: Android grants each address of the clip, and only those.
        val clip: ClipData = checkNotNull(intent.clipData)
        assertEquals(1, clip.itemCount)
        assertEquals(capture, clip.getItemAt(0).uri)
        val grants = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        assertEquals(grants, intent.flags and grants)
        assertEquals("Never a lasting grant", 0, intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        assertNull("Android's camera, whatever app takes it", intent.component)
    }

    @Test
    fun thePickerAsksForAtMostTheFreePlacesAndForOneLeavesTheMaximumOut() {
        val four = PhotoIntents.chooseIntent(4, MOST)
        assertEquals(MediaStore.ACTION_PICK_IMAGES, four.action)
        assertEquals("image/*", four.type)
        assertEquals(4, four.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        assertEquals(2, PhotoIntents.chooseIntent(2, MOST).getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        assertEquals("Never more than a record holds", MOST, PhotoIntents.chooseIntent(MOST + 1, MOST).getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        // Android refuses a maximum of 1: without it, the picker takes one photo.
        assertFalse(PhotoIntents.chooseIntent(1, MOST).hasExtra(MediaStore.EXTRA_PICK_IMAGES_MAX))
        assertNull("Android's own picker, never that of Google Play services", four.component)
        assertNull(four.`package`)
    }

    @Test
    fun onlyPickedDocumentsOfAnotherAppAreTakenInThePickedOrder() {
        val first = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/1")
        val second = Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/2")
        val own = Uri.parse("content://$ownAuthority/capture.jpg")
        val ownOfAUser = Uri.parse("content://0@$ownAuthority/capture.jpg")
        val path = Uri.parse("file:///data/data/${app.packageName}/files/photos/x")
        val clip = ClipData.newRawUri("", second).apply {
            addItem(ClipData.Item(own))
            addItem(ClipData.Item(first))
            addItem(ClipData.Item(ownOfAUser))
            addItem(ClipData.Item(path))
        }
        val answer = Intent().apply { clipData = clip }

        assertEquals(listOf(second, first), PhotoIntents.pickedOf(Activity.RESULT_OK, answer, app, MOST))
        assertEquals("One photo, as data", listOf(first), PhotoIntents.pickedOf(Activity.RESULT_OK, Intent().setData(first), app, MOST))
        assertEquals("Left the picker", emptyList<Uri>(), PhotoIntents.pickedOf(Activity.RESULT_CANCELED, answer, app, MOST))
        assertEquals(emptyList<Uri>(), PhotoIntents.pickedOf(Activity.RESULT_OK, null, app, MOST))
    }

    @Test
    fun onlyAsManyOfAnAnswerAreLookedAtAsARecordHolds() {
        val picked = List(1_000) { Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/$it") }
        val clip = ClipData.newRawUri("", picked.first()).apply { picked.drop(1).forEach { addItem(ClipData.Item(it)) } }

        assertEquals(picked.take(4), PhotoIntents.pickedOf(Activity.RESULT_OK, Intent().apply { clipData = clip }, app, MOST))
    }

    @Test
    fun aCopyIsAJpegWithItsNameAndIsWrittenOnlyIntoADocumentOfAnotherApp() {
        val intent = PhotoIntents.copyIntent("meal-2026-12-16-1305-2.jpg")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("image/jpeg", intent.type)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("meal-2026-12-16-1305-2.jpg", intent.getStringExtra(Intent.EXTRA_TITLE))

        val document = Uri.parse("content://com.android.externalstorage.documents/document/primary%3Ameal.jpg")
        assertEquals(document, PhotoIntents.chosenOf(Activity.RESULT_OK, Intent().setData(document), app))
        assertNull(PhotoIntents.chosenOf(Activity.RESULT_CANCELED, Intent().setData(document), app))
        assertNull(PhotoIntents.chosenOf(Activity.RESULT_OK, Intent().setData(Uri.parse("content://$ownAuthority/capture.jpg")), app))
        assertNull(PhotoIntents.chosenOf(Activity.RESULT_OK, Intent().setData(Uri.parse("file:///sdcard/meal.jpg")), app))
    }

    private companion object {
        /** The most photos of one record, as Meals has it. */
        const val MOST = 4
    }
}
