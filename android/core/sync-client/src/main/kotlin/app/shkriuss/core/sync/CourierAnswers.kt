package app.shkriuss.core.sync

import android.os.Bundle
import android.os.ParcelFileDescriptor
import app.shkriuss.core.crypto.KeyId
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

/**
 * A data app's answers to the calls of the Sync app
 * (docs/architecture/sync-protocol.md, "What a data app answers" and
 * "Names of the calls"). It reads a call's arguments from its extras,
 * passes the call to the function of the same name of [client], and puts
 * what that gives into the answer. [CourierProvider] calls it once its
 * check of the caller has passed.
 *
 * It trusts nothing it is given. A call of another name, or one whose
 * arguments are missing, of another type or outside their limits, gets no
 * answer, and nothing is written. A call of another version of the
 * courier interface is refused with `UPDATE` before anything else is read.
 *
 * Batches, lists of streams and streams pass through pipes. A thread of
 * their own fills or drains each one, because a pipe holds only a little
 * and the Sync app reads or writes once the call has answered. Each end
 * that the app takes is closed once it is read. Each end that it gives is
 * closed by [GivenEnds] once Android has carried the answer to the other
 * process; a write end of `writeStream` is closed at the latest by that
 * stream's `finishStream`, so that its reader sees the end.
 */
class CourierAnswers(
    private val client: SyncClient,
    /** Runs the work on one pipe. Tests pass their own, as Robolectric's pipes never block. */
    private val worker: PipeWorker = PipeWorker.Threads,
) {
    /** The threads that write a fetched stream into the app, by file ID, with the write end this app gave for it. */
    private val writing = ConcurrentHashMap<String, Copy>()

    /**
     * The answer to [method] with [extras], or null for no answer: a call
     * of another name, one whose arguments break their layout, or one that
     * failed, as when the database refuses a write. A failed call wrote
     * nothing: the Sync app tries again in its next run.
     *
     * [fromThisProcess] is true for a call from this app's own process,
     * as in a test: Android then hands the caller the same ends, not
     * copies, and the caller closes them. Otherwise this app closes its
     * copy of each end it gave, a little after the answer left.
     */
    fun answer(method: String, extras: Bundle?, fromThisProcess: Boolean = false): Bundle? {
        if (method !in CALLS || extras == null) return null
        // A page's read end is closed on every way out, also a refusal or no answer: the Sync app's writer then ends.
        val page = try {
            extras.getParcelable(Courier.PAGE, ParcelFileDescriptor::class.java)
        } catch (_: RuntimeException) {
            null
        }
        return try {
            val version = extras.int(Courier.VERSION_KEY) ?: return null
            if (version != Courier.VERSION) return refusal(Refusal.UPDATE)
            val call = callOf(extras, version) ?: return null
            val give: (ParcelFileDescriptor) -> Unit = if (fromThisProcess) { _ -> } else GivenEnds::closeSoon
            runBlocking { answer(method, call, extras, give) }
        } catch (refused: CourierRefused) {
            refusal(refused.refusal)
        } catch (_: Exception) {
            // A bundle that cannot be read, a pipe that failed, or a write the database refused: no answer.
            null
        } finally {
            page?.let(::closeQuietly)
        }
    }

    private suspend fun answer(method: String, call: CourierCall, extras: Bundle, give: (ParcelFileDescriptor) -> Unit): Bundle? = when (method) {
        Courier.STATUS -> Bundle().apply { putByteArray(Courier.BYTES, client.status(call).toBytes()) }
        Courier.COMPARE -> Bundle().also { client.compare(call) }
        Courier.EXPORT -> export(call, extras, give)
        Courier.EXPORTED -> exported(call, extras)
        Courier.IMPORT -> import(call, extras)
        Courier.STREAMS -> streams(call, give)
        Courier.READ_STREAM -> fileIdOf(extras)?.let { readStream(call, it, give) }
        Courier.STREAM_SENT -> streamSent(call, extras)
        Courier.WRITE_STREAM -> writeStream(call, extras, give)
        Courier.FINISH_STREAM -> fileIdOf(extras)?.let { finishStream(call, it) }
        Courier.STREAM_DELETED -> fileIdOf(extras)?.let { Bundle().also { _ -> client.streamDeleted(call, it) } }
        else -> null
    }

    private suspend fun export(call: CourierCall, extras: Bundle, give: (ParcelFileDescriptor) -> Unit): Bundle? {
        val comparison = extras.boolean(Courier.COMPARISON) ?: return null
        val mostRecords = extras.int(Courier.MOST_RECORDS)?.takeIf { it in 1..SyncFormat.MOST_RECORDS } ?: return null
        val mostBytes = extras.int(Courier.MOST_BYTES)?.takeIf { it in SyncFormat.SMALLEST_SEALED..SyncFormat.MOST_PAGE_BYTES } ?: return null
        return when (val result = client.export(call, ExportRequest(comparison, mostRecords, mostBytes))) {
            ExportResult.NothingToSend -> Bundle().apply { putString(Courier.RESULT, Courier.RESULT_NOTHING) }
            is ExportResult.Batch -> Bundle().apply {
                putString(Courier.RESULT, Courier.RESULT_BATCH)
                putParcelable(Courier.DESCRIPTOR, readEndOf("sync-batch", give) { it.write(result.bytes) })
            }
        }
    }

    private suspend fun exported(call: CourierCall, extras: Bundle): Bundle? {
        val token = extras.long(Courier.TOKEN) ?: return null
        val answer = extras.getByteArray(Courier.ANSWER) ?: return null
        return Bundle().apply { putString(Courier.RESULT, client.exported(call, token, answer).name) }
    }

    private suspend fun import(call: CourierCall, extras: Bundle): Bundle? {
        val descriptor = extras.getParcelable(Courier.PAGE, ParcelFileDescriptor::class.java) ?: return null
        // Every taker of a pipe end closes it once it has read what it needs.
        val page = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { readAtMost(it, MOST_PAGE_LAYOUT_BYTES) }
        val result = if (page == null) ImportResult.Dropped else client.import(call, page)
        return Bundle().apply {
            when (result) {
                ImportResult.Dropped -> putString(Courier.RESULT, Courier.RESULT_DROPPED)
                is ImportResult.Taken -> {
                    putString(Courier.RESULT, Courier.RESULT_TAKEN)
                    putInt(Courier.RECORDS, result.records)
                    putLong(Courier.CURSOR, result.cursor)
                }
            }
        }
    }

    /** The list goes into the pipe while it is read from the database, page by page, as the Sync app reads it. */
    private fun streams(call: CourierCall, give: (ParcelFileDescriptor) -> Unit): Bundle = Bundle().apply {
        putParcelable(Courier.DESCRIPTOR, readEndOf("sync-streams", give) { out -> runBlocking { client.streams(call, out) } })
    }

    private suspend fun readStream(call: CourierCall, fileId: String, give: (ParcelFileDescriptor) -> Unit): Bundle {
        val stream = client.readStream(call, fileId) ?: return Bundle()
        return Bundle().apply {
            putParcelable(Courier.DESCRIPTOR, readEndOf("sync-read-stream", give, onFail = { stream.close() }) { out -> stream.use { it.copyTo(out) } })
        }
    }

    private suspend fun streamSent(call: CourierCall, extras: Bundle): Bundle? {
        val fileId = fileIdOf(extras) ?: return null
        val hash = extras.getByteArray(Courier.HASH)?.takeIf { it.size == SyncFormat.HASH_BYTES } ?: return null
        val fits = extras.boolean(Courier.FITS) ?: return null
        client.streamSent(call, fileId, hash, fits)
        return Bundle()
    }

    private suspend fun writeStream(call: CourierCall, extras: Bundle, give: (ParcelFileDescriptor) -> Unit): Bundle? {
        val fileId = fileIdOf(extras) ?: return null
        val bytesHere = extras.long(Courier.BYTES_HERE) ?: return null
        // A write of the same stream that is still open ends first: its bytes are on the phone, and are counted. One
        // that does not end, because the Sync app still holds its end, gets no answer: nothing may write the file beside it.
        if (writing[fileId]?.end() == false) return null
        writing.remove(fileId)
        val stream = client.writeStream(call, fileId, bytesHere) ?: return Bundle()
        val (readEnd, writeEnd) = pipe(onFail = { stream.close() })
        val copy = Copy(writeEnd, worker.start("sync-write-stream") {
            try {
                ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input -> stream.use { input.copyTo(it) } }
            } catch (_: IOException) {
                // More than the record names, or the Sync app stopped: finishStream finds a stream that does not fit.
            }
        })
        writing[fileId] = copy
        give(writeEnd)
        return Bundle().apply { putParcelable(Courier.DESCRIPTOR, writeEnd) }
    }

    private suspend fun finishStream(call: CourierCall, fileId: String): Bundle? {
        // The Sync app has written the rest: once this app's copy of the write end is closed too, the reader ends. A
        // write that does not end gets no answer, so the stream is not checked while bytes still come.
        if (writing[fileId]?.end() == false) return null
        writing.remove(fileId)
        // No answer when this app could not write every byte: the Sync app goes on where they end at a later run.
        val finish = client.finishStream(call, fileId) ?: return null
        return Bundle().apply { putString(Courier.RESULT, finish.name) }
    }

    /**
     * A pipe whose write end [fill] fills in a thread of its own, and then
     * closes. The read end is given in the answer. When the reader stops
     * reading, the write fails, and the thread ends.
     */
    private fun readEndOf(name: String, give: (ParcelFileDescriptor) -> Unit, onFail: () -> Unit = {}, fill: (OutputStream) -> Unit): ParcelFileDescriptor {
        val (readEnd, writeEnd) = pipe(onFail)
        worker.start(name) {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use(fill)
            } catch (_: IOException) {
                // The Sync app stopped reading. What it read breaks its layout, which it counts as no answer.
            } catch (_: Exception) {
                // The database refused a read: the pipe closes early, and the Sync app counts that as no answer.
            }
        }
        give(readEnd)
        return readEnd
    }

    private fun pipe(onFail: () -> Unit): Pair<ParcelFileDescriptor, ParcelFileDescriptor> = try {
        ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
    } catch (failed: IOException) {
        onFail()
        throw failed
    }

    private fun callOf(extras: Bundle, version: Int): CourierCall? {
        val serverId = idOf(extras, Courier.SERVER_ID) ?: return null
        val epoch = idOf(extras, Courier.EPOCH) ?: return null
        val deviceId = idOf(extras, Courier.DEVICE_ID) ?: return null
        val keyId = extras.int(Courier.KEY_ID) ?: return null
        return CourierCall(version, serverId, epoch, deviceId, KeyId(keyId))
    }

    private fun idOf(extras: Bundle, key: String): SyncId? =
        extras.getByteArray(key)?.takeIf { it.size == SyncFormat.ID_BYTES }?.let(::SyncId)

    private fun fileIdOf(extras: Bundle): String? =
        extras.getByteArray(Courier.FILE_ID)?.takeIf { it.size == SyncFormat.ID_BYTES }?.let(RecordIds::toText)

    private fun refusal(refusal: Refusal) = Bundle().apply { putString(Courier.REFUSAL, refusal.name) }

    /** A thread that writes a fetched stream into the app, and this app's copy of the write end it reads from. */
    private class Copy(private val writeEnd: ParcelFileDescriptor, private val copier: PipeWorker.Running) {
        /**
         * Closes this app's copy of the write end, so the copy ends once the
         * Sync app closed its own, and waits for it. False if it has not
         * ended by then.
         */
        fun end(): Boolean {
            closeQuietly(writeEnd)
            return copier.join(MOST_COPY_MILLIS)
        }
    }

    private companion object {
        /** The calls of a data app's provider. Any other name gets no answer. */
        val CALLS = setOf(
            Courier.STATUS, Courier.COMPARE, Courier.EXPORT, Courier.EXPORTED, Courier.IMPORT, Courier.STREAMS,
            Courier.READ_STREAM, Courier.STREAM_SENT, Courier.WRITE_STREAM, Courier.FINISH_STREAM, Courier.STREAM_DELETED,
        )

        /**
         * The largest page: 38 bytes before the records, 28 for each of
         * 100 records beside its blob, and blobs of the byte limit of a
         * page together. A larger one is dropped unread.
         */
        const val MOST_PAGE_LAYOUT_BYTES = 38 + SyncFormat.MOST_RECORDS * 28 + SyncFormat.MOST_PAGE_BYTES

        /** The longest wait for the end of a stream's write, as for any courier call. */
        const val MOST_COPY_MILLIS = 300_000L
    }
}

/** Runs the work on one pipe of [CourierAnswers]: filling a read end it gives, or draining a write end it gives. */
fun interface PipeWorker {
    /** Starts [work], named [name], and returns it. */
    fun start(name: String, work: () -> Unit): Running

    /** The work on one pipe, started. */
    fun interface Running {
        /** Waits at most [millis] for the work to end. True if it has ended. */
        fun join(millis: Long): Boolean
    }

    companion object {
        /** Each piece of work in a thread of its own, as on Android: a pipe holds only a little, and the other side reads or writes once the call has answered. */
        val Threads: PipeWorker = PipeWorker { name, work ->
            val started = thread(name = name, isDaemon = true) { work() }
            Running { millis ->
                started.join(millis)
                !started.isAlive
            }
        }
    }
}

/** The ends of pipes that a data app gave in an answer, each closed a little after its answer left. */
object GivenEnds {
    private val timer: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "sync-given-ends").apply { isDaemon = true } }
    }

    /**
     * Closes [end] in [DELAY_SECONDS]. Android copies an end into the
     * answer only once the call has returned, so it cannot be closed here
     * at once. The other process holds its own copy, which this does not
     * close: a pipe ends when every copy of its write end is closed.
     */
    fun closeSoon(end: ParcelFileDescriptor) {
        timer.schedule({ closeQuietly(end) }, DELAY_SECONDS, TimeUnit.SECONDS)
    }

    /** How long after an answer this app closes its copy of an end it gave: far longer than Android takes to send it. */
    const val DELAY_SECONDS: Long = 10
}

/** The bytes of [input], or null if it holds more than [most]. */
internal fun readAtMost(input: InputStream, most: Int): ByteArray? {
    val bytes = input.readNBytes(most + 1)
    return if (bytes.size > most) null else bytes
}

/** Closes [descriptor], which may be closed already. */
internal fun closeQuietly(descriptor: ParcelFileDescriptor) {
    try {
        descriptor.close()
    } catch (_: IOException) {
        // Closed already.
    }
}

/** The Int under [key], or null if there is none or it is of another type. A bundle gives the default for another type, so two reads with two defaults tell it apart. */
private fun Bundle.int(key: String): Int? = if (containsKey(key) && getInt(key, 0) == getInt(key, 1)) getInt(key, 0) else null

/** The Long under [key], or null if there is none or it is of another type. */
private fun Bundle.long(key: String): Long? = if (containsKey(key) && getLong(key, 0) == getLong(key, 1)) getLong(key, 0) else null

/** The Boolean under [key], or null if there is none or it is of another type. */
private fun Bundle.boolean(key: String): Boolean? =
    if (containsKey(key) && getBoolean(key, false) == getBoolean(key, true)) getBoolean(key, false) else null
