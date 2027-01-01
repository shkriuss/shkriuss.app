package app.shkriuss.core.photos.files

import android.app.Application
import android.database.SQLException
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.FileCrypto
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import java.util.concurrent.ConcurrentHashMap

/** The database file of the test's app, with the folder of its files. Robolectric gives each test a phone with nothing on it. */
internal fun testDatabaseFile(clock: TestClock = TestClock()): DatabaseWithFiles =
    DatabaseWithFiles(ApplicationProvider.getApplicationContext<Application>(), "test.db", "files", clock)

/** The thumbnail of the file [id], decrypted, as an app on the screen reads one. */
internal fun ThumbnailStore.read(id: String, files: FileCrypto): ByteArray? = stored(id)?.let { open(id, it, files) }

/**
 * The file records of an app, in memory: what an app's repository does
 * with its table, with no database. A record is the `id` of a file and its
 * wrapped key.
 */
internal class TestRecords(override val store: StreamStore = StreamStore(testDatabaseFile())) : FileRecords {
    private val ids = TestIdSource()

    /** The records: each file with its wrapped key. */
    val saved = ConcurrentHashMap<String, ByteArray>()

    /** The size of each file that has a record. */
    val sizes = ConcurrentHashMap<String, Long>()

    /** The new files that no record holds yet. */
    val held = ConcurrentHashMap<String, NewFile>()

    /** The `id` of every file being made, and of every new file. */
    val reserved: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** What [atFlush] said at each flush so far. */
    val flushes = mutableListOf<Boolean>()

    /** What a flush looks at. */
    var atFlush: () -> Boolean = { true }

    /** Whether a flush can be done now. */
    var canFlush: Boolean = true

    /** True while the database refuses to read the key of a file. */
    var isRefusing: Boolean = false

    /** The files that are left out of a page once it is read, so the page is shorter than was asked for. */
    val wiped = mutableSetOf<String>()

    /** Runs before a page of keys is read, with the `id` it starts after. */
    var beforePage: (afterId: String) -> Unit = {}

    /** Writes the record of [file], as an app's Save does. */
    fun save(file: NewFile) {
        saved[file.id] = file.wrappedKey
        sizes[file.id] = file.size
        held -= file.id
        reserved -= file.id
    }

    override suspend fun filesOfABackup(): List<FileSize> = sizes.toSortedMap().map { (id, size) -> FileSize(id, size) }

    override suspend fun wrappedKeyOf(id: String): ByteArray? {
        if (isRefusing) throw SQLException("refused")
        return saved[id] ?: held[id]?.wrappedKey
    }

    override fun reserveFileId(): String = ids.newId().also { reserved += it }

    override fun releaseFileId(id: String) {
        reserved -= id
    }

    override fun keepNewFile(file: NewFile) {
        held[file.id] = file
    }

    override fun hasNewFiles(): Boolean = reserved.isNotEmpty()

    override suspend fun fileKeysAfter(afterId: String, limit: Int): List<StoredFileKey> {
        beforePage(afterId)
        return saved.toSortedMap().filterKeys { it > afterId }.map { (id, key) -> StoredFileKey(id, key) }.take(limit).filter { it.id !in wiped }
    }

    override suspend fun sealAgain(
        id: String,
        mayGoOn: suspend () -> Boolean,
        needsNewSeal: (ByteArray) -> Boolean,
        sealAgain: (String, ByteArray) -> ByteArray,
    ): Boolean {
        if (!mayGoOn()) return false
        saved[id]?.let { if (needsNewSeal(it)) saved[id] = sealAgain(id, it) }
        return true
    }

    override suspend fun flushWrites(): Boolean {
        flushes += atFlush()
        return canFlush
    }
}
