package app.shkriuss.core.backup

import java.io.InputStream
import kotlinx.coroutines.CancellationException

/**
 * Where a reader puts what it reads from the body of a backup: into the
 * staging folder for a restore, to the app's own checks for a check.
 * Nothing here is the app's own data yet.
 */
internal interface BodySink {
    /**
     * Takes the data version of the backup, right after its Manifest and
     * before the first record. It is never above the app's own: a newer
     * backup is refused before this.
     */
    fun manifest(dataVersion: Int) = Unit

    fun record(record: BackupRecord)

    /** Takes the file with the ID [id]. [content] ends after the file's last byte. */
    suspend fun file(id: String, content: BoundedInput)
}

/**
 * Reads the body for a check and keeps nothing of it. It gives each
 * record, and each file's ID and length, to the app's own checks
 * ([BackupContent.checker]), and never reads a file's stream for them.
 *
 * The first thing those checks throw is kept, not thrown, and they are
 * not called again. So the reader still reads the file to its end, and an
 * answer about the file itself, such as a damaged one, comes first, as at
 * a restore. [finish] throws what was kept.
 */
internal class CheckingSink(private val content: BackupContent) : BodySink {
    private var checker: BackupChecker? = null
    private var refused: Exception? = null

    override fun manifest(dataVersion: Int) = checking { checker = content.checker(dataVersion) }

    override fun record(record: BackupRecord) = checking { checker().record(record) }

    override suspend fun file(id: String, content: BoundedInput) = checking { checker().file(id, content.length) }

    /**
     * Called once the reader has read the whole body and found it good.
     * Throws what the app's checks threw. Otherwise it gives them the end
     * of the backup, and what they throw then passes through.
     */
    fun finish() {
        refused?.let { throw it }
        checker().end()
    }

    private fun checker(): BackupChecker = checkNotNull(checker) { "The Manifest gives the checker" }

    private inline fun checking(check: () -> Unit) {
        if (refused != null) return
        try {
            check()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failed: Exception) {
            refused = failed
        }
    }
}

/**
 * Reads the body of a backup from the decrypted stream and checks every
 * rule of "What a reader refuses in the body" in
 * docs/architecture/backup-format.md. It stops with [BackupRefused] at the
 * first rule that does not hold. It never guesses.
 *
 * [newestDataVersion] is the app's own data version. A backup with a
 * higher one is refused right after the Manifest, before any record or
 * file is read.
 */
internal class BackupReader(input: InputStream, private val newestDataVersion: Int) {
    private val body = BodyInput(input)

    /** Reads the whole body into [sink]. Returns only when the body ended right after a good End. */
    suspend fun read(sink: BodySink): BackupSummary {
        if (body.tag() != BackupFormat.TAG_MANIFEST) damaged()
        val dataVersion = body.int()
        if (dataVersion < 1) damaged()
        val madeAt = body.long()
        // A newer version of the app made this backup. Nothing of it has reached the sink yet.
        if (dataVersion > newestDataVersion) throw BackupRefused(BackupAnswer.NewerVersion)
        sink.manifest(dataVersion)

        var records = 0L
        var files = 0L
        val counts = RecordCounts()
        while (true) {
            when (body.tag()) {
                BackupFormat.TAG_RECORD -> {
                    if (files > 0) damaged()
                    val record = RecordEntry.read(body)
                    sink.record(record)
                    records++
                    counts.count(record)
                }
                BackupFormat.TAG_FILE -> {
                    readFile(sink)
                    files++
                }
                BackupFormat.TAG_END -> {
                    readEnd(records, files)
                    return BackupSummary(dataVersion, madeAt, records, files, counts.notDeleted())
                }
                // A second Manifest, a tag that is not known, and a body that ends before End.
                else -> damaged()
            }
        }
    }

    private suspend fun readFile(sink: BodySink) {
        val id = BackupIds.toText(body.bytes(BackupIds.BYTES))
        val length = body.long()
        if (length < 0) damaged()
        val content = body.stream(length)
        sink.file(id, content)
        content.skipRest()
    }

    private fun readEnd(records: Long, files: Long) {
        if (body.long() != records) damaged()
        if (body.long() != files) damaged()
        if (body.tag() >= 0) damaged()
    }
}
