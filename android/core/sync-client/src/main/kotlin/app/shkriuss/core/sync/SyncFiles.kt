package app.shkriuss.core.sync

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

/**
 * What one data app answers sync about its files: which of their streams
 * are on this phone, how one moves in and goes, and how their keys are
 * sealed (docs/architecture/sync-protocol.md, "Files"). The records of the
 * files go through [SyncContent], as every record does. An app that stores
 * no files gives [NoSyncFiles].
 *
 * A wrong answer can leave a file on one phone only, or delete it on every
 * phone. So no function has a default, and an app with files answers each.
 */
interface SyncFiles {
    /**
     * True while a file key is sealed by a key that exists only on this
     * phone (crypto-design.md, "The file-key keyset without a recovery
     * key", point 5). Every file's record is then held back.
     */
    fun fileKeysOnlyOnThisPhone(): Boolean

    /** True if the stored stream of the file [fileId] is on this phone, with [length] bytes. */
    fun hasStream(fileId: String, length: Long): Boolean

    /**
     * False only if it is certain that the stored stream of the file
     * [fileId] is not on this phone with [length] bytes, and that no
     * restore is moving it in now. A look at the storage that fails makes
     * nothing certain ([mayBeStored]). Sync asks this, not [hasStream],
     * before a file gives way to an older deletion, which removes its
     * bytes (conflict rules, point 14).
     */
    fun mayHaveStream(fileId: String, length: Long): Boolean

    /**
     * True while a restore is moving in the stored stream of the file
     * [fileId], also in the place of one that is here with its length but
     * was found damaged. What sync knows of the one that is here is not
     * about the one that comes.
     */
    fun isMovingIn(fileId: String): Boolean

    /** Opens the stored stream of the file [fileId], which [hasStream] found. The caller closes it. */
    fun openStream(fileId: String): InputStream

    /**
     * Moves a stream that sync fetched and checked into the app's file
     * store, as a restore does. [fetched] is in the folder that sync was
     * given, and is gone afterwards. Sync calls it once it found the
     * record still live. The app's own writes go on beside sync, so the
     * app moves the stream in only if its record is still live when it
     * holds the lock that its own writes of streams take, and else
     * deletes [fetched]. A stream with the length of the record that is
     * here by then stays too, as one that a restore moved in: it may be
     * the good one. True if it moved the stream in: sync then counts the
     * stream as here, and else wants it again once the record is live and
     * its stream is not here.
     */
    suspend fun moveStreamIn(fileId: String, fetched: File): Boolean

    /**
     * As [moveStreamIn], for a file whose stream here the app read with its
     * key and found damaged ([SyncClient.lookAtStreams]). [isTheDamagedOne]
     * hashes the bytes here again: the app asks it while it holds the lock
     * that its writes of streams take, and replaces a stream with the
     * length of the record only on a yes.
     */
    suspend fun replaceStream(fileId: String, fetched: File, isTheDamagedOne: () -> Boolean): Boolean

    /**
     * Removes this phone's copy of the stream of the file [fileId], whose
     * deleted record sync took. Sync calls it after its transaction, once
     * it found the record still deleted. The app's own writes go on beside
     * sync, so the app removes the stream only if its record is still
     * deleted when it holds the lock that its own writes of streams take.
     */
    suspend fun removeStream(fileId: String)

    /**
     * Whether the app wants the stream of the live file [fileId] fetched
     * now. An app whose files belong to other records says no while that
     * record is not here, or is deleted: a file that would show nowhere
     * is not fetched, so a server that hands out old files without their
     * records cannot fill the phone. Sync asks again at each look, so the
     * stream is fetched once the record comes. Called inside sync's
     * transaction.
     */
    suspend fun wantsStream(fileId: String): Boolean

    /**
     * Called once the app syncs with a new recovery key. The app seals its
     * file keys again under it, with `RecordWriter.sealFileKeyAgain`. A
     * file's record is held back until its wrapped key names that key.
     */
    suspend fun sealFileKeysAgain()
}

/**
 * The [SyncFiles] of an app that stores no files: none is on this phone,
 * none is wanted, and no file key is sealed. No record of such an app
 * names a stream or holds a file key.
 */
object NoSyncFiles : SyncFiles {
    override fun fileKeysOnlyOnThisPhone(): Boolean = false

    override fun hasStream(fileId: String, length: Long): Boolean = false

    override fun mayHaveStream(fileId: String, length: Long): Boolean = false

    override fun isMovingIn(fileId: String): Boolean = false

    /** Never called: [hasStream] finds none. */
    override fun openStream(fileId: String): InputStream = throw IllegalStateException("The app stores no files")

    /** No record names a stream, so none is wanted: it is deleted. */
    override suspend fun moveStreamIn(fileId: String, fetched: File): Boolean {
        fetched.delete()
        return false
    }

    override suspend fun replaceStream(fileId: String, fetched: File, isTheDamagedOne: () -> Boolean): Boolean = moveStreamIn(fileId, fetched)

    override suspend fun removeStream(fileId: String) = Unit

    override suspend fun wantsStream(fileId: String): Boolean = false

    override suspend fun sealFileKeysAgain() = Unit
}

/** False only if it is certain that [stream] is not a file of [length] bytes, for [SyncFiles.mayHaveStream]: a read of the storage can fail once. */
fun mayBeStored(stream: File, length: Long): Boolean = try {
    Files.readAttributes(stream.toPath(), BasicFileAttributes::class.java).let { it.isRegularFile && it.size() == length }
} catch (_: NoSuchFileException) {
    false
} catch (_: IOException) {
    true
}
