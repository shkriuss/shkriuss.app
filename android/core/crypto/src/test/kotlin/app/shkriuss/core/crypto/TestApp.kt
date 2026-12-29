package app.shkriuss.core.crypto

import app.shkriuss.core.crypto.fixtures.SoftwareHardwareKeys
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Thrown by [StoppingStore] where a test lets the app stop. */
internal class Stopped : IOException("The app stopped here")

/**
 * A [KeysetStore] that can stop before a chosen change, as if the app was
 * killed at that moment. It also records every change.
 */
internal class StoppingStore(private val files: KeysetStore) : KeysetStore {
    /** The change to stop before, counting replacements and removals from 1. Null: never stop. */
    var stopBeforeChange: Int? = null

    /**
     * The changes that were made, in order: the keyset name, with `-` in
     * front for a removal and `~` for a copy to the set-aside folder.
     * [NOTE] is the note of the recovery key.
     */
    val changes = mutableListOf<String>()

    /** Keysets whose files a read does not find, though the list shows them: as when Android cannot look at a file. */
    var unreadable: Set<KeysetName> = emptySet()

    /** Says for each look whether a file is missing that Android cannot tell then. Null: it always can. */
    var lookFails: ((KeysetName) -> Boolean)? = null

    /** Makes only the [n]th look whether [name] is missing fail from now on, counting from 1 ([lookFails]). */
    fun failOnlyLook(name: KeysetName, n: Int) {
        var looks = 0
        lookFails = { it == name && ++looks == n }
    }

    /** True to make the list of the files fail, as when Android cannot list the folder. */
    var listFails = false

    /** As [unreadable], for the note of the recovery key. */
    var noteIsUnreadable = false

    override fun read(name: KeysetName): ByteArray? = if (name in unreadable) null else files.read(name)

    override fun isMissing(name: KeysetName): Boolean = name !in unreadable && lookFails?.invoke(name) != true && files.isMissing(name)

    override fun isThere(name: KeysetName): Boolean = name !in unreadable && files.isThere(name)

    override fun replace(name: KeysetName, blob: ByteArray) {
        stopIfDue()
        files.replace(name, blob)
        changes += name.text
    }

    override fun delete(name: KeysetName) {
        stopIfDue()
        files.delete(name)
        changes += "-${name.text}"
    }

    override fun setAside(name: KeysetName) {
        stopIfDue()
        files.setAside(name)
        changes += "~${name.text}"
    }

    override fun tidy(): Set<KeysetName>? = if (listFails) null else files.tidy()

    override fun readNote(): ByteArray? = if (noteIsUnreadable) null else files.readNote()

    override fun isNoteMissing(): Boolean = !noteIsUnreadable && files.isNoteMissing()

    override fun replaceNote(bytes: ByteArray) {
        stopIfDue()
        files.replaceNote(bytes)
        changes += NOTE
    }

    private fun stopIfDue() {
        if (stopBeforeChange == changes.size + 1) throw Stopped()
    }

    companion object {
        /** What [changes] says for the note of the recovery key. */
        const val NOTE = "note"
    }
}

/**
 * One installed app in a test, named [appName]: its keyset files in
 * [folder] and its hardware keys. [open] is one run of the app. A new call is the app
 * started again, with nothing in memory.
 */
internal class TestApp(
    val folder: File,
    val hardware: SoftwareHardwareKeys = SoftwareHardwareKeys(),
    val appName: AppName = TestKeys.water,
) {
    /** The store of the last run, to stop it in the middle and to see what it changed. */
    lateinit var store: StoppingStore
        private set

    /** The vault of the last run, for what the tests look at directly. */
    lateinit var vault: KeyVault
        private set

    /** Keysets whose files the next runs cannot read, though they are listed ([StoppingStore.unreadable]). */
    var unreadable: Set<KeysetName> = emptySet()

    /** True to make the list of the files fail in the next runs ([StoppingStore.listFails]). */
    var listFails = false

    /** True if the next runs cannot read the note of the recovery key, though it may be there ([StoppingStore.noteIsUnreadable]). */
    var noteIsUnreadable = false

    /**
     * Says for each read of a keyset file in [folder] whether it fails, as
     * a read of storage can: the read throws [IOException]. It is asked at
     * each read, also by a run that started before it was set. Copies in
     * the set-aside folder are not asked about. Null: no read fails.
     */
    var readFails: ((KeysetName) -> Boolean)? = null

    /** Makes only the [n]th read of [name] from now on fail, counting from 1 ([readFails]). */
    fun failOnlyRead(name: KeysetName, n: Int) {
        var reads = 0
        readFails = { it == name && ++reads == n }
    }

    /** As [readFails], for a read that gives wrong bytes and no error: says what it gives for the bytes of a file. */
    var readsWrong: ((KeysetName, ByteArray) -> ByteArray)? = null

    /** Makes only the [n]th read of [name] from now on give wrong bytes, counting from 1 ([readsWrong]): only zeros, or what [wrong] makes of them. */
    fun misreadOnce(name: KeysetName, n: Int, wrong: (ByteArray) -> ByteArray = { ByteArray(it.size) }) {
        var reads = 0
        readsWrong = { read, bytes -> if (read == name && ++reads == n) wrong(bytes) else bytes }
    }

    companion object {
        /** The bytes of a keyset file as a wrong read gives them that names a hardware key which was never made. Its number has four bytes, after the header and the kind. */
        fun namesAnotherHardwareKey(file: ByteArray): ByteArray = file.copyOf().also { it[Header.SIZE + 4] = (it[Header.SIZE + 4].toInt() xor 0x40).toByte() }
    }

    /**
     * Files in [folder] that storage refuses to delete, by their names. As
     * [readFails], it counts also for a run that started before it was set.
     */
    var cannotDelete: Set<String> = emptySet()

    /**
     * True for a storage that makes a change in [folder] and then cannot
     * say that the change would survive a power loss.
     */
    var flushFails = false

    /** Makes only the next flush of [folder] fail, as [flushFails]: storage that fails for a moment. */
    var nextFlushFails = false

    /** Makes the next write of [name] fail as on a full phone: it can be started, and takes no byte. */
    fun fillPhoneFor(name: KeysetName) {
        Files.createSymbolicLink(File(folder, "${name.text}.tmp").toPath(), Path.of("/dev/full"))
    }

    /**
     * Breaks the storage under the file of [name]: Android says that the
     * file is there, and every read of it ends with a read error, in this
     * run and in every later one. A new file in its place is on whole
     * storage. The answer puts the old file back, as if the error had passed.
     */
    fun breakStorageUnder(name: KeysetName): () -> Unit {
        val file = File(folder, name.text).toPath()
        val whole = File("${folder.path}-$name").toPath()
        Files.move(file, whole, StandardCopyOption.REPLACE_EXISTING)
        breakStorageAt(file)
        return { Files.move(whole, file, StandardCopyOption.REPLACE_EXISTING) }
    }

    /** As [breakStorageUnder], for good, for the note of the recovery key. */
    fun breakStorageUnderNote() {
        Files.delete(note.toPath())
        breakStorageAt(note.toPath())
    }

    /** Linux answers a read at the start of this file with "Input/output error", as for a broken block. */
    private fun breakStorageAt(file: Path) {
        Files.createSymbolicLink(file, Path.of("/proc/self/mem"))
    }

    /** Starts the app. With [start] it also runs what an app does at start. */
    fun open(start: Boolean = true): ShkCrypto {
        val files = KeysetFiles(
            folder,
            readFile = { file ->
                val name = KeysetName.entries.firstOrNull { it.text == file.name && file.parentFile?.path == folder.path }
                if (name != null && readFails?.invoke(name) == true) throw IOException("The read stopped part way")
                val bytes = file.readBytes()
                val wrong = readsWrong
                if (name != null && wrong != null) wrong(name, bytes) else bytes
            },
            deleteFile = { file ->
                if (file.name in cannotDelete) throw IOException("The storage refused")
                Files.deleteIfExists(file.toPath())
            },
            flush = { directory ->
                if ((flushFails || nextFlushFails) && directory.path == folder.path) {
                    nextFlushFails = false
                    throw IOException("The folder could not be flushed")
                }
                KeysetFiles.flushNames(directory)
            },
        )
        store = StoppingStore(files).also {
            it.unreadable = unreadable
            it.listFails = listFails
            it.noteIsUnreadable = noteIsUnreadable
        }
        vault = KeyVault(appName, store, hardware)
        return ShkCrypto(vault).also { if (start) it.start() }
    }

    /** Where damaged keyset files are copied, next to [folder]. */
    val setAsideFolder: File get() = File(folder.path + KeysetFiles.SET_ASIDE_SUFFIX)

    /** The note of the recovery key, next to [folder]. */
    val note: File get() = File(folder.path + KeysetFiles.NOTE_SUFFIX)

    /** The hardware key the stored keyset names, or null. */
    fun keyOf(name: KeysetName): HardwareKeyRef? = KeysetFiles(folder).read(name)?.let { WrappedKeyset.keyOf(it, name) }

    /** The bytes of every keyset file, to check that nothing was changed. One on broken storage has none ([breakStorageUnder]). */
    fun snapshot(): Map<String, String> = folder.listFiles().orEmpty().sortedBy { it.name }.associate { file ->
        file.name to if (Files.isSymbolicLink(file.toPath())) "broken storage" else file.readBytes().toHex()
    }
}
