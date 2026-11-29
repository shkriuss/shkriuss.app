package app.shkriuss.core.sync

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/**
 * A provider of the test APK in a process of its own, which hands over the
 * ends of pipes as [CourierAnswers] does: a read end it fills, a write end
 * it drains, each worked by [PipeWorker.Threads], with its own copy closed
 * by [GivenEnds]; and a read end it takes from the call, read with
 * [readAtMost] and closed. Only the test APK calls it.
 */
class PipesProvider : ContentProvider() {
    private val drained = AtomicLong(-1)
    private var draining: Pair<ParcelFileDescriptor, PipeWorker.Running>? = null

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
        GIVE -> {
            val size = extras!!.getInt(SIZE)
            val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
            PipeWorker.Threads.start("give") {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { out -> out.write(bytesOf(size)) }
            }
            GivenEnds.closeSoon(readEnd)
            Bundle().apply { putParcelable(Courier.DESCRIPTOR, readEnd) }
        }
        TAKE -> {
            val end = extras!!.getParcelable(Courier.PAGE, ParcelFileDescriptor::class.java)!!
            val bytes = ParcelFileDescriptor.AutoCloseInputStream(end).use { readAtMost(it, MOST) }
            Bundle().apply {
                putInt(SIZE, bytes?.size ?: -1)
                putByteArray(HASH, bytes?.let { MessageDigest.getInstance("SHA-256").digest(it) })
            }
        }
        DRAIN -> {
            val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
            drained.set(-1)
            val running = PipeWorker.Threads.start("drain") {
                drained.set(ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { it.readBytes().size.toLong() })
            }
            draining = writeEnd to running
            GivenEnds.closeSoon(writeEnd)
            Bundle().apply { putParcelable(Courier.DESCRIPTOR, writeEnd) }
        }
        DRAINED -> {
            // As finishStream does: this side's copy of the write end goes first, so the drain sees the end.
            draining?.let { (writeEnd, running) ->
                closeQuietly(writeEnd)
                running.join(WAIT_MILLIS)
            }
            Bundle().apply { putLong(SIZE, drained.get()) }
        }
        else -> null
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val GIVE = "give"
        const val TAKE = "take"
        const val DRAIN = "drain"
        const val DRAINED = "drained"
        const val SIZE = "size"
        const val HASH = "hash"

        /** The most bytes [TAKE] reads, as the largest page. */
        const val MOST = 38 + 100 * 28 + 524_288

        const val WAIT_MILLIS = 30_000L

        /** [size] bytes that are not all the same. */
        fun bytesOf(size: Int): ByteArray = ByteArray(size) { (it * 31 + it / 251).toByte() }
    }
}
