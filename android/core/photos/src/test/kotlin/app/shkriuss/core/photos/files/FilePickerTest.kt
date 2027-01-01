package app.shkriuss.core.photos.files

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What an app asks Android's picker for, and that it takes only documents of other apps from it ("Adding a file", point 1, in docs/architecture/large-files.md). */
@RunWith(RobolectricTestRunner::class)
class FilePickerTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val own = "${context.packageName}.keeper"

    @Before
    fun theAppHasItsOwnProvider() {
        shadowOf(context.packageManager).addOrUpdateProvider(
            ProviderInfo().apply {
                authority = own
                packageName = context.packageName
                name = "Keeper"
            },
        )
    }

    private fun answer(vararg addresses: String) = Intent().apply {
        clipData = ClipData.newRawUri("", Uri.parse(addresses.first())).also { clip -> addresses.drop(1).forEach { clip.addItem(ClipData.Item(Uri.parse(it))) } }
    }

    /** The addresses of the files that the app takes of [data]. */
    private fun picked(data: Intent?, resultCode: Int = Activity.RESULT_OK): List<String> {
        val count = FilePicker.filesOf(resultCode, data, context, MOST).files.size
        if (count == 0) return emptyList()
        return FilePicker.documentsOf(FilePicker.addressesOf(checkNotNull(data)), context).map { it.toString() }.also { assertEquals(it.size, count) }
    }

    @Test
    fun itAsksForFilesOfAnyTypeAndKeepsNoLastingPermission() {
        val intent = FilePicker.intent(listOf("*/*"))
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertEquals("*/*", intent.type)
        assertTrue(intent.hasCategory(Intent.CATEGORY_OPENABLE) && intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertEquals(0, intent.flags)
        assertNull("Android's own screen, whatever app offers the files", intent.component)
        assertNull(intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
    }

    @Test
    fun itAsksForTheTypesOfTheApp() {
        assertEquals("image/*", FilePicker.intent(listOf("image/*")).type)
        val both = FilePicker.intent(listOf("image/*", "video/*"))
        assertEquals("Android asks for any type beside a list", "*/*", both.type)
        assertArrayEquals(arrayOf("image/*", "video/*"), both.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
    }

    @Test
    fun severalComeInTheClipAndOneInTheData() {
        val one = "content://downloads/document/1"
        val two = "content://downloads/document/2"
        assertEquals(listOf(two, one), picked(answer(two, one)))
        assertEquals(listOf(one), picked(Intent().setData(Uri.parse(one))))
        assertEquals("Not twice, when the picker fills both", listOf(one), picked(answer(one).setData(Uri.parse(one))))
        assertEquals(emptyList<String>(), picked(answer(one), Activity.RESULT_CANCELED))
        assertEquals(emptyList<String>(), picked(null))
        assertEquals(emptyList<String>(), picked(Intent()))
    }

    /** An app that poses as the picker could else make this one read its own database or keys. */
    @Test
    fun nothingOfTheAppItselfIsTaken() {
        val other = "content://0@downloads/document/1"
        val refused = arrayOf("file:///data/data/app.shkriuss.test/databases/test.db", "content://$own/1", "content://10@$own/1", "content:///1", "android.resource://$own/1")
        assertEquals(listOf(other), picked(answer(*refused, other)))
        refused.forEach { assertEquals(it, emptyList<String>(), picked(Intent().setData(Uri.parse(it)))) }
    }

    @Test
    fun noMoreFilesAreLookedAtThanTheAppTakes() {
        val pick = FilePicker.filesOf(Activity.RESULT_OK, answer(*Array(1_200) { "content://p$it/$it" }), context, MOST)
        assertEquals(listOf(1_000, 200), listOf(pick.files.size, pick.tooMany))
        listOf(1, 1_000).forEach { count ->
            assertEquals("$count", 0, FilePicker.filesOf(Activity.RESULT_OK, answer(*Array(count) { "content://downloads/$it" }), context, MOST).tooMany)
        }
    }

    @Test
    fun aClipWithoutAddressesIsNoAnswer() {
        assertEquals(emptyList<String>(), picked(Intent().apply { clipData = ClipData.newPlainText("", "words") }))
    }

    private companion object {
        const val MOST = 1_000
    }
}
