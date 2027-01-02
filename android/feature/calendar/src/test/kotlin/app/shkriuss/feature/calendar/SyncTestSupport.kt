package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ExportedResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.Page
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import org.junit.rules.TemporaryFolder

/**
 * A sync server as far as Calendar's records go, in memory: of each record
 * the last version that was stored, under the number it got. It does not
 * store a record that changed after what the phone fetched, as
 * docs/architecture/sync-protocol.md, "Send", says. The phones that sync
 * with it have one recovery key.
 */
internal class TestServer(private val temporary: TemporaryFolder) {
    private class Stored(val number: Long, val blob: ByteArray)

    private val random = Random(7)
    private val stored = LinkedHashMap<UUID, Stored>()
    private var head = 0L
    private val recoveryKey by lazy { SoftwareKeysApp(temporary.newFolder(), CalendarServices.APP_NAME).crypto.setup.createRecoveryKey() }
    val id = newId()
    val epoch = newId()

    fun newId(): SyncId = SyncId(random.nextBytes(16))

    fun newFolder(): File = temporary.newFolder()

    /** The keys of a phone that has the recovery key of the others. */
    fun keys(): ShkCrypto = SoftwareKeysApp(temporary.newFolder(), CalendarServices.APP_NAME).crypto.also(::giveKeysTo)

    /** Gives [crypto] the recovery key of the others. */
    fun giveKeysTo(crypto: ShkCrypto) = crypto.setup.storeDerivedKeys(recoveryKey)

    /** Stores what [batch] brings, and gives the answer to it. */
    fun send(batch: ByteArray): ByteArray {
        val before = head
        val cursor = ByteBuffer.wrap(batch, 33, 8).long
        val results = ByteArrayOutputStream()
        val records = recordsOf(batch)
        for ((id, blob) in records) {
            if ((stored[id]?.number ?: 0) > cursor) {
                results.write(CHANGED_AFTER_CURSOR)
            } else {
                stored.remove(id)
                stored[id] = Stored(++head, blob)
                results.write(ByteBuffer.allocate(9).put(STORED).putLong(head).array())
            }
        }
        return ByteBuffer.allocate(37 + results.size()).put(0).put(epoch.toBytes()).putLong(before).putLong(head).putInt(records.size).put(results.toByteArray()).array()
    }

    /** The next page after the number [since], with [most] records at most. */
    fun fetch(since: Long, most: Int): ByteArray {
        val after = stored.entries.filter { it.value.number > since }
        val page = after.take(most)
        val through = page.lastOrNull()?.value?.number ?: since
        val out = ByteArrayOutputStream()
        out.write(ByteBuffer.allocate(38).put(0).put(epoch.toBytes()).putLong(since).putLong(through).put(if (after.size > page.size) 1 else 0).putInt(page.size).array())
        for ((id, record) in page) {
            out.write(ByteBuffer.allocate(28).putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).putLong(record.number).putInt(record.blob.size).array())
            out.write(record.blob)
        }
        return out.toByteArray()
    }

    companion object {
        private const val STORED: Byte = 0
        private const val CHANGED_AFTER_CURSOR = 1

        /** Each record of [batch], by its `id`, sealed. */
        fun recordsOf(batch: ByteArray): Map<UUID, ByteArray> {
            val reader = ByteBuffer.wrap(batch, 50, batch.size - 50)
            return (1..reader.getInt()).associate { UUID(reader.getLong(), reader.getLong()) to ByteArray(reader.getInt()).also { blob -> reader.get(blob) } }
        }
    }
}

/** What the Sync app does for the Calendar with [content] on [database]. */
internal class PhoneSync(private val server: TestServer, database: CalendarDatabase, private val content: CalendarSyncContent, clock: Clock) {
    private val keys = server.keys()
    private val client = SyncClient(database, content, SyncKeys.ofSealer(keys.records), clock, server.newFolder())
    private val call = CourierCall(1, server.id, server.epoch, server.newId(), keys.records.keyIds().current)

    init {
        // Before anything is stored: the first comparison of everything is over, and what comes later is ordinary.
        runBlocking {
            client.setOn(true)
            client.status(call)
        }
    }

    /** Gets every page from the server, [most] records on each, and gives how many records this phone took. */
    suspend fun fetch(most: Int = 100): Int {
        var taken = 0
        do {
            val page = server.fetch(client.status(call).cursor, most)
            val result = client.import(call, page)
            check(result is ImportResult.Taken) { "A page was dropped" }
            taken += result.records
        } while (checkNotNull(Page.read(page)).more)
        return taken
    }

    /** Gives the server what this phone has to send, and gives the `id`s of it. */
    suspend fun send(): List<String> {
        val batch = client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288)) as? ExportResult.Batch ?: return emptyList()
        check(client.exported(call, batch.token, server.send(batch.bytes)) == ExportedResult.TAKEN)
        return TestServer.recordsOf(batch.bytes).keys.map(UUID::toString)
    }

    /** One sync: what is new on the server comes, then what is new here goes. Gives how many records moved. */
    suspend fun sync(most: Int = 100): Int = fetch(most) + send().size
}

/**
 * A phone that syncs Calendar with [server], with records, snackbars and
 * **Undo**, but with no Android on it, so no alarms. [number] makes its
 * `id`s others than those of every other phone.
 */
internal class SyncingPhone(server: TestServer, number: Int, val clock: TestClock = clockAt(), val reminders: RecordedReminders = RecordedReminders()) {
    val database: CalendarDatabase = memoryDatabase()

    /** How often a write of Calendar's own would have poked the Sync app. */
    var pokes = 0

    /** How often the write-ahead file was checkpointed. */
    var checkpoints = 0

    /** While true, a checkpoint cannot finish, as while another reads. */
    var checkpointCannotFinish = false

    /** While not null, each checkpoint fails with it. */
    var checkpointFails: SQLException? = null
    private val ids: IdSource = TestIdSource().let { source -> IdSource { "%08x".format(number) + source.newId().drop(8) } }
    private val work: CoroutineContext = Dispatchers.Unconfined
    val repository = CalendarRepository(database, clock, ids, checkpoint = ::checkpoint, changed = { pokes++ })
    private val scope = CoroutineScope(SupervisorJob() + work)
    val snackbars = CalendarSnackbars(repository, scope, work)
    val content = CalendarSyncContent(
        database,
        clock,
        ids,
        reminders,
        deleteLost = { snackbars.inTurn { openUndo -> repository.deleteLost(openUndo) } },
        checkpoint = repository::checkpointAfterSync,
    )
    val sync = PhoneSync(server, database, content, clock)

    private fun checkpoint(): Boolean {
        checkpoints++
        checkpointFails?.let { throw it }
        return !checkpointCannotFinish
    }

    /** Adds [event] and gives its `id`. */
    suspend fun add(event: NewEvent): String {
        val before = database.events().every().map { it.record.id }.toSet()
        check(repository.addEvent(event) is Saved.Added)
        return database.events().every().map { it.record.id }.single { it !in before }
    }

    suspend fun addStandup(calendarId: String = MY_CALENDAR): String = add(newEvent("Standup", STANDUP, calendarId, place = "Room 2", reminders = listOf(15)))

    suspend fun rename(id: String, title: String) = check(repository.changeEvent(id, EventEdit(wasAllDay = false, title = title)) == Saved.Stored)

    suspend fun renameDate(id: String, day: String, title: String) =
        check(repository.changeDate(id, day(day), EventEdit(wasAllDay = false, title = title)) == Saved.Stored)

    suspend fun deleteDate(id: String, day: String): Undo = (repository.deleteDate(id, day(day)) as DateDelete.Deleted).undo

    /** **Delete** of the event [id], whose **Undo** then ends. */
    suspend fun deleteForGood(id: String) = repository.wipe(checkNotNull(repository.deleteEvent(id)))

    /** Deletes the event [id], with its **Undo** open in the snackbar. */
    suspend fun deleteWithUndo(id: String) =
        snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteEvent(id)?.let(CalendarMessage::Deleted) }

    /** A press of **Undo** in the snackbar. */
    suspend fun undo() = snackbars.undo().also { itIsWritten() }

    /** The snackbar with **Undo** goes, and what it deleted is wiped. */
    suspend fun endUndo() = snackbars.endUndo().also { itIsWritten() }

    private suspend fun itIsWritten() = scope.coroutineContext.job.children.toList().joinAll()

    /** Each day from 16 November to 14 December on which something shows, with the title. */
    suspend fun shown(): List<String> {
        val records = repository.records(NOV_16, day("2026-12-14")).first().getOrThrow()
        return Occurrences.between(records, NOV_16, day("2026-12-14"), TBILISI).map { "${it.originalDay} ${it.item.title}" }.sorted()
    }

    /** The calendars and what is shown. */
    suspend fun list(): CalendarList = repository.calendarList().first().getOrThrow()

    /** Takes [row] as sync would, in a transaction of its own, but does nothing after it. */
    suspend fun take(row: Record<*>) = database.withWriteTransaction { content.take(checkNotNull(content.read(1, CalendarBackupCodec.encode(row)))) { _, _ -> 0 } }

    fun close() = database.close()
}

/** Keeps what the reminders are told to follow after each page, in place of the reminders. */
internal class RecordedReminders : ReminderFollower by ReminderFollower.None {
    /** Each call, with the items that came. */
    val followed = mutableListOf<List<ItemFromSync>>()

    /** While not null, each call fails with it. */
    var fails: Exception? = null

    override suspend fun followingAPage(came: List<ItemFromSync>) {
        fails?.let { throw it }
        followed += came
    }
}
