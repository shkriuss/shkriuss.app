package app.shkriuss.core.crypto

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Where the wrapped keysets of one app are stored. The real one is
 * [KeysetFiles]. Tests wrap it to stop in the middle of a change.
 */
internal interface KeysetStore {
    /** The stored blob of [name], or null if there is none, or if it cannot be read now. */
    fun read(name: KeysetName): ByteArray?

    /**
     * True only if Android says for certain that no file of [name] is
     * there. False if there is one, and also if Android cannot say: then
     * [read] gives null though the file may be there.
     */
    fun isMissing(name: KeysetName): Boolean

    /**
     * True only if Android says for certain that a file of [name] is
     * there, whether it can be read or not. False if there is none, and
     * also if Android cannot say.
     */
    fun isThere(name: KeysetName): Boolean

    /**
     * Stores [blob] as [name], so that after a stop either the old blob or
     * the new one is there, whole. That holds also when it fails: it
     * throws [BlobException] if it is not sure that the new blob is stored.
     */
    fun replace(name: KeysetName, blob: ByteArray)

    /**
     * Removes the stored blob of [name], if there is one. Throws
     * [BlobException] if it is not sure that none is there afterwards.
     */
    fun delete(name: KeysetName)

    /**
     * Copies the stored blob of [name] to the set-aside folder, before a
     * damaged keyset is written over or given up. The stored blob stays
     * where it is. A set-aside file is never written over, and a blob
     * whose exact bytes are set aside already is not copied again.
     * Throws [BlobException] if the file may be there but cannot be read
     * now, or if no copy can be made or compared now: then the caller must
     * not write over it.
     */
    fun setAside(name: KeysetName)

    /**
     * Removes what a stopped [replace] left behind, as far as that is
     * possible now, and returns the keysets whose files the store holds.
     * Returns null if the store cannot be listed, or holds something this
     * code does not know. Then nobody can say that every keyset was seen,
     * and no hardware key may be deleted.
     */
    fun tidy(): Set<KeysetName>?

    /**
     * The bytes of the note of the recovery key ([KeyVault.notedKeyId]), or
     * null if there is none, or if it cannot be read now.
     */
    fun readNote(): ByteArray?

    /** As [isMissing], for the note of the recovery key. */
    fun isNoteMissing(): Boolean

    /** Stores [bytes] as the note of the recovery key, as [replace] stores a keyset. */
    fun replaceNote(bytes: ByteArray)
}

/**
 * The keyset files: one file per keyset in the folder `shk-keys/` inside
 * the app's no-backup files folder. A file has the name of its keyset.
 *
 * Damaged keyset files are copied to [setAsideFolder] before they are
 * written over or given up, as `<name>-<n>`, and kept there. It is a
 * folder of its own, next to [folder], because [tidy] counts any file in
 * [folder] that it does not know as "could not read every header". For
 * the same reason, and because what loses the files in [folder] should not
 * reach it, the note of the recovery key is a file next to [folder] too.
 *
 * [readFile] reads the bytes of one file. Tests give one that fails, as
 * storage can when a file cannot be opened or a read stops part way.
 * [deleteFile] deletes one file in [folder], if it is there. [flush]
 * writes a folder's names to storage, so that a rename or a removal in it
 * survives a power loss. Tests give ones that fail, as a full or a failing
 * storage can.
 */
internal class KeysetFiles(
    private val folder: File,
    private val setAsideFolder: File = File(folder.path + SET_ASIDE_SUFFIX),
    private val readFile: (File) -> ByteArray = File::readBytes,
    private val deleteFile: (File) -> Unit = { Files.deleteIfExists(it.toPath()) },
    private val flush: (File) -> Unit = ::flushNames,
) : KeysetStore {
    private val note = File(folder.path + NOTE_SUFFIX)

    override fun read(name: KeysetName): ByteArray? = readIfPossible(File(folder, name.text))

    override fun readNote(): ByteArray? = readIfPossible(note)

    // A file that cannot be opened or read now is one Android cannot look at: null, and isMissing stays false.
    private fun readIfPossible(file: File): ByteArray? = try {
        if (file.isFile) readFile(file) else null
    } catch (_: IOException) {
        null
    }

    // notExists is false both for a file that is there and for one whose details cannot be read.
    override fun isMissing(name: KeysetName): Boolean = Files.notExists(File(folder, name.text).toPath())

    // The details of a file can be read though its bytes cannot: they lie at another place of the storage.
    override fun isThere(name: KeysetName): Boolean = File(folder, name.text).isFile

    override fun isNoteMissing(): Boolean = Files.notExists(note.toPath())

    override fun replace(name: KeysetName, blob: ByteArray) = replace(File(folder, name.text), folder, blob)

    override fun replaceNote(bytes: ByteArray) = replace(note, note.absoluteFile.parentFile!!, bytes)

    /**
     * Rule 6 of "Rules for making, replacing and losing a hardware key":
     * write a new file, flush it to storage, rename it over the old one,
     * flush the folder. [file] is in the folder [directory].
     */
    private fun replace(file: File, directory: File, bytes: ByteArray) {
        val temporary = File(file.path + TEMPORARY)
        try {
            directory.mkdirs()
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            flush(directory)
        } catch (_: IOException) {
            // Only the rename touches the old file, and it does all or nothing. Without it, the new file is of no use.
            deleteLeftOver(temporary)
            throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        }
    }

    /**
     * Deletes the file and flushes the folder. The folder is flushed also
     * when the file is gone already: the call that deleted it may have
     * failed just before that, and a power loss could then bring the file
     * back.
     */
    override fun delete(name: KeysetName) {
        try {
            // Not File.exists(): it says "no" also for a file that Android cannot look at now.
            deleteFile(File(folder, name.text))
            if (!Files.notExists(folder.toPath())) flush(folder)
        } catch (_: IOException) {
            throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        }
    }

    /**
     * Writes the copy as a new file, flushes it, renames it to the next
     * free number without replacing anything, and flushes the folder. A
     * copy that is there already is not made again, but the folder is
     * flushed: the call that made it may have failed just before that.
     */
    override fun setAside(name: KeysetName) {
        // Rule 2: damaged bytes are kept. A file that cannot be read now stops the caller before it writes over it.
        val blob = read(name) ?: if (isMissing(name)) return else throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        try {
            copyAside(name, blob)
        } catch (_: IOException) {
            // No copy is sure: the caller stops before it writes over or removes the damaged file.
            throw BlobException(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW)
        }
    }

    private fun copyAside(name: KeysetName, blob: ByteArray) {
        setAsideFolder.mkdirs()
        val numbered = setAsideFolder.listFiles().orEmpty()
            .filter { it.isFile && it.name.startsWith("${name.text}-") }
            .mapNotNull { file -> file.name.removePrefix("${name.text}-").toIntOrNull()?.let { it to file } }
        if (numbered.none { (_, file) -> readFile(file).contentEquals(blob) }) {
            val number = (numbered.maxOfOrNull { it.first } ?: 0) + 1
            val temporary = File(setAsideFolder, "${name.text}-$number$TEMPORARY")
            FileOutputStream(temporary).use { output ->
                output.write(blob)
                output.fd.sync()
            }
            // No REPLACE_EXISTING: the move fails rather than write over a set-aside file.
            Files.move(temporary.toPath(), File(setAsideFolder, "${name.text}-$number").toPath())
        }
        flush(setAsideFolder)
    }

    override fun tidy(): Set<KeysetName>? {
        // A list that failed says nothing: the folder may hold every keyset. A missing folder looks the same as one
        // that cannot be read, so it says nothing either. Its keys are deleted at a later start, once a file is there.
        val files = folder.listFiles() ?: return null
        val listed = mutableSetOf<KeysetName>()
        var known = true
        files.forEach { file ->
            val name = KeysetName.entries.firstOrNull { it.text == file.name }
            when {
                // Each look is a new one and can fail for a moment. So only the whole name of a left-over file lets it be
                // deleted. A keyset file that Android could not look at counts as not seen.
                file.isFile && name != null -> listed += name
                file.isFile && KeysetName.entries.any { it.text + TEMPORARY == file.name } -> deleteLeftOver(file)
                else -> known = false
            }
        }
        return if (known) listed else null
    }

    /**
     * Deletes [temporary], which a [replace] that did not get to its rename
     * left behind. No keyset is lost with it: the file it was to replace is
     * whole, and nothing uses a new keyset before it is stored.
     *
     * If storage refuses that now, the app goes on, and the next start
     * tries again. The file is no reason to keep a hardware key either: no
     * code reads it. But it must go in the end: one that a stopped
     * [AppLock.turnOff] left holds the file keys under a key that needs no
     * prompt.
     */
    private fun deleteLeftOver(temporary: File) {
        try {
            deleteFile(temporary)
        } catch (_: IOException) {
            // The next start tries again.
        }
    }

    companion object {
        private const val TEMPORARY = ".tmp"

        /** The set-aside folder is the keyset folder's name with this added: `shk-keys-set-aside`. */
        const val SET_ASIDE_SUFFIX = "-set-aside"

        /** The note of the recovery key has the keyset folder's name with this added: `shk-keys-recovery-key-id`. */
        const val NOTE_SUFFIX = "-recovery-key-id"

        /** Writes the names in [directory] to storage. */
        fun flushNames(directory: File) {
            FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
        }
    }
}
