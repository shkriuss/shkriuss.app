package app.shkriuss.core.sync

import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/*
 * What the tests of the section "Sync" share: Lists with sync, with or
 * without keys, and a Sync app that a test controls.
 */

/** Lists on this phone, for the section "Sync": its database, its [SyncClient], and the key ID it syncs with. */
class SectionApp(root: File, clock: Clock, keys: Boolean = true) {
    val database: ListsDatabase = inMemoryTestDatabaseBuilder<ListsDatabase>(InstrumentationRegistry.getInstrumentation().targetContext).build()
    private val crypto = SoftwareKeysApp(File(root, "keys"), LISTS).crypto.also { crypto ->
        if (keys) crypto.setup.storeDerivedKeys(SoftwareKeysApp(File(root, "words"), LISTS).crypto.setup.createRecoveryKey())
    }
    val items = RecordWriter(database, database.items(), TestClock(), TestIdSource())
    private val attachments = RecordWriter(database, database.attachments(), TestClock(), TestIdSource())
    private val content = ListsContent(database, items, attachments, File(root, "streams")) { crypto.records.keyIds().current }
    val client = SyncClient(
        database,
        content,
        SyncKeys.ofSealer(crypto.records),
        clock,
        File(root, "fetch"),
    )

    /** The current key ID of the app's `record` keyset. Only with keys. */
    val keyId get() = crypto.records.keyIds().current

    /** Adds a file with [bytes] as its stream, sealed by the current key: a stream the server does not have yet. */
    suspend fun addFile(bytes: ByteArray) {
        val id = attachments.reserveId()
        content.streamFile(id).apply { parentFile?.mkdirs() }.writeBytes(bytes)
        attachments.create(id) { fields, number -> AttachmentEntity(fields, number, "photo.jpg", bytes.size.toLong(), keyId.value, "key") }
        attachments.release(id)
    }

    fun close() = database.close()
}

/** Waits up to five seconds for a state that [condition] accepts, and returns it. */
fun <T> StateFlow<T>.await(condition: (T) -> Boolean): T = runBlocking {
    withTimeout(5_000) { first(condition) }
}

/** A Sync app that a test controls: whether it passes the check, what it answers to `state`, and the pokes it got. */
class FakeSyncApp(
    var passes: Boolean = false,
    var answer: SyncAppAnswer = SyncAppAnswer.NotInstalled,
) : SyncApp {
    /** How many pokes it got. */
    val pokes = AtomicInteger()

    /** What **Open Sync** gets while it passes. */
    val opens: Intent = Intent("open.sync")

    /** Runs before each check of the Sync app, so that a test can hold a read there. */
    @Volatile
    var beforePasses: () -> Unit = {}

    /** Runs before each question for `state`, so that a test can hold the Sync app's answer. */
    @Volatile
    var beforeState: () -> Unit = {}

    /** Runs before each poke, so that a test can hold a write there. */
    @Volatile
    var beforePoke: () -> Unit = {}

    override fun passes(): Boolean {
        beforePasses()
        return passes
    }

    override fun state(): SyncAppAnswer {
        beforeState()
        return answer
    }

    override fun poke(): Boolean {
        beforePoke()
        pokes.incrementAndGet()
        return passes
    }

    override fun openIntent(): Intent? = if (passes) opens else null
}
