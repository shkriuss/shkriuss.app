package app.shkriuss.core.photos.files

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The document of **Save a copy**, behind the provider of a storage app that answers in its own way. */
@RunWith(RobolectricTestRunner::class)
class ChosenDocumentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var storageApp: StorageApp
    private val document = ChosenDocument(RuntimeEnvironment.getApplication().contentResolver, Uri.parse("content://$AUTHORITY/copy.jpg"))

    @Before
    fun startStorageApp() {
        storageApp = Robolectric.setupContentProvider(StorageApp::class.java, AUTHORITY)
        storageApp.file = temporary.newFile()
    }

    /** The end of a longer file would stay behind the copy. */
    @Test
    fun whatTheDocumentHeldIsCutOff() {
        storageApp.file.writeBytes(ByteArray(100) { 9 })

        document.open().use { it.write(byteArrayOf(1, 2, 3)) }

        assertArrayEquals(byteArrayOf(1, 2, 3), storageApp.file.readBytes())
    }

    @Test
    fun aDocumentIsEmptyOnlyIfItsProviderSaysSo() {
        storageApp.size = { 0L }
        assertTrue(document.isEmpty())

        val others: List<() -> Long?> = listOf({ 1L }, { null }, { throw IllegalStateException("The storage app failed") })
        others.forEach { size ->
            storageApp.size = size
            assertFalse(document.isEmpty())
        }
        storageApp.answers = false
        assertFalse(document.isEmpty())
    }

    /** The provider of a storage app, with one document. */
    class StorageApp : ContentProvider() {
        lateinit var file: File

        /** What it says of the size. */
        var size: () -> Long? = { file.length() }

        /** False for a provider that gives no answer at all. */
        var answers = true

        override fun onCreate(): Boolean = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))

        override fun query(uri: Uri, columns: Array<String>?, where: String?, arguments: Array<String>?, order: String?): Cursor? =
            if (answers) MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf<Any?>(size())) } else null

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, where: String?, arguments: Array<String>?): Int = 0

        override fun update(uri: Uri, values: ContentValues?, where: String?, arguments: Array<String>?): Int = 0
    }

    private companion object {
        const val AUTHORITY = "app.shkriuss.test.documents"
    }
}
