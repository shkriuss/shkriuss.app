package app.shkriuss.feature.sync

import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.ParcelFileDescriptor
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.security.CourierApps
import app.shkriuss.core.security.courierApps
import app.shkriuss.core.sync.Courier
import app.shkriuss.core.sync.ExportedBatch
import app.shkriuss.core.sync.ExportedResult
import app.shkriuss.core.sync.ListedStream
import app.shkriuss.core.sync.Refusal
import app.shkriuss.core.sync.StatusLayout
import app.shkriuss.core.sync.StreamFinish
import app.shkriuss.core.sync.StreamListLayout
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncStatus
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** What Sync passes with every courier call: the server ID, the epoch, the device ID and the server's current key ID. */
class CourierContext(val serverId: SyncId, val epoch: SyncId, val deviceId: SyncId, val keyId: KeyId) {
    override fun toString(): String = "CourierContext"
}

/** One answer of a data app to a courier call. */
sealed interface CourierAnswer<out T> {
    /** The call was done, with what it gives. */
    data class Done<T>(val value: T) : CourierAnswer<T>

    /** The app refused the call as a whole. Nothing was written. */
    data class Refused(val refusal: Refusal) : CourierAnswer<Nothing>

    /** No answer, or one that breaks its layout: the app is left for this run. */
    data object NoAnswer : CourierAnswer<Nothing>
}

/** What `import` did with a page. */
sealed interface Imported {
    /** The page was taken: the app's cursor now. */
    data class Taken(val records: Int, val cursor: Long) : Imported

    /** The page did not check. Nothing was written, and the cursor stays. */
    data object Dropped : Imported
}

/**
 * Sync's side of the courier interface (docs/architecture/sync-protocol.md,
 * "What a data app answers"): the data apps on this phone, and each call
 * on one of them. Tests pass their own.
 */
interface Couriers {
    /** The data apps that pass the check, and those that fail only the comparison of certificates. */
    fun find(): CourierApps

    fun status(app: CourierApp, context: CourierContext): CourierAnswer<SyncStatus>

    fun compare(app: CourierApp, context: CourierContext): CourierAnswer<Unit>

    /** One batch, or null for "nothing to send". */
    fun export(app: CourierApp, context: CourierContext, comparison: Boolean, mostRecords: Int, mostBytes: Int): CourierAnswer<ExportedBatch?>

    fun exported(app: CourierApp, context: CourierContext, token: Long, answer: ByteArray): CourierAnswer<ExportedResult>

    fun import(app: CourierApp, context: CourierContext, page: ByteArray): CourierAnswer<Imported>

    fun streams(app: CourierApp, context: CourierContext): CourierAnswer<List<ListedStream>>

    /** The stored stream to read, or null when the app has none for [fileId]. The caller closes it. */
    fun readStream(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<InputStream?>

    fun streamSent(app: CourierApp, context: CourierContext, fileId: ByteArray, hash: ByteArray, fits: Boolean): CourierAnswer<Unit>

    /** Where to write the rest of a fetch, or null when the app does not want it. The caller closes it. */
    fun writeStream(app: CourierApp, context: CourierContext, fileId: ByteArray, bytesHere: Long): CourierAnswer<OutputStream?>

    fun finishStream(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<StreamFinish>

    fun streamDeleted(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<Unit>

    /**
     * The same couriers, with [check] before each read of a pipe that a
     * data app fills, and before each piece of a page that Sync writes to
     * one: a run ends there when Android stopped its job.
     */
    fun checkingBeforeRead(check: () -> Unit): Couriers = this
}

/** Calls one method of one app's courier provider. Null for no answer. Tests pass their own. */
fun interface CourierCaller {
    fun call(packageName: String, method: String, extras: Bundle): Bundle?
}

/**
 * [CourierCaller] through Android's content resolver. It calls the
 * authority `<package>.courier` only when that package itself declares
 * it: an authority is free for any app to declare while the data app that
 * should hold it has none, so the app that passed the check must be the
 * one that answers. Android installs no second app with an authority that
 * one already has, so the package that declares it holds it. A call that
 * fails in any way is no answer.
 */
class ResolverCaller(private val context: Context) : CourierCaller {
    override fun call(packageName: String, method: String, extras: Bundle): Bundle? = try {
        val authority = Courier.authority(packageName)
        if (!declares(packageName, authority)) null else context.contentResolver.call(authority, method, null, extras)
    } catch (_: RuntimeException) {
        null
    }

    private fun declares(packageName: String, authority: String): Boolean = try {
        val flags = PackageManager.PackageInfoFlags.of(PackageManager.GET_PROVIDERS.toLong())
        context.packageManager.getPackageInfo(packageName, flags).providers.orEmpty().any { provider ->
            provider.authority?.split(';')?.contains(authority) == true
        }
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }
}

/**
 * [Couriers] as Android gives them: the data apps from `core/security`'s
 * check, and each call as `ContentResolver.call` with the names of
 * [Courier]. Batches, pages and lists pass through pipes. Every answer is
 * checked against its layout: one that breaks it is no answer.
 */
class AndroidCouriers(
    private val context: Context,
    private val beforeRead: () -> Unit = {},
    private val mostCallMillis: Long = MOST_CALL_MILLIS,
    private val caller: CourierCaller = ResolverCaller(context),
) : Couriers {
    /** The apps whose call Sync gave up on and that has not come back yet. Every copy of these couriers shares it. */
    private var hanging: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** What ends a read or a write on a data app's pipe that blocks. Every copy of these couriers shares it. */
    private var pipes = PipeWatch()

    override fun find(): CourierApps = courierApps(context)

    override fun checkingBeforeRead(check: () -> Unit): Couriers =
        AndroidCouriers(context, check, mostCallMillis, caller).also {
            it.hanging = hanging
            it.pipes = pipes
        }

    override fun status(app: CourierApp, context: CourierContext): CourierAnswer<SyncStatus> = call(app, Courier.STATUS, context) { answer ->
        answer.getByteArray(Courier.BYTES)?.let(StatusLayout::read)
    }

    override fun compare(app: CourierApp, context: CourierContext): CourierAnswer<Unit> = call(app, Courier.COMPARE, context) { }

    override fun export(app: CourierApp, context: CourierContext, comparison: Boolean, mostRecords: Int, mostBytes: Int): CourierAnswer<ExportedBatch?> {
        val extras = Bundle().apply {
            putBoolean(Courier.COMPARISON, comparison)
            putInt(Courier.MOST_RECORDS, mostRecords)
            putInt(Courier.MOST_BYTES, mostBytes)
        }
        var batch: ExportedBatch? = null
        val answer = call(app, Courier.EXPORT, context, extras) { result ->
            when (result.getString(Courier.RESULT)) {
                Courier.RESULT_NOTHING -> true
                Courier.RESULT_BATCH -> descriptor(result)?.let { readAll(it, MOST_BATCH_BYTES) }
                    ?.let { ExportedBatch.read(it, mostRecords, mostBytes) }
                    ?.also { batch = it }
                    ?.let { true }
                else -> null
            }
        }
        return when (answer) {
            is CourierAnswer.Done -> CourierAnswer.Done(batch)
            is CourierAnswer.Refused -> answer
            CourierAnswer.NoAnswer -> CourierAnswer.NoAnswer
        }
    }

    override fun exported(app: CourierApp, context: CourierContext, token: Long, answer: ByteArray): CourierAnswer<ExportedResult> {
        val extras = Bundle().apply {
            putLong(Courier.TOKEN, token)
            putByteArray(Courier.ANSWER, answer)
        }
        return call(app, Courier.EXPORTED, context, extras) { result ->
            ExportedResult.entries.firstOrNull { it.name == result.getString(Courier.RESULT) }
        }
    }

    override fun import(app: CourierApp, context: CourierContext, page: ByteArray): CourierAnswer<Imported> {
        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (_: IOException) {
            return CourierAnswer.NoAnswer
        }
        val (readEnd, writeEnd) = pipe[0] to pipe[1]
        // A pipe holds only a little: the page is written while the app reads it, and the call waits for the app.
        thread(name = "sync-page") {
            try {
                WatchedOutput(writeEnd).use { writeInPieces(it, page) }
            } catch (_: IOException) {
                // The app stopped reading: its answer says what it took.
            } catch (_: Exception) {
                // Android stopped the job: the closed write end ends the app's read, and so its call.
            }
        }
        val extras = Bundle().apply { putParcelable(Courier.PAGE, readEnd) }
        return try {
            call(app, Courier.IMPORT, context, extras) { result ->
                when (result.getString(Courier.RESULT)) {
                    Courier.RESULT_DROPPED -> Imported.Dropped
                    Courier.RESULT_TAKEN -> {
                        val records = result.getInt(Courier.RECORDS, -1)
                        val cursor = result.getLong(Courier.CURSOR, -1)
                        if (records in 0..MOST_RECORDS && cursor >= 0) Imported.Taken(records, cursor) else null
                    }
                    else -> null
                }
            }
        } finally {
            // The writer ends when the page is written, or when the app has closed its copy of the read end, as
            // every taker of a pipe end does (sync-protocol.md, "Names of the calls", point 4).
            closeQuietly(readEnd)
        }
    }

    override fun streams(app: CourierApp, context: CourierContext): CourierAnswer<List<ListedStream>> = call(app, Courier.STREAMS, context) { result ->
        descriptor(result)?.let { readAll(it, MOST_LIST_BYTES) }?.let(StreamListLayout::read)
    }

    override fun readStream(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<InputStream?> {
        var stream: InputStream? = null
        val answer = call(app, Courier.READ_STREAM, context, fileExtras(fileId)) { result ->
            stream = descriptor(result)?.let(::WatchedInput)
            true
        }
        return when (answer) {
            is CourierAnswer.Done -> CourierAnswer.Done(stream)
            is CourierAnswer.Refused -> answer
            CourierAnswer.NoAnswer -> CourierAnswer.NoAnswer
        }
    }

    override fun streamSent(app: CourierApp, context: CourierContext, fileId: ByteArray, hash: ByteArray, fits: Boolean): CourierAnswer<Unit> {
        val extras = fileExtras(fileId).apply {
            putByteArray(Courier.HASH, hash)
            putBoolean(Courier.FITS, fits)
        }
        return call(app, Courier.STREAM_SENT, context, extras) { }
    }

    override fun writeStream(app: CourierApp, context: CourierContext, fileId: ByteArray, bytesHere: Long): CourierAnswer<OutputStream?> {
        var stream: OutputStream? = null
        val extras = fileExtras(fileId).apply { putLong(Courier.BYTES_HERE, bytesHere) }
        val answer = call(app, Courier.WRITE_STREAM, context, extras) { result ->
            stream = descriptor(result)?.let(::WatchedOutput)
            true
        }
        return when (answer) {
            is CourierAnswer.Done -> CourierAnswer.Done(stream)
            is CourierAnswer.Refused -> answer
            CourierAnswer.NoAnswer -> CourierAnswer.NoAnswer
        }
    }

    override fun finishStream(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<StreamFinish> =
        call(app, Courier.FINISH_STREAM, context, fileExtras(fileId)) { result ->
            StreamFinish.entries.firstOrNull { it.name == result.getString(Courier.RESULT) }
        }

    override fun streamDeleted(app: CourierApp, context: CourierContext, fileId: ByteArray): CourierAnswer<Unit> =
        call(app, Courier.STREAM_DELETED, context, fileExtras(fileId)) { }

    /**
     * Calls [method] of [app] with the arguments every call carries and
     * [extras]. A refusal is read first. [read] gives null for an answer
     * that breaks its layout.
     */
    private fun <T> call(app: CourierApp, method: String, context: CourierContext, extras: Bundle = Bundle(), read: (Bundle) -> T?): CourierAnswer<T> {
        extras.putInt(Courier.VERSION_KEY, Courier.VERSION)
        extras.putByteArray(Courier.SERVER_ID, context.serverId.toBytes())
        extras.putByteArray(Courier.EPOCH, context.epoch.toBytes())
        extras.putByteArray(Courier.DEVICE_ID, context.deviceId.toBytes())
        extras.putInt(Courier.KEY_ID, context.keyId.value)
        val result = answerWithin(app.packageName, method, extras) ?: return CourierAnswer.NoAnswer
        return try {
            val refusal = result.getString(Courier.REFUSAL)
            if (refusal != null) {
                Refusal.entries.firstOrNull { it.name == refusal }?.let { CourierAnswer.Refused(it) } ?: CourierAnswer.NoAnswer
            } else {
                read(result)?.let { CourierAnswer.Done(it) } ?: CourierAnswer.NoAnswer
            }
        } catch (_: RuntimeException) {
            // A bundle whose values are of other types, or that cannot be read.
            CourierAnswer.NoAnswer
        }
    }

    /**
     * The answer of one call, which runs in its own thread: a data app
     * whose provider hangs must not hold the run, and with it every later
     * one. Sync waits at most [mostCallMillis], with the check that Android
     * has not stopped the job each second. A call given up on is no answer;
     * it goes on until the app answers or its process ends, and the pipe of
     * a late answer is closed. Until then that app gets no other call, so
     * that calls which hang do not pile up, one thread each run.
     */
    private fun answerWithin(packageName: String, method: String, extras: Bundle): Bundle? {
        if (packageName in hanging) return null
        val answer = CompletableFuture<Bundle?>()
        thread(name = "sync-courier-call", isDaemon = true) {
            val result = try {
                caller.call(packageName, method, extras)
            } catch (_: RuntimeException) {
                null
            }
            if (!answer.complete(result)) {
                result?.let(::closeDescriptorOf)
                hanging.remove(packageName)
            }
        }
        val giveUpAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(mostCallMillis)
        var answered = false
        try {
            while (true) {
                val left = TimeUnit.NANOSECONDS.toMillis(giveUpAt - System.nanoTime())
                if (left <= 0) return null
                try {
                    val result = answer.get(minOf(STOP_CHECK_MILLIS, left), TimeUnit.MILLISECONDS)
                    answered = true
                    return result
                } catch (_: TimeoutException) {
                    beforeRead()
                }
            }
        } finally {
            if (!answered) {
                // Given up, for the time or a stop of the job: the app waits until this call comes back.
                hanging.add(packageName)
                if (!answer.complete(null)) {
                    // It came back just then: it is closed here.
                    hanging.remove(packageName)
                    answer.getNow(null)?.let(::closeDescriptorOf)
                }
            }
        }
    }

    private fun closeDescriptorOf(result: Bundle) {
        try {
            descriptor(result)?.let(::closeQuietly)
        } catch (_: RuntimeException) {
            // A bundle that cannot be read holds no pipe of ours to close.
        }
    }

    private fun fileExtras(fileId: ByteArray) = Bundle().apply { putByteArray(Courier.FILE_ID, fileId) }

    private fun descriptor(result: Bundle): ParcelFileDescriptor? = result.getParcelable(Courier.DESCRIPTOR, ParcelFileDescriptor::class.java)

    /** The bytes the read end [descriptor] gives, or null if there are more than [most] or it fails. It is closed. */
    private fun readAll(descriptor: ParcelFileDescriptor, most: Int): ByteArray? = try {
        WatchedInput(descriptor).use { HttpsTransport.readAtMost(it, most, beforeRead) }
    } catch (_: IOException) {
        null
    }

    /** Writes [page] in pieces, with the check before each, so that a stop of the job ends a slow write too. */
    private fun writeInPieces(out: OutputStream, page: ByteArray) {
        var at = 0
        while (at < page.size) {
            beforeRead()
            val piece = minOf(PAGE_PIECE_BYTES, page.size - at)
            out.write(page, at, piece)
            at += piece
        }
    }

    /** True when Android has stopped the job: the check before each read throws then. */
    private fun stopped(): Boolean = try {
        beforeRead()
        false
    } catch (_: Exception) {
        true
    }

    /** The read end of a data app's pipe, each read under the watch of [pipes]. */
    private inner class WatchedInput(private val descriptor: ParcelFileDescriptor) : InputStream() {
        private val input = ParcelFileDescriptor.AutoCloseInputStream(descriptor)

        override fun read(): Int = pipes.during({ closeQuietly(descriptor) }, mostCallMillis, ::stopped) { input.read() }

        override fun read(b: ByteArray, off: Int, len: Int): Int =
            pipes.during({ closeQuietly(descriptor) }, mostCallMillis, ::stopped) { input.read(b, off, len) }

        override fun available(): Int = input.available()

        override fun close() = input.close()
    }

    /** The write end of a data app's pipe, each write under the watch of [pipes]. */
    private inner class WatchedOutput(private val descriptor: ParcelFileDescriptor) : OutputStream() {
        private val output = ParcelFileDescriptor.AutoCloseOutputStream(descriptor)

        override fun write(b: Int) = pipes.during({ closeQuietly(descriptor) }, mostCallMillis, ::stopped) { output.write(b) }

        override fun write(b: ByteArray, off: Int, len: Int) =
            pipes.during({ closeQuietly(descriptor) }, mostCallMillis, ::stopped) { output.write(b, off, len) }

        override fun flush() = output.flush()

        override fun close() = output.close()
    }

    private fun closeQuietly(descriptor: ParcelFileDescriptor) {
        try {
            descriptor.close()
        } catch (_: IOException) {
            // Closed already.
        }
    }

    private companion object {
        const val MOST_RECORDS = 100

        /** The largest batch: 54 bytes, and 100 records of 20 bytes beside blobs of 524,288 bytes together. */
        const val MOST_BATCH_BYTES = 54 + 100 * 20 + 524_288

        /** The largest list of streams that [StreamListLayout] takes. */
        const val MOST_LIST_BYTES = 9 + StreamListLayout.MOST_STREAMS * 73

        /** One piece of a page that Sync writes to a data app's pipe. */
        const val PAGE_PIECE_BYTES = 65_536

        /** The longest wait for the answer of one courier call: 5 minutes, as for a request to the server. */
        const val MOST_CALL_MILLIS = 300_000L

        /** How often a wait for an answer checks that Android has not stopped the job. */
        const val STOP_CHECK_MILLIS = 1_000L
    }
}

/**
 * Ends a read or a write on a data app's pipe that blocks. Each one is
 * watched: when it takes longer than its limit, or Android stops the job
 * while it goes, its pipe is closed. On Android that ends a read or a write
 * blocked on it, with an error. A data app that holds its end of a pipe
 * open without writing or reading cannot hold the run, and with it every
 * later one.
 */
internal class PipeWatch {
    private val timer by lazy { Executors.newSingleThreadScheduledExecutor { task -> Thread(task, "sync-pipe-watch").apply { isDaemon = true } } }

    /** Runs [work], one read or write on a pipe, and runs [close], which closes the pipe, if it takes over [mostMillis] or [stopped] turns true. */
    fun <T> during(close: () -> Unit, mostMillis: Long, stopped: () -> Boolean, work: () -> T): T {
        val giveUpAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(mostMillis)
        val check = minOf(CHECK_MILLIS, mostMillis)
        val watch = timer.scheduleWithFixedDelay({
            if (stopped() || System.nanoTime() >= giveUpAt) close()
        }, check, check, TimeUnit.MILLISECONDS)
        try {
            return work()
        } finally {
            watch.cancel(false)
        }
    }

    private companion object {
        /** How often a read or a write that goes is checked. */
        const val CHECK_MILLIS = 1_000L
    }
}
