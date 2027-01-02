package app.shkriuss.core.backup

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.sqlite.SQLiteException
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLog

/**
 * Backups through the documents of the system file picker: [Backups]
 * reads and writes `content:` URIs with Android's content resolver, and
 * [BackupDocuments] makes the two intents (item 10 of "What the tests
 * must cover" in backup-format.md).
 *
 * The documents here are files behind a small content provider of the
 * test, so the way a document is opened is the real one.
 */
@RunWith(RobolectricTestRunner::class)
class BackupsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var keys: SoftwareKeysApp
    private lateinit var app: FakeApp
    private lateinit var stagingFolder: File
    private lateinit var backups: Backups
    private val clock = TestClock()

    @Before
    fun anAppWithKeysAndAPlaceForDocuments() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        TestDocuments.folder = temporary.newFolder()
        TestDocuments.modes.clear()
        TestDocuments.deleteAsked.clear()
        TestDocuments.refuseWriting = false
        TestDocuments.refusal = null
        TestDocuments.onWrite = null
        Robolectric.setupContentProvider(TestDocuments::class.java, AUTHORITY)

        keys = SoftwareKeysApp(temporary.newFolder(), WATER)
        keys.crypto.setup.storeDerivedKeys(keys.crypto.setup.createRecoveryKey())
        app = FakeApp(temporary.newFolder())
        stagingFolder = temporary.newFolder()
        backups = Backups(context.contentResolver, keys.crypto.backups, WATER, app, stagingFolder, clock, Dispatchers.IO)
    }

    private fun document(name: String): Uri = Uri.parse("content://$AUTHORITY/$name")

    private fun fileOf(name: String) = File(TestDocuments.folder, name)

    @Test
    fun aBackupIsWrittenToADocumentCheckedAndRestoredFromIt() = runBlocking {
        app.add(record(1), record(2, type = "file"))
        app.putFile(2, pattern(4_000))
        val before = app.snapshot()
        val picked = document("water-2026-11-12.shkbackup")

        val written = backups.export(picked)

        assertEquals(
            ExportResult.Written(records = 2, files = 1, filesLeftOut = 0, notDeleted = mapOf("note" to 1L, "file" to 1L), madeAt = clock.nowMillis),
            written,
        )
        val summary = BackupSummary(dataVersion = 1, madeAt = clock.nowMillis, records = 2, files = 1, notDeleted = mapOf("note" to 1L, "file" to 1L))
        assertEquals(CheckResult.Good(summary), backups.check(picked))
        assertTrue("the file read back is the one just written", (written as ExportResult.Written).isThe(summary))
        assertFalse("one made a millisecond later is not", written.isThe(summary.copy(madeAt = summary.madeAt + 1)))
        assertFalse("nor one with another count", written.isThe(summary.copy(notDeleted = mapOf("note" to 1L))))
        assertEquals("the check never restores", 0, app.restores)
        val (one, two) = TestIdSource.idNumber(1) to TestIdSource.idNumber(2)
        assertEquals(
            "the app's checks get every record and file of the backup, then its end",
            listOf("checker 1", "record $one", "record $two", "file $two 4000", "end"),
            app.checked,
        )

        app.records.clear()
        fileOf("water-2026-11-12.shkbackup").let { assertTrue(it.length() > 0) }
        assertEquals(RestoreResult.Restored(summary), backups.restore(picked, summary))
        assertEquals(before, app.snapshot())
        assertEquals(emptyList<String>(), stagingFolder.list().orEmpty().toList())
    }

    @Test
    fun aCheckAndARestoreTellHowMuchOfTheDocumentWasRead() = runBlocking {
        app.add(record(1), record(2, type = "file"))
        app.putFile(2, pattern(3 * BackupFormat.COPY_BUFFER))
        val picked = document("progress.shkbackup")
        val summary = ((backups.export(picked) as ExportResult.Written).let {
            BackupSummary(1, it.madeAt, it.records, it.files, it.notDeleted)
        })
        val length = fileOf("progress.shkbackup").length()
        val checking = mutableListOf<BackupProgress>()
        val restoring = mutableListOf<BackupProgress>()

        assertTrue(backups.check(picked) { checking += it } is CheckResult.Good)
        assertEquals(RestoreResult.Restored(summary), backups.restore(picked, summary) { restoring += it })

        assertEquals("before the app changes, it can be stopped no more", BackupProgress(length, length, canStop = false), restoring.removeAt(restoring.lastIndex))
        for ((what, told) in listOf("check" to checking, "restore" to restoring)) {
            assertEquals("$what: the total is the length of the document", setOf(length), told.map { it.total }.toSet())
            assertEquals("$what: all of it was read", length, told.last().done)
            assertTrue("$what: it only goes forward", told.zipWithNext().all { (before, after) -> after.done > before.done })
            assertTrue("$what: it is told on the way, not only at the end", told.size > 2)
            assertTrue("$what: and can be stopped", told.all { it.canStop })
        }
    }

    @Test
    fun writingOverALongerOldFileLeavesNothingOfIt() = runBlocking {
        val old = fileOf("old.shkbackup")
        old.writeBytes(pattern(50_000))
        app.add(record(1))

        backups.export(document("old.shkbackup"))

        assertEquals("the document is opened so that old content is cut off", listOf("wt"), TestDocuments.modes)
        assertTrue("the old end is gone", old.length() < 1_000)
        assertTrue(backups.check(document("old.shkbackup")) is CheckResult.Good)
    }

    @Test
    fun aDocumentThatIsNoBackupIsAnsweredAndNothingChanges() = runBlocking {
        fileOf("holiday.jpg").writeBytes(pattern(3_000))
        app.add(record(1))
        val before = app.snapshot()

        assertEquals(CheckResult.Refused(BackupAnswer.NotABackup), backups.check(document("holiday.jpg")))
        assertEquals(RestoreResult.Refused(BackupAnswer.NotABackup), backups.restore(document("holiday.jpg"), ANY_SUMMARY))
        assertEquals(before, app.snapshot())
        assertEquals(0, app.restores)
    }

    @Test
    fun aBackupThatFailsStaysWhereTheUserPickedItAndNothingLogsItsName() = runBlocking {
        app.add(record(1))
        val stop = IOException("The app could not list its files")
        app.failure = stop
        app.listsThatWork = 1
        val picked = document("failed.shkbackup")
        ShadowLog.clear()

        val thrown = runCatching { backups.export(picked) }.exceptionOrNull()

        // On its way out of the place where the writing runs, the test's coroutines may wrap the failure in a copy of itself.
        assertTrue("$thrown", thrown === stop || thrown?.cause === stop)
        assertEquals(stop.message, thrown?.message)
        val logged = ShadowLog.getLogs().filter { "failed.shkbackup" in it.msg.orEmpty() || "failed.shkbackup" in Log.getStackTraceString(it.throwable) }
        assertEquals(emptyList<ShadowLog.LogItem>(), logged)
        assertEquals("Never asked to delete: Android logs the storage app's error when a delete fails", emptyList<Uri>(), TestDocuments.deleteAsked)
        assertTrue("The unfinished file stays", fileOf("failed.shkbackup").exists())
        assertTrue("It is never taken for a backup", backups.check(picked) is CheckResult.Refused)
    }

    @Test
    fun aBackupWhoseKeysStopAfterItsDocumentOpenedStaysAndNothingLogsItsName() = runBlocking {
        app.add(record(1))
        val picked = document("locked.shkbackup")
        val header = BackupHeader.of(keys.crypto.backups.keyId(), WATER.value)
        // The phone locks once the document is open: the header is written, and then the stream's key cannot be opened.
        TestDocuments.onWrite = { keys.phoneLocked = true }
        ShadowLog.clear()

        assertEquals(ExportResult.NoKeysNow, backups.export(picked))

        val logged = ShadowLog.getLogs().filter { "locked.shkbackup" in it.msg.orEmpty() || "locked.shkbackup" in Log.getStackTraceString(it.throwable) }
        assertEquals(emptyList<ShadowLog.LogItem>(), logged)
        assertEquals("Never asked to delete: Android logs the storage app's error when a delete fails", emptyList<Uri>(), TestDocuments.deleteAsked)
        assertEquals("Only the header stays", header.bytes.size.toLong(), fileOf("locked.shkbackup").length())
        keys.phoneLocked = false
        assertTrue("It is never taken for a backup", backups.check(picked) is CheckResult.Refused)
    }

    @Test
    fun aBackupWhoseKeysCannotBeReadOnceItsDocumentIsOpenEndsWithThatAnswer() = runBlocking {
        app.add(record(1))
        val picked = document("unread.shkbackup")
        // The header is written, and then storage fails the read that says once more whether a backup may be made.
        TestDocuments.onWrite = { keys.keysetReadFails = { it == "record" } }

        assertEquals(ExportResult.NoKeysNow, backups.export(picked))

        keys.keysetReadFails = null
        assertTrue("It is never taken for a backup", backups.check(picked) is CheckResult.Refused)
    }

    @Test
    fun aBackupThatCannotBeMadeOpensNoDocument() = runBlocking {
        val noKeys = SoftwareKeysApp(temporary.newFolder(), WATER)
        val refusing = Backups(context.contentResolver, noKeys.crypto.backups, WATER, app, stagingFolder, clock, Dispatchers.IO)

        val result = refusing.export(document("never.shkbackup"))

        assertEquals(ExportResult.NotReady, result)
        assertEquals(emptyList<String>(), TestDocuments.modes)
        assertFalse(fileOf("never.shkbackup").exists())
    }

    @Test
    fun onlyAContentUriFromThePickerIsTaken() = runBlocking {
        val path = Uri.fromFile(fileOf("direct.shkbackup"))
        val web = Uri.parse("https://example.org/backup")

        for (other in listOf(path, web)) {
            assertTrue(runCatching { backups.export(other) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { backups.check(other) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { backups.restore(other, ANY_SUMMARY) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertFalse(fileOf("direct.shkbackup").exists())
    }

    @Test
    fun aDocumentThatIsNotThereIsAFailedReadAndNotAnAnswer() = runBlocking {
        val missing = document("missing.shkbackup")

        assertTrue(runCatching { backups.check(missing) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { backups.restore(missing, ANY_SUMMARY) }.exceptionOrNull() is IOException)
    }

    @Test
    fun aDocumentThatCannotBeOpenedForWritingKeepsWhatItHeld() = runBlocking {
        val old = fileOf("old.shkbackup")
        old.writeBytes(pattern(5_000))
        app.add(record(1))
        TestDocuments.refuseWriting = true

        val thrown = runCatching { backups.export(document("old.shkbackup")) }.exceptionOrNull()

        assertTrue("$thrown", thrown is IOException)
        assertEquals("nothing was cut off, so nothing is deleted", emptyList<Uri>(), TestDocuments.deleteAsked)
        assertTrue("the older backup in it is whole", old.readBytes().contentEquals(pattern(5_000)))
    }

    @Test
    fun aProviderThatThrowsIsAFailedReadOrWrite() = runBlocking {
        app.add(record(1))
        val picked = document("my-private-name.shkbackup")
        backups.export(picked)
        val summary = (backups.check(picked) as CheckResult.Good).backup
        val refusals = listOf(
            // A grant that was taken back.
            SecurityException("Permission Denial: reading content://$AUTHORITY/my-private-name.shkbackup"),
            // A provider that no longer knows the address.
            IllegalArgumentException("Unknown URI content://$AUTHORITY/my-private-name.shkbackup"),
        )

        for (refusal in refusals) {
            TestDocuments.refusal = refusal
            val failures = listOf(
                runCatching { backups.check(picked) }.exceptionOrNull(),
                runCatching { backups.restore(picked, summary) }.exceptionOrNull(),
                runCatching { backups.export(picked) }.exceptionOrNull(),
            )

            failures.forEach { failed ->
                assertTrue("${refusal.javaClass.simpleName}: $failed", failed is IOException)
                assertFalse("no URI, so no file name, in the message", failed?.message.orEmpty().contains("my-private-name"))
            }
        }
        assertEquals(0, app.restores)
        assertEquals("a document that could not be opened is not deleted", emptyList<Uri>(), TestDocuments.deleteAsked)
    }

    @Test
    fun aDatabaseThatFailsWhileABackupIsWrittenIsAFailedWrite() = runBlocking {
        app.add(record(1))
        app.failure = SQLiteException("disk I/O error")
        app.listsThatWork = 1
        val picked = document("failed.shkbackup")

        val thrown = runCatching { backups.export(picked) }.exceptionOrNull()

        // Each app answers a failed write, and only that: an SQLException would end it.
        assertTrue("$thrown", thrown is IOException)
        assertEquals(emptyList<Uri>(), TestDocuments.deleteAsked)
        assertTrue("The unfinished file stays", fileOf("failed.shkbackup").exists())
        assertTrue("It is never taken for a backup", backups.check(picked) is CheckResult.Refused)
    }

    @Test
    fun aDatabaseThatCannotBeReadLeavesTheOlderBackupInTheDocumentWhole() = runBlocking {
        app.add(record(1), record(2, type = "file"))
        app.putFile(2, pattern(4_000))
        val picked = document("water.shkbackup")
        backups.export(picked)
        val older = backups.check(picked)
        val bytes = fileOf("water.shkbackup").readBytes()
        TestDocuments.modes.clear()

        // The user picks the same file again, on the day the database cannot be read.
        app.failure = SQLiteException("database disk image is malformed")
        val thrown = runCatching { backups.export(picked) }.exceptionOrNull()

        assertTrue("$thrown", thrown is IOException)
        assertEquals("the document is not opened", emptyList<String>(), TestDocuments.modes)
        assertTrue("the older backup is as it was", fileOf("water.shkbackup").readBytes().contentEquals(bytes))
        assertTrue("$older", older is CheckResult.Good)
        assertEquals(older, backups.check(picked))
    }

    @Test
    fun aRestoreTakesOnlyTheBackupTheQuestionShowed() = runBlocking {
        val picked = document("synced.shkbackup")
        app.add(record(1))
        backups.export(picked)
        val shown = (backups.check(picked) as CheckResult.Good).backup
        // A storage app syncs a newer backup of the same app into the same document before the user taps Restore.
        app.add(record(2))
        clock.advanceBy(60_000)
        backups.export(picked)
        val now = (backups.check(picked) as CheckResult.Good).backup
        app.records.clear()

        assertEquals(RestoreResult.Changed(now), backups.restore(picked, shown))
        assertEquals("nothing was restored", 0, app.restores)
        assertEquals(emptyMap<String, String>(), app.snapshot())
        assertEquals(emptyList<String>(), stagingFolder.list().orEmpty().toList())

        assertEquals("asked again, the user restores what the question now shows", RestoreResult.Restored(now), backups.restore(picked, now))
        assertEquals(2, app.records.size)
    }

    @Test
    fun startDeletesWhatAStoppedRestoreLeft() {
        File(stagingFolder, "left").mkdirs()
        File(stagingFolder, "left/records").writeBytes(pattern(10))

        backups.start()

        assertEquals(emptyList<String>(), stagingFolder.list().orEmpty().toList())
    }

    @Test
    fun theSuggestedNameIsTheAppTheDateOnThePhoneAndTheEnding() {
        // 2026-11-12 at 21:00 UTC is already the 13th in Tbilisi.
        val evening = 1_794_517_200_000L

        assertEquals("water-2026-11-12.shkbackup", BackupDocuments.fileName(WATER, evening, ZoneId.of("UTC")))
        assertEquals("water-2026-11-13.shkbackup", BackupDocuments.fileName(WATER, evening, ZoneId.of("Asia/Tbilisi")))
    }

    @Test
    fun theTwoIntentsOpenTheSystemFilePicker() {
        val create = BackupDocuments.createIntent("water-2026-11-12.shkbackup")
        val open = BackupDocuments.openIntent()

        assertEquals(Intent.ACTION_CREATE_DOCUMENT, create.action)
        assertEquals(setOf(Intent.CATEGORY_OPENABLE), create.categories)
        assertEquals("application/octet-stream", create.type)
        assertEquals("water-2026-11-12.shkbackup", create.getStringExtra(Intent.EXTRA_TITLE))

        assertEquals(Intent.ACTION_OPEN_DOCUMENT, open.action)
        assertEquals(setOf(Intent.CATEGORY_OPENABLE), open.categories)
        assertEquals("*/*", open.type)
    }

    @Test
    fun theResultOfThePickerIsTheDocumentOrNothing() {
        val picked = document("picked.shkbackup")

        assertEquals(picked, BackupDocuments.uriOf(Activity.RESULT_OK, Intent().setData(picked), context))
        assertNull("the user left the picker", BackupDocuments.uriOf(Activity.RESULT_CANCELED, Intent().setData(picked), context))
        assertNull(BackupDocuments.uriOf(Activity.RESULT_OK, null, context))
        assertNull(BackupDocuments.uriOf(Activity.RESULT_OK, Intent(), context))
    }

    @Test
    fun anAppPosingAsThePickerCannotHandTheAppItsOwnFiles() {
        val database = Uri.fromFile(context.getDatabasePath("water.db"))
        val ownProvider = Uri.parse("content://${context.packageName}.own/water.db")
        val ownProviderOfAUser = Uri.parse("content://0@${context.packageName}.own/water.db")
        org.robolectric.Shadows.shadowOf(context.packageManager).addOrUpdateProvider(
            android.content.pm.ProviderInfo().apply {
                authority = "${context.packageName}.own"
                packageName = context.packageName
                name = "Own"
            },
        )
        val document = document("picked.shkbackup")
        // A document of another app in another profile, such as a work profile, named with its user.
        val documentOfAProfile = Uri.parse("content://10@$AUTHORITY/picked.shkbackup")

        for (own in listOf(database, ownProvider, ownProviderOfAUser)) {
            assertNull("$own is never taken", BackupDocuments.uriOf(Activity.RESULT_OK, Intent().setData(own), context))
        }
        assertEquals(document, BackupDocuments.uriOf(Activity.RESULT_OK, Intent().setData(document), context))
        assertEquals(documentOfAProfile, BackupDocuments.uriOf(Activity.RESULT_OK, Intent().setData(documentOfAProfile), context))
    }

    /**
     * The documents of the test: one file per URI, in a folder. It opens a
     * file in the mode it is asked for. When Android's own call for deleting
     * a document arrives, it counts it and fails with the file's path in its
     * message, as Android's storage app does when a delete fails.
     */
    class TestDocuments : ContentProvider() {
        override fun onCreate(): Boolean = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            refusal?.let { throw it }
            if (mode != "r" && refuseWriting) throw FileNotFoundException("This place cannot be written now")
            if (mode != "r") modes += mode
            if (mode != "r") onWrite?.invoke()
            return ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.parseMode(mode))
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            if (method != DELETE_DOCUMENT) return null
            val document = checkNotNull(extras?.getParcelable(DOCUMENT_URI, Uri::class.java))
            deleteAsked += document
            throw IllegalStateException("Failed to delete ${fileOf(document)}")
        }

        override fun getType(uri: Uri): String? = null

        override fun query(uri: Uri, columns: Array<String>?, where: String?, arguments: Array<String>?, order: String?): Cursor? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, where: String?, arguments: Array<String>?): Int = 0

        override fun update(uri: Uri, values: ContentValues?, where: String?, arguments: Array<String>?): Int = 0

        private fun fileOf(uri: Uri) = File(folder, uri.lastPathSegment ?: error("no name"))

        companion object {
            lateinit var folder: File

            /** The modes documents were opened for writing in. */
            val modes = mutableListOf<String>()

            /** The documents that Android's call asked to delete. */
            val deleteAsked = mutableListOf<Uri>()

            /** True to refuse every open for writing, as a place that cannot be written now does. */
            var refuseWriting = false

            /** A refusal to throw at every open, as a provider whose grant was taken back, or that does not know the address, does. */
            var refusal: RuntimeException? = null

            /** Runs each time a document is opened for writing. */
            var onWrite: (() -> Unit)? = null

            /** How `DocumentsContract.deleteDocument` reaches a provider. */
            private const val DELETE_DOCUMENT = "android:deleteDocument"
            private const val DOCUMENT_URI = "uri"
        }
    }

    private companion object {
        const val AUTHORITY = "app.shkriuss.core.backup.test.documents"

        /** A summary for a restore that is refused or fails before any summary is compared. */
        val ANY_SUMMARY = BackupSummary(dataVersion = 1, madeAt = 0L, records = 0, files = 0, notDeleted = emptyMap())
    }
}
