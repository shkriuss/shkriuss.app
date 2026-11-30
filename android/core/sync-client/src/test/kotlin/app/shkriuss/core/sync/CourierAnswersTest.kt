package app.shkriuss.core.sync

import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A data app's answers to the courier calls, as bundles and pipes, as the
 * Sync app makes them (docs/architecture/sync-protocol.md, "Names of the
 * calls"): what each call reads, what it gives, and what gets no answer.
 * The calls themselves are the tests of [SyncClient]; here they only pass
 * through.
 */
@RunWith(RobolectricTestRunner::class)
class CourierAnswersTest : SyncTest() {
    /**
     * Robolectric's pipes never block, so the work on a pipe runs at once,
     * as it would once the other side reads. The drain of a write end runs
     * when its stream is finished, once the other side has written it all.
     */
    private class StepWorker(private val drainEnds: Boolean = true) : PipeWorker {
        override fun start(name: String, work: () -> Unit): PipeWorker.Running {
            if (name != "sync-write-stream") {
                work()
                return PipeWorker.Running { true }
            }
            var done = false
            return PipeWorker.Running {
                // A drain that does not end, as while the Sync app still holds its write end.
                if (!done && drainEnds) {
                    done = true
                    work()
                }
                done
            }
        }
    }

    private fun answers(device: TestDevice, drainEnds: Boolean = true) = CourierAnswers(device.client, StepWorker(drainEnds))

    /** What every call of the Sync app carries, as [device] would get it. */
    private fun extras(device: TestDevice, version: Int = Courier.VERSION): Bundle {
        val call = device.call()
        return Bundle().apply {
            putInt(Courier.VERSION_KEY, version)
            putByteArray(Courier.SERVER_ID, call.serverId.toBytes())
            putByteArray(Courier.EPOCH, call.epoch.toBytes())
            putByteArray(Courier.DEVICE_ID, call.deviceId.toBytes())
            putInt(Courier.KEY_ID, call.serverKeyId.value)
        }
    }

    private fun CourierAnswers.ask(method: String, extras: Bundle): Bundle? = answer(method, extras, fromThisProcess = true)

    private fun exportExtras(device: TestDevice) = extras(device).apply {
        putBoolean(Courier.COMPARISON, false)
        putInt(Courier.MOST_RECORDS, SyncFormat.MOST_RECORDS)
        putInt(Courier.MOST_BYTES, server.mostBytes)
    }

    private fun readAll(descriptor: ParcelFileDescriptor): ByteArray = ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }

    private fun descriptorOf(answer: Bundle?): ParcelFileDescriptor {
        val descriptor = answer?.getParcelable(Courier.DESCRIPTOR, ParcelFileDescriptor::class.java)
        assertNotNull("the answer gives a pipe", descriptor)
        return descriptor!!
    }

    /** A read end that gives [bytes], as the Sync app hands over a page. */
    private fun pageEnd(bytes: ByteArray): ParcelFileDescriptor {
        val (read, write) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }
        ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(bytes) }
        return read
    }

    @Test
    fun statusGivesTheLayoutThatTheSyncAppReads() = runBlocking<Unit> {
        val phone = device("phone")
        val bytes = answers(phone).ask(Courier.STATUS, extras(phone))?.getByteArray(Courier.BYTES)
        assertNotNull(bytes)
        val status = StatusLayout.read(bytes!!)
        assertNotNull("the Sync app reads it", status)
        assertTrue(status!!.isOn)
    }

    @Test
    fun anotherVersionIsRefusedFirstAndACallThatBreaksItsArgumentsGetsNoAnswer() = runBlocking<Unit> {
        val phone = device("phone")
        val answers = answers(phone)
        val update = answers.ask(Courier.STATUS, Bundle().apply { putInt(Courier.VERSION_KEY, 2) })
        assertEquals(Refusal.UPDATE.name, update?.getString(Courier.REFUSAL))
        assertEquals("a refusal holds nothing else", setOf(Courier.REFUSAL), update?.keySet())

        assertNull("no extras", answers.answer(Courier.STATUS, null, fromThisProcess = true))
        assertNull("no version", answers.ask(Courier.STATUS, extras(phone).apply { remove(Courier.VERSION_KEY) }))
        assertNull("a version of another type", answers.ask(Courier.STATUS, extras(phone).apply { putString(Courier.VERSION_KEY, "1") }))
        assertNull("another call", answers.ask("drop", extras(phone)))
        assertNull("a call of the Sync app's provider", answers.ask(Courier.POKE, extras(phone)))
        assertNull("no server ID", answers.ask(Courier.STATUS, extras(phone).apply { remove(Courier.SERVER_ID) }))
        assertNull("a short epoch", answers.ask(Courier.STATUS, extras(phone).apply { putByteArray(Courier.EPOCH, ByteArray(15)) }))
        assertNull("a key ID of another type", answers.ask(Courier.STATUS, extras(phone).apply { putLong(Courier.KEY_ID, 1) }))
        assertNull("no kind of batch", answers.ask(Courier.EXPORT, exportExtras(phone).apply { remove(Courier.COMPARISON) }))
        assertNull("no record", answers.ask(Courier.EXPORT, exportExtras(phone).apply { putInt(Courier.MOST_RECORDS, 0) }))
        assertNull("101 records", answers.ask(Courier.EXPORT, exportExtras(phone).apply { putInt(Courier.MOST_RECORDS, 101) }))
        assertNull("49 bytes", answers.ask(Courier.EXPORT, exportExtras(phone).apply { putInt(Courier.MOST_BYTES, 49) }))
        assertNull("more than a page", answers.ask(Courier.EXPORT, exportExtras(phone).apply { putInt(Courier.MOST_BYTES, 524_289) }))
        assertNull("no page", answers.ask(Courier.IMPORT, extras(phone)))
        assertNull("a file ID of 15 bytes", answers.ask(Courier.READ_STREAM, extras(phone).apply { putByteArray(Courier.FILE_ID, ByteArray(15)) }))
        assertNull("no token", answers.ask(Courier.EXPORTED, extras(phone).apply { putByteArray(Courier.ANSWER, ByteArray(1)) }))
    }

    @Test
    fun aBatchGoesOutThroughAPipeAndTheServersAnswerComesBack() = runBlocking<Unit> {
        val phone = device("phone")
        phone.addItem("Milk")
        val answers = answers(phone)

        val exported = answers.ask(Courier.EXPORT, exportExtras(phone))
        assertEquals(Courier.RESULT_BATCH, exported?.getString(Courier.RESULT))
        val batch = readAll(descriptorOf(exported))
        assertNotNull("the Sync app reads it", ExportedBatch.read(batch, SyncFormat.MOST_RECORDS, server.mostBytes))

        val answer = server.send(LISTS.value, phone.deviceId, batch.copyOfRange(17, batch.size))
        val token = ByteBuffer.wrap(batch, 9, 8).long
        val taken = answers.ask(Courier.EXPORTED, extras(phone).apply {
            putLong(Courier.TOKEN, token)
            putByteArray(Courier.ANSWER, answer)
        })
        assertEquals(ExportedResult.TAKEN.name, taken?.getString(Courier.RESULT))
        assertEquals(Courier.RESULT_NOTHING, answers.ask(Courier.EXPORT, exportExtras(phone))?.getString(Courier.RESULT))
    }

    @Test
    fun aPageComesInThroughAPipeWhichTheAppCloses() = runBlocking<Unit> {
        val phone = device("phone")
        phone.addItem("Milk")
        phone.run()
        val tablet = device("tablet", join = false)
        val status = tablet.status()
        val page = server.fetch(LISTS.value, tablet.deviceId, status.cursor, status.known, tablet.epoch, SyncFormat.MOST_RECORDS)
        val end = pageEnd(page)

        val taken = answers(tablet).ask(Courier.IMPORT, extras(tablet).apply { putParcelable(Courier.PAGE, end) })

        assertEquals(Courier.RESULT_TAKEN, taken?.getString(Courier.RESULT))
        assertEquals(1, taken?.getInt(Courier.RECORDS))
        assertEquals(tablet.status().cursor, taken?.getLong(Courier.CURSOR))
        assertEquals(phone.records(), tablet.records())
        assertThrows("every taker closes its end", IllegalStateException::class.java) { end.fd }
    }

    @Test
    fun aPageLargerThanAnyPageIsDroppedUnreadAndAPageOfAnAppWithSyncOffIsRefused() = runBlocking<Unit> {
        val phone = device("phone")
        val tooLarge = ByteArray(38 + 100 * 28 + 524_288 + 1)
        val dropped = answers(phone).ask(Courier.IMPORT, extras(phone).apply { putParcelable(Courier.PAGE, pageEnd(tooLarge)) })
        assertEquals(Courier.RESULT_DROPPED, dropped?.getString(Courier.RESULT))

        val off = device("off", on = false)
        val refused = answers(off).ask(Courier.IMPORT, extras(off).apply { putParcelable(Courier.PAGE, pageEnd(ByteArray(10))) })
        assertEquals(Refusal.OFF.name, refused?.getString(Courier.REFUSAL))
    }

    @Test
    fun streamsAreListedReadAndWrittenThroughPipes() = runBlocking<Unit> {
        val bytes = ByteArray(10_000) { it.toByte() }
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        phone.sendAll(comparison = false)
        val fileId = RecordIds.toBytes(file.record.id)
        val phoneAnswers = answers(phone)

        val listed = StreamListLayout.read(readAll(descriptorOf(phoneAnswers.ask(Courier.STREAMS, extras(phone)))))
        assertNotNull("the Sync app reads it", listed)
        assertEquals(file.record.id, listed!!.single().fileId)
        val read = readAll(descriptorOf(phoneAnswers.ask(Courier.READ_STREAM, extras(phone).apply { putByteArray(Courier.FILE_ID, fileId) })))
        assertArrayEquals(bytes, read)
        phone.runUntilQuiet()

        val tablet = device("tablet", join = false)
        tablet.fetchAll()
        val tabletAnswers = answers(tablet)
        val written = tabletAnswers.ask(Courier.WRITE_STREAM, extras(tablet).apply {
            putByteArray(Courier.FILE_ID, fileId)
            putLong(Courier.BYTES_HERE, 0)
        })
        ParcelFileDescriptor.AutoCloseOutputStream(descriptorOf(written)).use { it.write(bytes) }
        val finished = tabletAnswers.ask(Courier.FINISH_STREAM, extras(tablet).apply { putByteArray(Courier.FILE_ID, fileId) })

        assertEquals(StreamFinish.STORED.name, finished?.getString(Courier.RESULT))
        assertEquals(phone.storedStreams(), tablet.storedStreams())
    }

    @Test
    fun aStreamTheAppDoesNotHaveOrWantGivesNoPipe() = runBlocking<Unit> {
        val phone = device("phone")
        val fileId = RecordIds.toBytes("11111111-1111-4111-8111-000000000001")
        val answers = answers(phone)
        val read = answers.ask(Courier.READ_STREAM, extras(phone).apply { putByteArray(Courier.FILE_ID, fileId) })
        val write = answers.ask(Courier.WRITE_STREAM, extras(phone).apply {
            putByteArray(Courier.FILE_ID, fileId)
            putLong(Courier.BYTES_HERE, 0)
        })
        assertEquals(emptySet<String>(), read?.keySet())
        assertEquals(emptySet<String>(), write?.keySet())
        assertEquals(StreamFinish.NOT_WANTED.name, answers.ask(Courier.FINISH_STREAM, extras(phone).apply { putByteArray(Courier.FILE_ID, fileId) })?.getString(Courier.RESULT))
    }

    @Test
    fun aPageEndIsClosedAlsoWhenTheCallIsRefusedOrGetsNoAnswer() = runBlocking<Unit> {
        val phone = device("phone")
        val refused = pageEnd(ByteArray(10))
        assertEquals(Refusal.UPDATE.name, answers(phone).ask(Courier.IMPORT, extras(phone, version = 2).apply { putParcelable(Courier.PAGE, refused) })?.getString(Courier.REFUSAL))
        assertThrows("closed after a refusal", IllegalStateException::class.java) { refused.fd }

        val unanswered = pageEnd(ByteArray(10))
        assertNull(answers(phone).ask(Courier.IMPORT, extras(phone).apply {
            remove(Courier.EPOCH)
            putParcelable(Courier.PAGE, unanswered)
        }))
        assertThrows("closed after no answer", IllegalStateException::class.java) { unanswered.fd }
    }

    @Test
    fun aStreamWhoseWriteHasNotEndedIsNeitherFinishedNorWrittenAgain() = runBlocking<Unit> {
        val bytes = ByteArray(10_000) { it.toByte() }
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        phone.runUntilQuiet()
        val tablet = device("tablet", join = false)
        tablet.fetchAll()
        val fileId = RecordIds.toBytes(file.record.id)
        val answers = answers(tablet, drainEnds = false)
        val write = extras(tablet).apply {
            putByteArray(Courier.FILE_ID, fileId)
            putLong(Courier.BYTES_HERE, 0)
        }
        descriptorOf(answers.ask(Courier.WRITE_STREAM, write))

        assertNull("no answer while bytes may still come", answers.ask(Courier.FINISH_STREAM, extras(tablet).apply { putByteArray(Courier.FILE_ID, fileId) }))
        assertNull("no second writer beside the first", answers.ask(Courier.WRITE_STREAM, write))
        assertEquals(emptyMap<String, String>(), tablet.storedStreams())
    }
}
