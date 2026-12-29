package app.shkriuss.core.photos

import android.database.SQLException
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.NewFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.TestRecords
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex

/**
 * The parts of an app that the photos of its form need, with real keys and
 * real streams, and its records in memory. Nothing changes to another
 * thread: what a press starts has ended when the press returns, but for
 * what the test holds back.
 */
internal class FormOfATest(folder: File) : AutoCloseable {
    private val crypto: ShkCrypto = SoftwareKeysApp(File(folder, "shk-keys"), AppName.of("test")).crypto

    /** The photos of the app that have a record, and the new ones. */
    val files = TestRecords()

    /** True while the app is on the screen and unlocked. No photo is made otherwise. */
    val keysUsable = MutableStateFlow(true)

    /** Why photos were not added, as the app was told. */
    val problems = mutableListOf<PhotoProblem>()

    /** How the copies went, as the app was told. */
    val copies = mutableListOf<CopyResult>()

    /** How often new photos of a form that closed were gone. */
    var closes = 0

    /** Held back while it is not complete: the removal of new photos. */
    var drops = CompletableDeferred(Unit)

    /** Where the queue works. While it is held, what the queue starts waits. */
    val work = HeldWork()

    /** The app's answers about its photos. */
    val records = Records()

    /** What an app's repository answers from its table, with no database. */
    inner class Records : FormPhotoRecords {
        /** The photos of each owner. An owner that is not here is deleted. */
        val owners = mutableMapOf<String, List<FileSize>>()

        /** True while the database refuses every read. */
        var isRefusing = false

        /** The bytes of the photos of other owners. */
        var otherBytes = 0L

        override val mostPhotos = 4

        override suspend fun photosOf(ownerId: String): List<FileSize>? {
            if (isRefusing) throw SQLException("refused")
            return owners[ownerId]
        }

        override suspend fun bytesWithout(ownerId: String?, removed: Set<String>): Long =
            otherBytes + owners[ownerId].orEmpty().filter { it.id !in removed }.sumOf { it.size }

        override suspend fun dropNew(dropped: List<NewFile>) {
            drops.await()
            dropped.forEach { photo ->
                files.store.remove(photo.id)
                files.held -= photo.id
                files.reserved -= photo.id
            }
        }
    }

    val camera = PhotoCamera(File(folder, "camera"), "test.camera")
    val lasting = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val fileKeys = Mutex()
    private val adds = PhotoAdds(files, crypto.files, keysUsable, fileKeys, Dispatchers.Unconfined, MOST_BYTES)
    val reader = StreamReader(files, crypto, keysUsable, Dispatchers.Unconfined)

    val queue = newQueue()

    /** The photos of the form in a second window of the app. */
    val otherQueue = newQueue()

    private fun newQueue() = PhotoQueue(records, adds, camera, { problems += it }, lasting, work) { closes++ }

    /** The photos of the open form. */
    val form: PhotosInForm
        get() = checkNotNull(queue.state.value.form) { "No form is open" }

    /** Stores a photo of [bytes] with a record of the owner [ownerId]. */
    fun store(ownerId: String, bytes: ByteArray = ByteArray(100)): FileSize = runBlocking {
        val writer = NewFileWriter(files, crypto.files, MutableStateFlow(true), fileKeys)
        val file = (writer.write { it.write(bytes) } as FileWritten.Kept).file
        files.save(file)
        FileSize(file.id, file.size).also { records.owners[ownerId] = records.owners[ownerId].orEmpty() + it }
    }

    /** Opens the form [opening] of the owner [ownerId] with its stored photos, or of a new one. */
    fun open(opening: Int = 1, ownerId: String? = null) = queue.open(PhotosInForm(opening, ownerId, ownerId?.let { records.owners.getValue(it) }.orEmpty()))

    /** Chooses [sources] in the picker, if the form lets it open. */
    fun choose(vararg sources: PhotoSource) {
        checkNotNull(queue.choosePhotos()) { "The picker does not open" }
        queue.photosPicked(sources.toList())
    }

    /** True if the stream of the photo [id] is on the phone. */
    fun hasStream(id: String): Boolean = files.store.has(id)

    override fun close() = lasting.cancel()

    /** Runs each work at once, or, while it [isHeld], at the end of that. */
    class HeldWork : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()

        var isHeld = false
            set(value) {
                field = value
                while (!value && waiting.isNotEmpty()) waiting.removeFirst().run()
            }

        override fun isDispatchNeeded(context: CoroutineContext): Boolean = isHeld

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting += block
        }
    }

    companion object {
        /** The most bytes of photos that the app of the test keeps. */
        const val MOST_BYTES = 1_000_000L
    }
}
