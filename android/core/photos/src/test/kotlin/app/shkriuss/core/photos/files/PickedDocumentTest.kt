package app.shkriuss.core.photos.files

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLog

/** A document of the "open document" screen, behind the provider of a storage app that answers in its own way. */
@RunWith(RobolectricTestRunner::class)
class PickedDocumentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var storageApp: StorageApp
    private val document = PickedDocument(RuntimeEnvironment.getApplication().contentResolver, Uri.parse("content://$AUTHORITY/secret-name.pdf"))

    @Before
    fun startStorageApp() {
        storageApp = Robolectric.setupContentProvider(StorageApp::class.java, AUTHORITY)
        storageApp.file = temporary.newFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }
    }

    private fun facts() = document.facts(CancellationSignal())

    private fun PickedFacts.all() = listOf(name, mimeType, size, modifiedAt)

    @Test
    fun itSaysWhatItsProviderSays() {
        storageApp.answer = mapOf(NAME to "Trip.pdf", TYPE to "application/pdf", SIZE to 2_400_000_123L, MODIFIED to 1_794_821_400_000L)
        assertEquals(listOf("Trip.pdf", "application/pdf", 2_400_000_123L, 1_794_821_400_000L), facts().all())
    }

    @Test
    fun whatAProviderDoesNotSayIsNotMadeUp() {
        val nothing = listOf<Any?>(null, null, null, null)
        storageApp.answer = emptyMap()
        assertEquals("It knows none of the columns", nothing, facts().all())
        storageApp.answer = mapOf(NAME to null, TYPE to null, SIZE to null, MODIFIED to null)
        assertEquals("It does not know them of this file", nothing, facts().all())
        storageApp.answer = mapOf(SIZE to -1L)
        assertNull("A size that is none", facts().size)
        storageApp.answer = null
        assertEquals("It gives no answer", nothing, facts().all())
        storageApp.failure = IllegalStateException("The storage app failed")
        assertEquals("It fails", nothing, facts().all())
    }

    @Test
    fun aStopEndsTheQuestion() {
        storageApp.answer = mapOf(NAME to "Trip.pdf")
        val stop = CancellationSignal().apply { cancel() }
        assertNull(document.facts(stop).name)
        assertThrows(RuntimeException::class.java) { document.open(stop) }
    }

    @Test
    fun itsBytesAreRead() {
        assertArrayEquals(byteArrayOf(1, 2, 3), document.open(CancellationSignal()).use { it.readBytes() })
        storageApp.file.delete()
        assertThrows(IOException::class.java) { document.open(CancellationSignal()) }
    }

    /** The address of a document can hold its name (hard rule 10). */
    @Test
    fun nothingLogsItsAddress() {
        storageApp.failure = IllegalStateException("The storage app failed")
        facts()
        storageApp.file.delete()
        assertThrows(IOException::class.java) { document.open(CancellationSignal()) }
        val lines = ShadowLog.getLogs().filter { "secret-name" in "${it.msg} ${android.util.Log.getStackTraceString(it.throwable)}" }
        assertTrue("$lines", lines.isEmpty())
    }

    /** The provider of a storage app, with one document. */
    class StorageApp : ContentProvider() {
        lateinit var file: File

        /** What it says of the document, by column. Null for a provider that gives no answer at all. */
        var answer: Map<String, Any?>? = emptyMap()

        /** What it fails with when it is asked about the document. */
        var failure: RuntimeException? = null

        override fun onCreate(): Boolean = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))

        override fun query(uri: Uri, columns: Array<String>?, where: String?, arguments: Array<String>?, order: String?, stop: CancellationSignal?): Cursor? {
            checkNotNull(stop) { "It could not be stopped" }.throwIfCanceled()
            return query(uri, columns, where, arguments, order)
        }

        override fun query(uri: Uri, columns: Array<String>?, where: String?, arguments: Array<String>?, order: String?): Cursor? {
            failure?.let { throw it }
            return answer?.let { known -> MatrixCursor(known.keys.toTypedArray()).apply { addRow(known.values.toTypedArray()) } }
        }

        /** Android writes the address to the log if this fails, which these tests do not see: so nothing may ask for it. */
        override fun getType(uri: Uri): String = error("The type was asked for by itself")

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, where: String?, arguments: Array<String>?): Int = 0

        override fun update(uri: Uri, values: ContentValues?, where: String?, arguments: Array<String>?): Int = 0
    }

    private companion object {
        const val AUTHORITY = "app.shkriuss.test.documents"
        const val NAME = OpenableColumns.DISPLAY_NAME
        const val TYPE = DocumentsContract.Document.COLUMN_MIME_TYPE
        const val SIZE = OpenableColumns.SIZE
        const val MODIFIED = DocumentsContract.Document.COLUMN_LAST_MODIFIED
    }
}
