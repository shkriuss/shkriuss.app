package app.shkriuss.core.backup

import android.content.ContentResolver
import android.database.SQLException
import android.net.Uri
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BackupCrypto
import app.shkriuss.core.data.Clock
import java.io.File
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * Backup and restore of one app. An app builds one, at start, from its
 * own [BackupContent] and the [BackupCrypto] of its `ShkCrypto`.
 *
 * A backup enters and leaves the app only through the system file picker:
 * every function here takes the `content:` URI the picker gave
 * ([BackupDocuments]), and nothing else. The app needs no permission.
 *
 * The format, the checks and their order are in
 * docs/architecture/backup-format.md.
 *
 * [appName] is the name the app's `ShkCrypto` was made with.
 * [stagingFolder] is a folder inside the app's private storage that only
 * this class uses, and not the cache folder. [io] is where the reading and
 * writing runs, for example `Dispatchers.IO`.
 *
 * Each of the three calls can tell a `progress` how far it has come
 * ([BackupProgress]). It is called on [io], often, and must return at
 * once.
 */
class Backups(
    private val resolver: ContentResolver,
    crypto: BackupCrypto,
    appName: AppName,
    content: BackupContent,
    stagingFolder: File,
    clock: Clock,
    private val io: CoroutineContext,
    /** In an app with large files, the room that a restore needs. */
    private val large: LargeFiles? = null,
) {
    private val staging = BackupStaging(stagingFolder)
    private val engine = BackupEngine(crypto, appName, content, staging, clock)

    /**
     * Call once when the app starts, beside `ShkCrypto.start()`. It
     * deletes what a restore left in the staging folder when the app
     * stopped in the middle of it.
     */
    fun start() = staging.clear()

    /**
     * Writes a backup of the app into the document [to]. Old content of
     * the document is cut off.
     *
     * If no backup is made, by a result or by a failure, the document
     * stays as the writing left it. It has no End entry, so it is never
     * taken for a backup. Nothing here deletes it: when a delete fails,
     * Android writes the storage app's error to the phone's log from the
     * app's own process, and that error names the file the user chose
     * (hard rule 10). A write that fails throws its [IOException]. So does
     * a read of the app's records that fails with an [SQLException], as on
     * a disk that refuses: an app that answers a failed write ends that
     * backup as it ends any other.
     *
     * The app's records are read once before the document is opened. If
     * that fails, or the document cannot be opened for writing, it is left
     * as it was: nothing of it was cut off, so an older backup in it is
     * still whole.
     *
     * [opens] is called right before the document is opened. From then on
     * an older backup in it is gone. If it throws, the document is not
     * opened.
     *
     * [progress] is told the bytes of the files written so far, out of the
     * total the app gave (`BackupSink.fileBytes`).
     */
    suspend fun export(to: Uri, opens: () -> Unit = {}, progress: (BackupProgress) -> Unit = {}): ExportResult = withContext(io) {
        requireFromPicker(to)
        try {
            engine.write(progress) {
                opens()
                providerCall { resolver.openOutputStream(to, WRITE_AND_CUT) }
                    ?: throw IOException("The document cannot be opened for writing")
            }
        } catch (_: SQLException) {
            // Every app answers a failed write. An SQLException would end it instead.
            throw IOException("The app's records could not be read")
        }
    }

    /**
     * Reads the backup in the document [from] to its end and checks
     * everything a restore checks: that it is whole, of this app, opened
     * by a key that is here, of a form and data version this app reads,
     * and that the app's own checks ([BackupContent.checker]) take every
     * record and file in it. It stores nothing and changes nothing. So a
     * backup that cannot be restored is found on the day it is made.
     *
     * A read of the document that fails throws its [IOException]. What
     * the app's own checks throw passes through, as at a restore, once
     * the whole document was read and found good.
     *
     * [progress] is told the bytes of the document read so far, out of its
     * length when its provider tells it.
     *
     * With [forRestore], an app with large files then also finds out
     * whether the phone has room for a restore. A backup that is good and
     * does not fit throws [NotEnoughRoomException]. One that is not good
     * never does: without room too, this is how the user learns that an
     * older backup is cut or damaged.
     */
    suspend fun check(from: Uri, forRestore: Boolean = false, progress: (BackupProgress) -> Unit = {}): CheckResult = withContext(io) {
        requireFromPicker(from)
        open(from, progress).use { document ->
            engine.check(document.buffered()).also { if (forRestore && it is CheckResult.Good) requireRoomFor(it.backup, document.total) }
        }
    }

    /**
     * Restores the backup in the document [from], if it is still the
     * backup [shown]: the summary that [check] gave and the question
     * before the restore showed. Nothing in the app changes until the
     * whole document was read and checked. If the document now holds
     * another backup, for example because a storage app synced a newer
     * file between the question and the restore, nothing changes and the
     * answer is [RestoreResult.Changed], so the app can ask again. That
     * backup has passed everything [check] checks, the app's own checks
     * ([BackupContent.checker]) too.
     *
     * In an app with large files, a document that says its length and does
     * not fit on the phone is not read at all: the answer is
     * [RestoreResult.NotEnoughRoom], and only another [check] can say what
     * the document holds now.
     *
     * A read of the document that fails throws its [IOException]. Staging
     * that cannot be written throws [BackupStagingException]. What the
     * app's own [BackupContent.checker] and [BackupContent.restore] throw
     * passes through.
     *
     * [progress] is told the bytes of the document read so far, out of its
     * length when its provider tells it. When all of it is read, the app's
     * own [BackupContent.restore] still runs.
     */
    suspend fun restore(from: Uri, shown: BackupSummary, progress: (BackupProgress) -> Unit = {}): RestoreResult = withContext(io) {
        requireFromPicker(from)
        open(from, progress).use { document ->
            if (missingFor(document.total) > 0) RestoreResult.NotEnoughRoom
            else engine.restore(document.buffered(), shown, changes = document::ends)
        }
    }

    /** Throws if the [length] bytes of [backup], which is good, do not fit on the phone. */
    private fun requireRoomFor(backup: BackupSummary, length: Long?) {
        val missing = missingFor(length)
        if (missing > 0) throw NotEnoughRoomException(missing, backup)
    }

    /** How many bytes must still be freed for a document of [length] bytes. One that does not say its length is read until the room ends. */
    private fun missingFor(length: Long?): Long = if (length == null || large == null) 0 else large.missingFor(length)

    /**
     * Opens [document] for reading, as `ContentResolver.openInputStream`
     * does, and counts the bytes read for [progress]. The total is the
     * length of the document that its provider tells, or of the file
     * behind it; a provider that streams the document tells none.
     */
    private fun open(document: Uri, progress: (BackupProgress) -> Unit): CountingInput {
        val descriptor = providerCall { resolver.openAssetFileDescriptor(document, READ) }
            ?: throw IOException("The document cannot be opened for reading")
        val total = try {
            descriptor.length.takeIf { it >= 0 }
        } catch (_: RuntimeException) {
            // A descriptor that cannot say its length: the progress has no total.
            null
        }
        val input = try {
            descriptor.createInputStream()
        } catch (failed: IOException) {
            runCatching { descriptor.close() }
            throw failed
        }
        return CountingInput(input, total, progress)
    }

    /**
     * Opens a document through its provider. A provider that throws, for
     * example a [SecurityException] because its grant was taken back, or
     * an [IllegalArgumentException] for an address it does not know, is a
     * failed read or write like any other, so it never ends the app. The
     * new exception carries no message of the provider's, which can name
     * the document's URI and so the file name the user chose (hard rule
     * 10).
     */
    private fun <T> providerCall(open: () -> T): T = try {
        open()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: RuntimeException) {
        throw IOException("The document cannot be opened")
    }

    private fun requireFromPicker(document: Uri) {
        require(document.scheme == ContentResolver.SCHEME_CONTENT) {
            "A backup is read and written only through a content URI of the system file picker"
        }
    }

    private companion object {
        /** Write, and cut off what the document held before. Without it a longer old file would keep its end. */
        const val WRITE_AND_CUT = "wt"

        /** Read only. */
        const val READ = "r"
    }
}
