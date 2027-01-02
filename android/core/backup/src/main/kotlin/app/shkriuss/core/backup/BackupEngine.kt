package app.shkriuss.core.backup

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BackupCrypto
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.data.Clock
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Writes, checks and restores a backup on plain streams, in the order
 * docs/architecture/backup-format.md gives. [Backups] puts the system file
 * picker's documents around it.
 *
 * It adds no cryptography. The stream comes from [crypto], with the backup
 * header as its context.
 */
internal class BackupEngine(
    private val crypto: BackupCrypto,
    private val appName: AppName,
    private val content: BackupContent,
    private val staging: BackupStaging,
    private val clock: Clock,
) {
    init {
        require(BackupFormat.isAppName(appName.value)) { "The app name does not fit into a backup header" }
    }

    /**
     * Writes a backup. [open] is called only when a backup can be made,
     * and gives the place to write to, which is closed here. If this
     * throws, or the result is not [ExportResult.Written], what was
     * written is not a backup and never passes a check. [progress] is told
     * the bytes of the files written so far ([BackupProgress]).
     *
     * The app lists its records and files twice: once to nowhere, before
     * [open] is called, and then into the backup. [open] may empty an
     * older backup, so records that cannot be read must be found before.
     */
    suspend fun write(progress: (BackupProgress) -> Unit = {}, open: () -> OutputStream): ExportResult {
        if (!crypto.mayMakeBackup()) return ExportResult.NotReady
        content.list(Nowhere)
        val header = try {
            BackupHeader.of(crypto.keyId(), appName.value)
        } catch (_: BlobException) {
            return ExportResult.NoKeysNow
        }

        val document = open()
        var whole = false
        try {
            document.write(header.bytes)
            val encrypting = try {
                crypto.encryptingStream(header.bytes, document)
            } catch (_: BlobException) {
                return ExportResult.NoKeysNow
            }
            val body = DataOutputStream(BufferedOutputStream(encrypting, BackupFormat.COPY_BUFFER))
            val writer = BackupWriter(body, progress)
            val madeAt = clock.nowMillis()
            writer.manifest(content.dataVersion, madeAt)
            content.list(writer)
            writer.end()
            // Closing writes the last segment. Only now is the stream whole.
            body.close()
            whole = true
            return ExportResult.Written(writer.records, writer.files, writer.filesLeftOut, writer.notDeleted, madeAt)
        } finally {
            // A backup that failed is left cut: its stream is never closed as a whole one.
            if (!whole) runCatching { document.close() }
        }
    }

    /**
     * Checks the backup in [input] as a restore would, the app's own
     * checks of what each record and file holds too, and changes nothing.
     * What those checks throw passes through, as at a restore, but only
     * once the whole file was read and found good. [isOurs] is called once
     * the header says that the backup is of this app and its key is here,
     * before anything else is read. What it throws passes through.
     */
    suspend fun check(input: InputStream, isOurs: () -> Unit = {}): CheckResult {
        val sink = CheckingSink(content)
        val summary = try {
            read(input, sink, isOurs)
        } catch (refused: BackupRefused) {
            return CheckResult.Refused(refused.answer)
        }
        sink.finish()
        return CheckResult.Good(summary)
    }

    /**
     * Restores the backup in [input]. The whole of it is read, checked and
     * put aside first. Only then does the app's own code get it. With
     * [shown], it does so only if the backup is still the one [shown]
     * describes. Otherwise nothing changes, and the answer is
     * [RestoreResult.Changed] with what the file holds now, once the app's
     * own checks took all of it, as at a [check]. What they throw passes
     * through. [isOurs] is called as in [check], and [changes] right before
     * the app's own code gets the backup: if it throws, nothing changes.
     */
    suspend fun restore(
        input: InputStream,
        shown: BackupSummary? = null,
        isOurs: () -> Unit = {},
        changes: () -> Unit = {},
    ): RestoreResult {
        val staged = StagingOnDemand(staging)
        try {
            val summary = try {
                read(input, staged, isOurs)
            } catch (refused: BackupRefused) {
                return RestoreResult.Refused(refused.answer)
            }
            if (shown != null && summary != shown) {
                // The app asks again about this backup, so it must have passed the whole check.
                checkWithTheApp(staged.finish().checked(summary))
                return RestoreResult.Changed(summary)
            }
            val checked = staged.finish().checked(summary)
            changes()
            content.restore(checked)
            return RestoreResult.Restored(summary)
        } finally {
            staged.delete()
        }
    }

    /**
     * Gives a backup that was read whole and put aside to the app's own
     * checks, in the order of the file, as [check] does while it reads.
     * What they throw passes through. They write nothing.
     */
    private suspend fun checkWithTheApp(backup: CheckedBackup) {
        val checker = content.checker(backup.dataVersion)
        backup.forEachRecord { checker.record(it) }
        backup.forEachFile { checker.file(it.id, it.length) }
        checker.end()
    }

    /**
     * Reads a backup to its end into [sink] and checks every rule. Throws
     * [BackupRefused] with the answer of the first rule that does not
     * hold. A read of [input] that fails stays the failure it was.
     */
    private suspend fun read(input: InputStream, sink: BodySink, isOurs: () -> Unit): BackupSummary {
        val header = BackupHeader.read(input)
        if (header.appName != appName.value) throw BackupRefused(BackupAnswer.OtherApp(header.appName))
        val hasKey = try {
            crypto.hasKey(header.keyId)
        } catch (_: BlobException) {
            throw BackupRefused(BackupAnswer.NoKeysNow)
        }
        if (!hasKey) throw BackupRefused(BackupAnswer.OtherRecoveryKey(header.keyId))
        isOurs()

        return try {
            val body = crypto.decryptingStream(header.bytes, input).buffered(BackupFormat.COPY_BUFFER)
            BackupReader(body, content.dataVersion).read(sink)
        } catch (refused: BlobException) {
            throw BackupRefused(answerOf(refused.answer))
        }
    }

    /**
     * What an answer of `core/crypto` about the stream means for the
     * backup. After a good backup header, a stream that is not a backup
     * stream is a damaged file.
     */
    private fun answerOf(answer: BlobAnswer): BackupAnswer = when (answer) {
        BlobAnswer.MADE_BY_A_NEWER_VERSION -> BackupAnswer.NewerVersion
        BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW -> BackupAnswer.NoKeysNow
        BlobAnswer.NOT_ONE_OF_OURS,
        BlobAnswer.WRONG_KIND,
        BlobAnswer.NEEDS_ANOTHER_RECOVERY_KEY,
        BlobAnswer.DAMAGED_OR_CHANGED,
        -> BackupAnswer.Damaged
    }

    /** Where the app lists for the first time: only a failure to list counts, so nothing of a file is read. */
    private object Nowhere : BackupSink {
        override suspend fun record(record: BackupRecord) = Unit

        override suspend fun file(id: String, length: Long, content: InputStream) = Unit

        override fun filesLeftOut(count: Long) = Unit
    }
}
