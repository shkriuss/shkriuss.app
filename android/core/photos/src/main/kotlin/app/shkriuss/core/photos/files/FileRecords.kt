package app.shkriuss.core.photos.files

/**
 * What an app answers about the records of its files. The app has the
 * table of the files, with every write to it; this part of `core/photos`
 * has their streams, and knows a file only by its `id` and its length.
 * The app's repository implements it. Nothing here has a default: an app
 * that forgot one of these could lose the key of a file, and with it the
 * file (ADR 0054, "`core/photos`, and later Drive and Photos").
 */
interface FileRecords {
    /** The streams of the files. */
    val store: StreamStore

    /**
     * The wrapped key of the file [id]: of its record if it is not deleted,
     * or of the new file that has no record yet. Null if it is neither, as
     * a file deleted meanwhile.
     */
    suspend fun wrappedKeyOf(id: String): ByteArray?

    /**
     * Every file whose stream a backup holds: those with a record that is
     * not deleted. [FilesLook] reads each before a backup.
     */
    suspend fun filesOfABackup(): List<FileSize>

    /**
     * The `id` of a file being made, reserved until [releaseFileId], or
     * until its record is written or the app drops the file: its stream is
     * written under it first. While it is reserved, no sweep removes its
     * stream or its part.
     */
    fun reserveFileId(): String

    /** Ends the reservation of [id], whose making failed or came too late: nothing of it is kept. */
    fun releaseFileId(id: String)

    /** Keeps [file], whose stream is stored, until the app writes its record or drops it. Its `id` stays reserved. */
    fun keepNewFile(file: NewFile)

    /**
     * True while a file is being made, or is kept with no record yet: its
     * key is wrapped, and no record says so. The move of the file keys does
     * not end then: it would delete the only key that opens the file.
     */
    fun hasNewFiles(): Boolean

    /**
     * Up to [limit] files that hold a wrapped key, deleted ones whose
     * content is not wiped too, each with its key: those whose `id` comes
     * after [afterId], in the order of their `id`s. An empty list says that
     * no such file is left: [FileKeyMove] ends there, and the old keys go. A
     * list shorter than [limit] says nothing of the files after it.
     */
    suspend fun fileKeysAfter(afterId: String, limit: Int): List<StoredFileKey>

    /**
     * Writes the file [id] with its key sealed again by [sealAgain], in a
     * transaction of its own, with `updatedAt` as it was
     * (`RecordWriter.sealFileKeyAgain`). [needsNewSeal] is asked again
     * inside the transaction, so a key that changed meanwhile is left as it
     * is. So is [mayGoOn], before any key is looked at: the wait for the
     * transaction can be long. False if it said no: nothing was written.
     */
    suspend fun sealAgain(
        id: String,
        mayGoOn: suspend () -> Boolean,
        needsNewSeal: (ByteArray) -> Boolean,
        sealAgain: (String, ByteArray) -> ByteArray,
    ): Boolean

    /**
     * Flushes every write so far to storage, with a checkpoint. A write is
     * not flushed when it ends, so a power loss can take it back.
     * [FileKeyMove] asks for this before it deletes the old keys. False if
     * it could not be done now.
     */
    suspend fun flushWrites(): Boolean
}

/**
 * A file whose stream is stored under its reserved [id], and whose record
 * the app has not written yet. Its wrapped key stays here, in memory,
 * until then. Only [NewFileWriter] makes one, but for tests.
 */
class NewFile(
    /** The reserved `id` of its record, which also names its stream. */
    val id: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
    /** Its file key, wrapped. Only `core/crypto` opens it. */
    val wrappedKey: ByteArray,
)

/** The size of one file, which gives the length of its stream. */
data class FileSize(
    /** The `id` of its record, which also names its stream. */
    val id: String,
    /** Its length in bytes, before encryption. */
    val size: Long,
)

/** The wrapped key in the record of the file [id], as the move of the file keys reads it. */
class StoredFileKey(
    /** The `id` of the record. */
    val id: String,
    /** Its file key, wrapped. */
    val wrappedKey: ByteArray,
)
