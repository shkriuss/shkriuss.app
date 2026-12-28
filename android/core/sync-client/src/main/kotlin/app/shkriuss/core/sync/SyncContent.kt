package app.shkriuss.core.sync

import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.crypto.RecordKeyIds
import app.shkriuss.core.crypto.RecordSealer
import app.shkriuss.core.data.SyncTaken
import app.shkriuss.core.data.isDeleted
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

/**
 * What one data app gives to sync and takes from it. Each data app
 * implements it once, as it implements `BackupContent`. `core/sync-client`
 * knows no table and no record type of any app, so everything that is the
 * app's own goes through here (docs/architecture/sync-protocol.md).
 *
 * Every function that reads or writes records is called inside a
 * transaction of the app's database that sync holds. It must use the same
 * database, through the DAOs and `RecordWriter`.
 */
interface SyncContent {
    /** The app's data version: the same number as in its backups. */
    val dataVersion: Int

    /**
     * True if the app wipes the content of deleted records (ADR 0042).
     * Such an app sends a deleted record only in its wiped form.
     */
    val wipes: Boolean

    /**
     * Up to [limit] records of every table whose change number is above
     * [afterChangeNumber], deleted ones included, lowest change number
     * first. Only the IDs and the change numbers, so that a long list
     * costs little memory.
     */
    suspend fun changesSince(afterChangeNumber: Long, limit: Int): List<SyncChange>

    /** The record with [id], in whichever table holds it, deleted or not. Null if none is stored. */
    suspend fun find(id: String): SyncRecord?

    /**
     * Reads a record that came through sync, sealed by an app of data
     * version [dataVersion], which is never above the app's own. Returns
     * the record as this version of the app holds it, or null if it breaks
     * a check that a record of a backup of that data version must pass: a
     * type the app does not have in that version, or content that is not
     * valid. A record of a lower version is read by the app's reader for
     * that version, as in a restore.
     */
    fun read(dataVersion: Int, entry: BackupRecord): SyncRecord?

    /**
     * Writes [record], which [read] gave, with `RecordWriter.takeFromSync`
     * of its table. [tie] gets the stored record and [record], both as
     * [SyncRecord], when their `updatedAt` is the same. [yields] gets the
     * stored record, as [SyncRecord], when it would win: true writes
     * [record] over it all the same. The app passes both answers on, and
     * the answer of the write.
     */
    suspend fun take(
        record: SyncRecord,
        yields: (stored: SyncRecord) -> Boolean = { false },
        tie: (stored: SyncRecord, came: SyncRecord) -> Int,
    ): SyncTaken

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
     * was found damaged. An app whose restore moves streams in answers
     * this: what sync knows of the one that is here is not about the one
     * that comes.
     */
    fun isMovingIn(fileId: String): Boolean = false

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
     * length of the record only on a yes. An app with files answers this.
     * One that does not keeps the damaged stream.
     */
    suspend fun replaceStream(fileId: String, fetched: File, isTheDamagedOne: () -> Boolean): Boolean = moveStreamIn(fileId, fetched)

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
    suspend fun wantsStream(fileId: String): Boolean = true

    /**
     * Called after each page that sync took, once its transaction is
     * written, outside it, and before [afterImport] for the last page. An
     * app whose state of this phone only follows its records, as the
     * entries of Reminders do, follows the records of the page here, so
     * that nothing runs on what the page made old. It changes no record,
     * and must not throw: what it leaves undone, [afterImport] does. Most
     * apps have nothing to do here.
     */
    suspend fun afterPage() = Unit

    /**
     * Called after the last page of a fetch, outside its transaction. The
     * app sets its alarms again, as after a restore. It changes no record.
     */
    suspend fun afterImport()

    /**
     * Called once the app syncs with a new recovery key. The app seals its
     * file keys again under it, with `RecordWriter.sealFileKeyAgain`. A
     * file's record is held back until its wrapped key names that key.
     */
    suspend fun sealFileKeysAgain()
}

/** False only if it is certain that [stream] is not a file of [length] bytes, for [SyncContent.mayHaveStream]: a read of the storage can fail once. */
fun mayBeStored(stream: File, length: Long): Boolean = try {
    Files.readAttributes(stream.toPath(), BasicFileAttributes::class.java).let { it.isRegularFile && it.size() == length }
} catch (_: NoSuchFileException) {
    false
} catch (_: IOException) {
    true
}

/** One change that [SyncContent.changesSince] lists: a record's ID and its change number. */
class SyncChange(val id: String, val changeNumber: Long) {
    override fun toString(): String = "SyncChange($changeNumber)"
}

/**
 * One record as sync sees it.
 *
 * - [entry] is the record as the app writes it into a backup, in its own
 *   data version: its type, its four fields and its content.
 * - [isFile] is true for the record of a file.
 * - [streamLength] is the length of the file's stored stream, as the
 *   record's own size gives it. It is there exactly for a file's record
 *   that is not wiped.
 * - [wrappedKeyId] is the key ID that the record's wrapped file key
 *   names in its bytes 6 to 9, if it holds one.
 * - [wiped] is true for a deleted record in its wiped form (ADR 0042).
 * - [changeNumber] is the stored record's change number, or 0 for one
 *   that came through sync.
 */
class SyncRecord(
    val entry: BackupRecord,
    val isFile: Boolean = false,
    val streamLength: Long? = null,
    val wrappedKeyId: KeyId? = null,
    val wiped: Boolean = false,
    val changeNumber: Long = 0,
) {
    init {
        require(streamLength == null || (isFile && !wiped && streamLength >= 0)) { "Only a file's record that is not wiped has a stream" }
        require(!wiped || entry.fields.isDeleted) { "Only a deleted record is wiped" }
    }

    /** The record's ID. */
    val id: String get() = entry.fields.id

    /** True once the record is deleted. */
    val isDeleted: Boolean get() = entry.fields.isDeleted

    /** Names the record and never shows what is in it. */
    override fun toString(): String = "SyncRecord(${entry.type})"
}

/**
 * The keys that seal and open sealed records. An app gives sync its
 * [RecordSealer] through [ofSealer].
 */
interface SyncKeys {
    /**
     * The key IDs of the app's `record` keyset. Throws
     * `BlobException` if the app has no keys yet or cannot read them now.
     */
    fun keyIds(): RecordKeyIds

    /** Seals [plaintext] for the record [recordId] with the current key. */
    fun seal(recordId: String, plaintext: ByteArray): ByteArray

    /** Opens a sealed record. Throws `BlobException` with the answer. */
    fun open(recordId: String, blob: ByteArray): ByteArray

    /** The keys of an app's [RecordSealer]. */
    companion object {
        /** Sync's view of [sealer]. */
        fun ofSealer(sealer: RecordSealer): SyncKeys = object : SyncKeys {
            override fun keyIds(): RecordKeyIds = sealer.keyIds()

            override fun seal(recordId: String, plaintext: ByteArray): ByteArray = sealer.seal(recordId, plaintext)

            override fun open(recordId: String, blob: ByteArray): ByteArray = sealer.open(recordId, blob)
        }
    }
}
