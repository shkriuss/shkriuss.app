package app.shkriuss.core.sync

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import app.shkriuss.core.crypto.KeyId
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Streams (docs/architecture/sync-protocol.md, "Files", and "What the
 * tests must cover", `core/sync-client` point 8).
 */
@RunWith(RobolectricTestRunner::class)
class StreamsTest : SyncTest() {
    private val bytes = ByteArray(10_000) { (it * 7).toByte() }

    /** A phone that sent a file, and a tablet that has its record and wants its stream. */
    private suspend fun fileOnTheServer(): Triple<TestDevice, TestDevice, String> {
        val phone = device("phone")
        val tablet = device("tablet")
        val file = phone.addFile("photo.jpg", bytes)
        phone.runUntilQuiet()
        tablet.fetchAll()
        return Triple(phone, tablet, file.record.id)
    }

    private suspend fun listed(device: TestDevice): List<ListedStream> {
        val list = ByteArrayOutputStream().also { device.client.streams(device.call(), it) }.toByteArray()
        val reader = ByteReader(list, 9)
        return buildList {
            while (reader.remaining > 0) {
                val code = reader.u8()
                val work = StreamWork.entries.first { it.code == code }
                add(ListedStream(work, RecordIds.toText(reader.bytes(16)), reader.bytes(32), reader.i64(), reader.i64(), reader.i64()))
            }
        }
    }

    /** Deletes the file, and what the phone holds of it, as Notes does once Undo has ended. */
    private suspend fun TestDevice.deleteForGood(id: String) {
        clock.advanceBy(10)
        deleteFile(id)
        wipeFile(id)
        content.streamFile(id).delete()
    }

    /** Removes the file and taps **Undo**. Returns the later version of its record that this makes. */
    private suspend fun TestDevice.removeAndUndo(id: String): AttachmentEntity {
        clock.advanceBy(10)
        deleteFile(id)
        attachments.restore(id)
        return checkNotNull(database.attachments().find(id))
    }

    /** A restore of a backup that holds [version] of a file's record, and not the file's bytes. */
    private suspend fun TestDevice.restoreWithoutBytes(version: AttachmentEntity) = attachments.takeFromBackup(version.copy(changeNumber = 0))

    /** The app reads the streams here that are not the ones their records name, and finds each of them damaged. */
    private suspend fun TestDevice.findsThemDamaged() = assertTrue(client.lookAtStreams { false })

    private suspend fun TestDevice.isDeleted(id: String): Boolean = database.attachments().find(id)?.record?.deletedAt != null

    /** While [block] runs, every look at the stored stream of [id] fails, and never says that it is not there, as when a read of the storage fails. */
    private suspend fun TestDevice.whileItsStorageFails(id: String, block: suspend () -> Unit) {
        val stream = content.streamFile(id)
        val away = File(temporary.newFolder(), id)
        assertTrue(stream.renameTo(away))
        Files.createSymbolicLink(stream.toPath(), stream.toPath())
        block()
        assertTrue(stream.delete() && away.renameTo(stream))
    }

    @Test
    fun aStreamThatDoesNotFitItsHashOrItsLengthIsDeletedAndFetchedAgainAtMostOnceADay() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        val wanted = listed(tablet).single()
        assertEquals(StreamWork.FETCH, wanted.work)
        assertEquals(bytes.size.toLong(), wanted.length)

        // Other bytes of the right length.
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(ByteArray(bytes.size)) }
        assertEquals(StreamFinish.WRONG, tablet.client.finishStream(tablet.call(), id))
        assertEquals(1L, tablet.status().counts.wrongStreams)
        assertFalse(tablet.fetchFolder.resolve(id).exists())
        assertEquals("not again today", emptyList<ListedStream>(), listed(tablet))

        // A day later, the right bytes, but too few of them.
        clock.advanceBy(24L * 60 * 60 * 1000)
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, bytes.size - 1) }
        assertEquals(StreamFinish.WRONG, tablet.client.finishStream(tablet.call(), id))

        clock.advanceBy(24L * 60 * 60 * 1000)
        tablet.moveStreams()
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[id])
        assertEquals(emptyList<ListedStream>(), listed(tablet))
    }

    @Test
    fun aFetchThatTheAppCouldNotWriteGetsNoAnswerAndGoesOnWhereItsBytesEnd() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()

        // The disk fills after 4,000 bytes. The Sync app's write may not see it: here it gives every byte, as into a pipe.
        tablet.roomForFetches = 4_000
        runCatching { tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes) } }
        assertNull("no answer", tablet.client.finishStream(tablet.call(), id))
        assertEquals("the bytes that were written stay", 4_000L, tablet.fetchFolder.resolve(id).length())
        assertEquals("not counted as wrong", 0L, tablet.status().counts.wrongStreams)
        val wanted = listed(tablet).single()
        assertEquals(StreamWork.FETCH, wanted.work)
        assertEquals("it goes on where the bytes end", 4_000L, wanted.bytesHere)

        // Room again, at a later run.
        tablet.roomForFetches = Long.MAX_VALUE
        tablet.client.writeStream(tablet.call(), id, 4_000)!!.use { it.write(bytes, 4_000, bytes.size - 4_000) }
        assertEquals(StreamFinish.STORED, tablet.client.finishStream(tablet.call(), id))
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[id])
    }

    @Test
    fun statusSaysThatAStreamWaitsToBeFetchedAlsoAfterAFetchStoppedOrDidNotFit() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        assertTrue(tablet.status().hasStreamsToMove)

        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, 4_000) }
        assertTrue("the fetch stopped half way", tablet.status().hasStreamsToMove)

        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(ByteArray(bytes.size)) }
        assertEquals(StreamFinish.WRONG, tablet.client.finishStream(tablet.call(), id))
        assertFalse("not again today", tablet.status().hasStreamsToMove)
        clock.advanceBy(24L * 60 * 60 * 1000)
        assertTrue("again a day later", tablet.status().hasStreamsToMove)
    }

    @Test
    fun aFileRecordBroughtBackBeforeItsStreamCameIsSentAndItsStreamFetched() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        // The user deletes the file before its stream came, the Sync app looks at the streams, and Undo brings it back.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.moveStreams()
        tablet.attachments.restore(id)

        tablet.runUntilQuiet()
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[id])
        assertEquals("its restore went to the server", 2, server.stored.count { it == id })
    }

    @Test
    fun aFileThatARestoreBringsBackAfterSyncSawItOnlyDeletedIsListedWithItsOwnLength() = runBlocking {
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        val id = file.record.id
        // Deleted and wiped before sync saw it: sync never knew the length of its stream. Its deletion goes up.
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.runUntilQuiet()

        // A restore brings back a copy that is newer than the deletion, as from a backup made on another phone, with
        // its file. Another file comes after it.
        clock.advanceBy(10)
        phone.content.streamFile(id).writeBytes(bytes)
        phone.attachments.takeFromBackup(file.copy(record = file.record.copy(updatedAt = clock.nowMillis)))
        val other = phone.addFile("other.jpg", bytes.copyOf(3_000))

        // A run sends first: both records wait for their streams, which are then listed.
        phone.fetchAll()
        phone.sendAll(comparison = false)
        val list = StreamListLayout.read(ByteArrayOutputStream().also { phone.client.streams(phone.call(), it) }.toByteArray())
        assertEquals(
            "the Sync app reads the whole list, and each length is the file's own",
            mapOf(id to bytes.size.toLong(), other.record.id to 3_000L),
            list?.associate { it.fileId to it.length },
        )
        phone.runUntilQuiet()
        assertTrue(server.has(id, TestDevice.sha256(bytes)))
        assertTrue(server.has(other.record.id, TestDevice.sha256(bytes.copyOf(3_000))))
        assertEquals("the restored record went up after its stream", 2, server.stored.count { it == id })
    }

    @Test
    fun aFileThatARestoreBringsBackBeforeAnyExportIsListedWithItsOwnLength() = runBlocking {
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        val id = file.record.id
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        // The deletion goes up, and the delete of its chunks is answered. Nothing looks at the row after that.
        phone.fetchAll()
        phone.sendAll(comparison = false)
        phone.moveStreams()

        // A restore brings back a newer copy, with its file. The Sync app lists the streams before any export, as when
        // it may not send now.
        clock.advanceBy(10)
        phone.content.streamFile(id).writeBytes(bytes)
        phone.attachments.takeFromBackup(file.copy(record = file.record.copy(updatedAt = clock.nowMillis)))

        val list = StreamListLayout.read(ByteArrayOutputStream().also { phone.client.streams(phone.call(), it) }.toByteArray())
        assertEquals("the Sync app reads the list, with the file's own length", mapOf(id to bytes.size.toLong()), list?.associate { it.fileId to it.length })
    }

    @Test
    fun aStopBeforeTheStreamOfADeletedFileIsRemovedIsFinishedByTheNextCall() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.runUntilQuiet()

        tablet.content.stopNextRemove = true
        try {
            tablet.fetchAll()
        } catch (_: IllegalStateException) {
            // Expected: the app stopped after the import's commit, before it removed the stream.
        }
        assertTrue("still here", id in tablet.storedStreams())
        tablet.status()
        assertFalse(id in tablet.storedStreams())
    }

    @Test
    fun aFetchThatStopsGoesOnWhereTheBytesEnd() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, 4_000) }

        val wanted = listed(tablet).single()
        assertEquals(4_000L, wanted.bytesHere)
        assertNull("not from beyond what is here", tablet.client.writeStream(tablet.call(), id, 5_000))
        tablet.client.writeStream(tablet.call(), id, 4_000)!!.use { it.write(bytes, 4_000, bytes.size - 4_000) }
        assertEquals(StreamFinish.STORED, tablet.client.finishStream(tablet.call(), id))
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[id])
    }

    @Test
    fun noByteIsTakenPastTheLengthTheRecordNames() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        val out = tablet.client.writeStream(tablet.call(), id, 0)!!
        out.write(bytes)
        assertThrows(IOException::class.java) { out.write(1) }
        out.close()
        assertEquals(bytes.size.toLong(), tablet.fetchFolder.resolve(id).length())
    }

    @Test
    fun aStreamNoRecordWantsIsNotTaken() = runBlocking {
        val tablet = device("tablet")
        val id = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
        assertNull(tablet.client.writeStream(tablet.call(), id, 0))
        assertEquals(StreamFinish.NOT_WANTED, tablet.client.finishStream(tablet.call(), id))
        assertNull(tablet.client.readStream(tablet.call(), id))
    }

    @Test
    fun aStoredStreamThatNoLongerFitsItsHashIsNotSent() = runBlocking {
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        phone.sendAll(comparison = false)
        listed(phone)
        // The stored file changes after its hash was taken.
        phone.content.streamFile(file.record.id).writeBytes(ByteArray(bytes.size) { 1 })

        phone.moveStreams()
        phone.sendAll(comparison = false)
        assertTrue("no bytes went", server.streams.isEmpty())
        assertTrue("and no record whose file is missing", server.ids(LISTS.value).isEmpty())
        assertEquals("it waits for the app", emptyList<ListedStream>(), listed(phone))
        phone.findsThemDamaged()
        assertEquals("the app wants it fetched", StreamWork.FETCH, listed(phone).single().work)
    }

    /** The Sync app gets no bytes of a removed file, and says that they do not fit. That proves nothing about them. */
    @Test
    fun aFileRemovedWhileTheSyncAppReadsItIsSentOnceUndoBringsItBack() = runBlocking {
        val phone = device("phone")
        val early = phone.addFile("photo.jpg", bytes).record.id
        val late = phone.addFile("map.pdf", bytes).record.id
        phone.sendAll(comparison = false)
        assertEquals(setOf(early, late), listed(phone).map { it.fileId }.toSet())
        suspend fun saysItDoesNotFit(id: String) = phone.client.streamSent(phone.call(), id, Hex.parse(TestDevice.sha256(bytes))!!, fits = false)

        // Undo comes before the Sync app says so, or after.
        listOf(early, late).forEach { id ->
            phone.deleteFile(id)
            assertNull(phone.client.readStream(phone.call(), id))
        }
        clock.advanceBy(10)
        phone.attachments.restore(early)
        saysItDoesNotFit(early)
        saysItDoesNotFit(late)
        phone.attachments.restore(late)

        phone.runUntilQuiet()
        assertEquals("both files are on the server", setOf(early, late), server.streams.keys.map { (id, _) -> id }.toSet())
        assertEquals("and their records", setOf(early, late), server.ids(LISTS.value))
    }

    @Test
    fun aListOfStreamsStopsAtTheMostTheSyncAppReadsAndNamesTheRestOnceThoseAreDone() = runBlocking {
        val phone = device("phone")
        val most = StreamListLayout.MOST_STREAMS
        // Chunks of more files to delete than one list may name.
        phone.database.useWriterConnection {
            it.executeSQL(
                "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < ${most + 1}) " +
                    "INSERT INTO sync_stream (fileId, length, hash, onServer, here, doesNotFit, toDelete, deletedNumber, wrongAt, toRemove, recordDeleted) " +
                    "SELECT printf('00000000-0000-4000-8000-%012d', i), 0, NULL, 0, 0, 0, 1, i, NULL, 0, 1 FROM n",
            )
        }

        val first = StreamListLayout.read(ByteArrayOutputStream().also { phone.client.streams(phone.call(), it) }.toByteArray())
        assertEquals("as many as the Sync app reads", most, first?.size)

        phone.database.useWriterConnection { it.executeSQL("UPDATE sync_stream SET toDelete = 0, deletedNumber = NULL WHERE deletedNumber <= $most") }
        val next = StreamListLayout.read(ByteArrayOutputStream().also { phone.client.streams(phone.call(), it) }.toByteArray())
        assertEquals(listOf("00000000-0000-4000-8000-%012d".format(most + 1)), next?.map { it.fileId })
    }

    @Test
    fun aDeletedFileIsRemovedOnTheOtherDevicesAndItsChunksAreDeleted() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.runUntilQuiet()

        assertTrue("the chunks are deleted", server.streams.isEmpty())
        assertEquals(TestServer.Mark.DELETED, server.copyOf(LISTS.value, id)?.mark)
        tablet.runUntilQuiet()
        assertFalse(id in tablet.storedStreams())
    }

    @Test
    fun theChunksOfADeletedFileGoAlsoWhenTheAnswerToItsBatchWasLost() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)

        // The Sync app sends the batch, and the answer does not come back.
        val batch = phone.client.export(phone.call(), ExportRequest(false, 100, server.mostBytes)) as ExportResult.Batch
        server.send(LISTS.value, phone.deviceId, batch.bytes.copyOfRange(17, batch.bytes.size))
        assertFalse("the chunks are still there", server.streams.isEmpty())

        // The next run fetches first, and finds its own deletion there.
        phone.runUntilQuiet()
        assertTrue("the chunks are deleted", server.streams.isEmpty())
        assertEquals(TestServer.Mark.DELETED, server.copyOf(LISTS.value, id)?.mark)
    }

    @Test
    fun aFileThatCameBackWhileTheChunksWereBeingDeletedSendsThemAgainAlsoWhenTheAnswerToItsBatchWasLost() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        phone.runUntilQuiet()
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.wipeFile(id)
        tablet.sendAll(comparison = false)
        server.mark(LISTS.value, id, TestServer.Mark.BEING_DELETED)

        // The phone undoes its own deletion later. Its version waits while the chunks are being deleted.
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.attachments.restore(id)
        phone.run()
        assertTrue("not stored while the chunks are being deleted", phone.status().hasOrdinaryChanges)
        server.streams.keys.removeAll { it.first == id }
        server.mark(LISTS.value, id, TestServer.Mark.DELETED)

        // The server stores it with 04, and the answer does not come back.
        val batch = phone.client.export(phone.call(), ExportRequest(false, 100, server.mostBytes)) as ExportResult.Batch
        val answer = server.send(LISTS.value, phone.deviceId, batch.bytes.copyOfRange(17, batch.bytes.size))
        assertEquals("stored, send the stream again", 0x04, answer[1 + 16 + 8 + 8 + 4].toInt())

        // The next run fetches first, finds its own version there, and sends the chunks again.
        phone.runUntilQuiet()
        assertEquals("the stream is on the server again", TestDevice.sha256(bytes), server.streams.entries.single().value.let(TestDevice::sha256))
        tablet.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[id])
    }

    @Test
    fun noStreamGoesUpWhileTheAppSendsNoRecord() = runBlocking {
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        // The record waits for its stream: the stream is listed to send.
        phone.sendAll(comparison = false)
        assertEquals(StreamWork.SEND, listed(phone).single().work)

        // The server names a key this phone does not hold: the app sends no record, and no stream either.
        val ownKey = server.keyId
        server.keyId = KeyId(0x0a0b0c0d)
        val status = phone.status()
        assertEquals(SendBlock.ENTER_THE_NEW_RECOVERY_KEY, status.sendBlock)
        assertFalse("no stream to move", status.hasStreamsToMove)
        assertEquals(emptyList<ListedStream>(), listed(phone))
        assertNull(phone.client.readStream(phone.call(), file.record.id))

        // Once the server names the app's key again, the stream goes, and then its record.
        server.keyId = ownKey
        phone.runUntilQuiet()
        assertTrue(server.has(file.record.id, TestDevice.sha256(bytes)))
        assertTrue(file.record.id in server.ids(LISTS.value))
    }

    @Test
    fun withSyncOffAFetchIsNotFinishedAndItsBytesStay() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, 4_000) }
        tablet.client.setOn(false)

        val refused = assertThrows(CourierRefused::class.java) { runBlocking { tablet.client.finishStream(tablet.call(), id) } }
        assertEquals(Refusal.OFF, refused.refusal)
        assertEquals(4_000L, tablet.fetchFolder.resolve(id).length())
    }

    @Test
    fun aStreamTheAppDoesNotWantYetIsNotFetchedUntilItDoes() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        // As a file whose note has not come: the app shows it nowhere.
        tablet.content.wantsStreams = { false }

        assertEquals("nothing to fetch", emptyList<ListedStream>(), listed(tablet))
        assertNull("no write of its bytes", tablet.client.writeStream(tablet.call(), id, 0))
        assertFalse("no file waits", tablet.status().hasStreamsToMove)

        tablet.content.wantsStreams = { true }
        assertEquals(StreamWork.FETCH, listed(tablet).single().work)
        tablet.moveStreams()
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[id])
    }

    @Test
    fun theBytesOfAFetchThatStoppedGoWhenTheAppNoLongerWantsTheStream() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, 4_000) }
        assertTrue(tablet.fetchFolder.resolve(id).exists())

        // As a file that is past the app's room for files now.
        tablet.content.wantsStreams = { false }
        assertEquals(emptyList<ListedStream>(), listed(tablet))
        assertFalse("its bytes go: none pile up while it waits", tablet.fetchFolder.resolve(id).exists())

        tablet.content.wantsStreams = { true }
        assertEquals("fetched again from the start", 0L, listed(tablet).single().bytesHere)
    }

    @Test
    fun chunksOnlyToDeleteAreWorkButNoFileToMove() = runBlocking {
        val (phone, _, id) = fileOnTheServer()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.sendAll(comparison = false)

        assertTrue("the chunks are to delete", phone.status().hasStreamsToMove)
        assertEquals("but no file waits to be sent or fetched", false, phone.client.look().streamsToMove)
        assertEquals(StreamWork.DELETE, listed(phone).single().work)
        assertEquals("the same after the list", false, phone.client.look().streamsToMove)
    }

    @Test
    fun aFileTheAppBringsBackRightAfterTheImportKeepsItsStream() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.runUntilQuiet()

        // Right after the import took the deletion, and before sync removes the stream, the app's own write brings
        // the record back, as a restore of a backup could.
        tablet.content.afterTake = { fileId ->
            tablet.content.afterTake = null
            clock.advanceBy(10)
            tablet.attachments.restore(fileId)
        }
        tablet.fetchAll()

        assertEquals(null, tablet.database.attachments().find(id)?.record?.deletedAt)
        assertTrue("the stream stays", id in tablet.storedStreams())
    }

    @Test
    fun inAnAppThatDoesNotWipeADeletedFileIsRemovedOnTheOtherDevicesToo() = runBlocking {
        val phone = device("phone", wipes = false)
        val tablet = device("tablet", wipes = false)
        val file = phone.addFile("photo.jpg", bytes)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        assertTrue(file.record.id in tablet.storedStreams())

        clock.advanceBy(10)
        phone.deleteFile(file.record.id)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
        assertFalse("the deleted record kept its stream part, and the copy went all the same", file.record.id in tablet.storedStreams())
    }

    @Test
    fun inAnAppThatDoesNotWipeADeletedFilesRecordNeverWaitsForItsStream() = runBlocking {
        val phone = device("phone", wipes = false)
        val tablet = device("tablet", wipes = false)
        val file = phone.addFile("photo.jpg", bytes)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()

        // After a comparison no stream is known to be on the server. The deletion goes all the same.
        phone.client.compare(phone.call())
        clock.advanceBy(10)
        phone.deleteFile(file.record.id)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        assertTrue(tablet.database.attachments().find(file.record.id)?.record?.deletedAt != null)
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFileThisPhoneHadBeforeSyncWasOnGetsItsStreamFetched() = runBlocking {
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        phone.runUntilQuiet()

        // The tablet has the same record from a backup, without the file's stream, and then turns sync on.
        val tablet = device("tablet", on = false)
        tablet.attachments.takeFromBackup(phone.database.attachments().find(file.record.id)!!.copy(changeNumber = 0))
        tablet.client.setOn(true)
        tablet.runUntilQuiet()

        assertEquals(phone.records(), tablet.records())
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[file.record.id])
    }

    @Test
    fun aFileThisPhoneHadBeforeSyncWasOnSendsTheChunksTheServerLacks() = runBlocking {
        val phone = device("phone")
        val file = phone.addFile("photo.jpg", bytes)
        phone.runUntilQuiet()
        server.streams.clear()

        // The tablet has the same record and its stream from a backup, and then turns sync on.
        val tablet = device("tablet", on = false)
        tablet.attachments.takeFromBackup(phone.database.attachments().find(file.record.id)!!.copy(changeNumber = 0))
        tablet.streamFolder.mkdirs()
        tablet.content.streamFile(file.record.id).writeBytes(bytes)
        tablet.client.setOn(true)
        tablet.runUntilQuiet()

        assertEquals("the same record: nothing sent", 1, server.stored.size)
        assertEquals(TestDevice.sha256(bytes), server.streams.values.single().let(TestDevice::sha256))
    }

    @Test
    fun aComparisonThatTakesANewerVersionOfAFileSendsTheChunksTheServerLacks() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        clock.advanceBy(10)
        phone.attachments.update(id) { it.copy(name = "beach.jpg") }
        phone.runUntilQuiet()

        // The server loses the chunks. The tablet asks for a comparison, and takes the newer version of the record.
        server.streams.clear()
        tablet.client.compare(tablet.call())
        tablet.runUntilQuiet()

        assertEquals(phone.records(), tablet.records())
        assertEquals("the chunks are on the server again", TestDevice.sha256(bytes), server.streams.values.single().let(TestDevice::sha256))
    }

    @Test
    fun aComparisonThatTakesANewerVersionAfterItsLastPageButBeforeStreamsSendsTheChunksTheServerLacks() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()

        // The server loses the chunks. The tablet asks for a comparison; its run ends after the last page.
        server.streams.clear()
        tablet.client.compare(tablet.call())
        tablet.fetchAll()

        // The phone renames the file meanwhile. The tablet's next run fetches that newer version first.
        clock.advanceBy(10)
        phone.attachments.update(id) { it.copy(name = "beach.jpg") }
        phone.runUntilQuiet()
        tablet.runUntilQuiet()

        assertEquals(phone.records(), tablet.records())
        assertEquals("the chunks are on the server again", TestDevice.sha256(bytes), server.streams.values.singleOrNull()?.let(TestDevice::sha256))
    }

    /** The look at the streams before the first page stops at the first one with work, so it does not see that another one is gone. */
    @Test
    fun aComparisonFetchesAFileThatIsGoneHereAlsoAfterOneThatIsNot() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        val other = phone.addFile("map.pdf", bytes.copyOf(3_000)).record.id
        phone.runUntilQuiet()
        tablet.runUntilQuiet()

        assertTrue(tablet.content.streamFile(maxOf(id, other)).delete())
        tablet.client.compare(tablet.call())
        tablet.runUntilQuiet()

        assertEquals(phone.storedStreams(), tablet.storedStreams())
    }

    /** Both phones restore the same backup. Only the first gets the file's bytes back, so the second finds "the same" record without them. */
    @Test
    fun aComparisonFetchesAFileWhoseRecordARestoreBroughtBack() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.runUntilQuiet()
        phone.deleteForGood(id)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        assertTrue(tablet.isDeleted(id))

        clock.advanceBy(10)
        val version = AttachmentEntity(TestDevice.fields(id, clock.nowMillis), 0, "photo.jpg", bytes.size.toLong(), phone.currentKeyId.value, "key")
        phone.content.streamFile(id).writeBytes(bytes)
        phone.restoreWithoutBytes(version)
        phone.runUntilQuiet()
        tablet.restoreWithoutBytes(version)
        tablet.client.compare(tablet.call())
        tablet.runUntilQuiet()

        assertEquals(phone.records(), tablet.records())
        assertEquals(phone.storedStreams(), tablet.storedStreams())
    }

    /** The tablet first hears of the file from its deletion, wiped: so it does not know how long its stream is. */
    @Test
    fun aNewerVersionOfAFileThatWasKnownOnlyDeletedIsNotHeldBack() = runBlocking {
        val phone = device("phone")
        val tablet = device("tablet")
        tablet.content.wantsStreams = { false }
        val file = phone.addFile("photo.jpg", bytes)
        val id = file.record.id
        phone.deleteForGood(id)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()

        // The phone restores a later version with its bytes, and the tablet an even later one without them.
        clock.advanceBy(10)
        phone.content.streamFile(id).writeBytes(bytes)
        phone.restoreWithoutBytes(file.copy(record = file.record.copy(updatedAt = clock.nowMillis)))
        phone.runUntilQuiet()
        clock.advanceBy(10)
        tablet.restoreWithoutBytes(file.copy(record = file.record.copy(updatedAt = clock.nowMillis), name = "beach.jpg"))
        tablet.run()

        assertFalse("the tablet's version went out", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFileThatAJoiningPhoneDoesNotFetchStillSendsItsRestoredRecord() = runBlocking {
        val phone = device("phone")
        val id = phone.addFile("photo.jpg", bytes).record.id
        phone.runUntilQuiet()
        // The tablet joins now. Its first comparison takes the file, which is past its room for files.
        val tablet = device("tablet", join = false)
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()

        // Remove, then Undo.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()

        assertFalse("the restored version went out", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFileThatIsNotHereStillSendsItsNextVersionAfterTheAnswerToItsBatchWasLost() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        // The tablet has the file's record, but the file is past its room for files.
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()

        // Remove, then Undo. The server stores that version, and the answer does not come back.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        val batch = tablet.client.export(tablet.call(), ExportRequest(false, 100, server.mostBytes)) as ExportResult.Batch
        server.send(LISTS.value, tablet.deviceId, batch.bytes.copyOfRange(17, batch.bytes.size))
        tablet.runUntilQuiet()

        // Remove and Undo again: that version goes too.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()

        assertFalse("the next version went out", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFileThatIsNotHereAndWhoseNewerRecordAComparisonTakesStillSendsItsRestoredRecord() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        // The tablet has the file's record, but the file is past its room for files.
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()

        // The phone renames the file. The tablet compares everything, and takes that newer version.
        clock.advanceBy(10)
        phone.attachments.update(id) { it.copy(name = "beach.jpg") }
        phone.runUntilQuiet()
        tablet.client.compare(tablet.call())
        tablet.runUntilQuiet()

        // Remove, then Undo.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()

        assertFalse("the restored version went out", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFileThatIsNotHereStillSendsItsRestoredRecordAfterAComparisonFoundItTheSame() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        // The tablet has the file's record, but the file is past its room for files.
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()

        // The tablet compares everything, and finds the record the same.
        tablet.client.compare(tablet.call())
        tablet.runUntilQuiet()

        // Remove, then Undo.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()

        assertFalse("the restored version went out", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFileThatIsNotHereStillSendsItsNewerVersionThatAComparisonFinds() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        // The tablet has the file's record, but the file is past its room for files.
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()

        // The tablet asks for a comparison. Before it runs, the user removes the file and taps Undo.
        tablet.client.compare(tablet.call())
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()

        assertFalse("the restored version went out", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFileThatIsNotHereTakesTheDeletionOverItsVersionThatWouldWin() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        // The tablet has the file's record, but the file is past its room for files.
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()

        // The phone deletes the file and, as Notes does, its bytes. Its chunks are deleted on the server.
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()
        assertTrue("the chunks are deleted", server.streams.isEmpty())

        // Before it fetched that deletion, the tablet removes the file and taps Undo: its version is newer. No phone has
        // the stream any more, so that version could never go. It gives way to the deletion (conflict rules, point 14).
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()
        assertFalse("nothing waits", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        assertEquals("every phone ends with the deletion", phone.records(), tablet.records())
        assertTrue(tablet.database.attachments().find(id)?.record?.deletedAt != null)
        assertTrue("no phone lists a stream", listed(phone).isEmpty() && listed(tablet).isEmpty())
    }

    @Test
    fun aVersionThatGaveWayAndARestoreBringsBackWaitsForItsStream() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()

        // The tablet removes the file and taps Undo. A backup made then holds that version, without the file's bytes,
        // which the tablet does not have. The version then gives way to the deletion.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        val backup = tablet.database.attachments().find(id)!!.copy(changeNumber = 0)
        tablet.run()
        assertTrue("the version gave way", tablet.database.attachments().find(id)?.record?.deletedAt != null)

        // The backup is restored. Its version is later than the deletion, so it comes back, but no phone has its stream.
        tablet.attachments.takeFromBackup(backup)
        tablet.run()

        assertTrue("the version waits", tablet.status().hasOrdinaryChanges)
        assertEquals("the server keeps the deletion", TestServer.Mark.DELETED, server.copyOf(LISTS.value, id)?.mark)
        phone.runUntilQuiet()
        assertTrue("the phone keeps the deletion", phone.database.attachments().find(id)?.record?.deletedAt != null)
        assertTrue("the phone wants no stream", listed(phone).isEmpty())
    }

    @Test
    fun aVersionThatARestoreBringsBackOnThePhoneThatDeletedTheFileWaitsForItsStreamToo() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()
        phone.deleteForGood(id)
        phone.runUntilQuiet()
        assertTrue("the chunks are deleted", server.streams.isEmpty())

        phone.restoreWithoutBytes(tablet.removeAndUndo(id))
        phone.run()

        assertTrue("the version waits", phone.status().hasOrdinaryChanges)
        assertEquals("the server keeps the deletion", TestServer.Mark.DELETED, server.copyOf(LISTS.value, id)?.mark)
    }

    /** The server deleted the chunks, and the run ended before the phone heard of it. */
    @Test
    fun aVersionThatARestoreBringsBackWaitsForItsStreamAlsoIfNobodySaidThatTheChunksWent() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        phone.deleteForGood(id)
        phone.sendAll(comparison = false)
        assertEquals(0, server.deleteStream(LISTS.value, id, listed(phone).single().deletedNumber))

        phone.restoreWithoutBytes(tablet.removeAndUndo(id))
        phone.run()

        assertTrue("the version waits", phone.status().hasOrdinaryChanges)
        assertEquals("the server keeps the deletion", TestServer.Mark.DELETED, server.copyOf(LISTS.value, id)?.mark)
    }

    /** The restore ends between a run's batches and its files. The chunks may be all that is left of the file. */
    @Test
    fun theChunksOfAFileThatARestoreBringsBackAreFetchedAndNotDeleted() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        phone.deleteForGood(id)
        phone.sendAll(comparison = false)
        assertEquals("the chunks are to delete", StreamWork.DELETE, listed(phone).single().work)

        phone.restoreWithoutBytes(tablet.removeAndUndo(id))
        phone.moveStreams()
        assertEquals("the phone has the file again", TestDevice.sha256(bytes), phone.storedStreams()[id])

        phone.runUntilQuiet()
        assertTrue("its chunks stay", server.has(id, TestDevice.sha256(bytes)))
        assertFalse("and its record went out", phone.status().hasOrdinaryChanges)
    }

    /** The fetch still waits, as for Wi-Fi, when the user removes the file again. The server's copy is still the deletion of before the restore. */
    @Test
    fun theChunksOfAFileThatARestoreBringsBackStayWhileUndoCanBringItBackAgain() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        phone.deleteForGood(id)
        phone.sendAll(comparison = false)
        phone.restoreWithoutBytes(tablet.removeAndUndo(id))

        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.run()
        phone.attachments.restore(id)
        phone.runUntilQuiet()
        assertEquals("the phone has the file again", TestDevice.sha256(bytes), phone.storedStreams()[id])

        phone.deleteForGood(id)
        phone.runUntilQuiet()
        assertTrue("without Undo its chunks go", server.streams.isEmpty())
    }

    /** The phone was offline: what it keeps of the stream is of before the deletion, when the file was here. */
    @Test
    fun aFileThatARestoreBringsBackBeforeItsDeletionWentIsFetched() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        phone.deleteForGood(id)

        phone.restoreWithoutBytes(tablet.removeAndUndo(id))
        phone.runUntilQuiet()
        assertEquals("the phone has the file again", TestDevice.sha256(bytes), phone.storedStreams()[id])
    }

    /** A look at the storage can fail once. The deletion would remove the bytes of a file that is there. */
    @Test
    fun aFileWhoseStreamCannotBeLookedAtNowKeepsItsVersionThatWouldWin() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        phone.deleteForGood(id)
        phone.runUntilQuiet()

        tablet.removeAndUndo(id)
        tablet.whileItsStorageFails(id) { tablet.fetchAll() }
        assertFalse("the tablet keeps its version", tablet.isDeleted(id))

        tablet.runUntilQuiet()
        phone.runUntilQuiet()
        assertEquals("the file is back on every phone", tablet.records(), phone.records())
        assertEquals(TestDevice.sha256(bytes), phone.storedStreams()[id])
    }

    /** A restore puts a whole stream in the place of a cut one, which counted as damaged. The deletion comes just before. */
    @Test
    fun aFileWhoseStreamARestoreMovesInNowKeepsItsVersionThatWouldWin() = aRestoreReplacesNow(bytes.copyOf(100))

    @Test
    fun aFileWhoseDamagedStreamOfTheRightLengthARestoreReplacesNowKeepsItsVersionThatWouldWin() = aRestoreReplacesNow(ByteArray(bytes.size))

    /** The copy in the backup can be damaged too, or its move can fail. The server may still have the stream. */
    @Test
    fun aDamagedStreamThatARestoreLeavesHereIsStillFetched() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        phone.deleteForGood(id)
        phone.runUntilQuiet()
        tablet.content.streamFile(id).writeBytes(ByteArray(bytes.size))
        tablet.database.useWriterConnection { it.executeSQL("UPDATE sync_stream SET onServer = 0, here = 0, doesNotFit = 1") }

        tablet.removeAndUndo(id)
        tablet.content.movingIn = setOf(id)
        tablet.fetchAll()
        tablet.content.movingIn = emptySet()
        tablet.client.lookAgainAfterRestore()

        assertFalse("the tablet keeps its version", tablet.isDeleted(id))
        assertEquals("until the app has read it", emptyList<ListedStream>(), listed(tablet))
        tablet.findsThemDamaged()
        assertEquals(StreamWork.FETCH, listed(tablet).single().work)
    }

    /** The older deletion of a file comes while a restore moves in its stream, in the place of [damaged], which sync knows not to fit. */
    private fun aRestoreReplacesNow(damaged: ByteArray) = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        phone.deleteForGood(id)
        phone.runUntilQuiet()
        tablet.content.streamFile(id).writeBytes(damaged)
        tablet.database.useWriterConnection { it.executeSQL("UPDATE sync_stream SET onServer = 0, here = 0, doesNotFit = 1") }

        tablet.removeAndUndo(id)
        tablet.content.movingIn = setOf(id)
        tablet.fetchAll()
        assertFalse("the tablet keeps its version", tablet.isDeleted(id))

        tablet.content.streamFile(id).writeBytes(bytes)
        tablet.content.movingIn = emptySet()
        tablet.client.lookAgainAfterRestore()
        tablet.runUntilQuiet()
        phone.runUntilQuiet()
        assertEquals("the file is back on every phone", tablet.records(), phone.records())
        assertEquals(TestDevice.sha256(bytes), phone.storedStreams()[id])
    }

    /** The server never got the file, so nothing can be fetched: only the stream that a restore brings can be sent. */
    @Test
    fun aDamagedStreamThatARestoreReplacedIsSentToTheServer() = runBlocking {
        val phone = device("phone")
        val id = phone.addFile("photo.jpg", bytes).record.id
        phone.sendAll(comparison = false)
        listed(phone)
        phone.content.streamFile(id).writeBytes(ByteArray(bytes.size) { 1 })
        phone.moveStreams()
        phone.findsThemDamaged()
        assertEquals("damaged, so the app wants it fetched", StreamWork.FETCH, listed(phone).single().work)

        // A restore of another file: this one is still damaged.
        phone.client.lookAgainAfterRestore()
        assertEquals(StreamWork.FETCH, listed(phone).single().work)

        phone.content.streamFile(id).writeBytes(bytes)
        phone.client.lookAgainAfterRestore()
        phone.runUntilQuiet()

        assertEquals("the file is on the server", setOf(id), server.streams.keys.map { (fileId, _) -> fileId }.toSet())
        assertEquals("and its record", setOf(id), server.ids(LISTS.value))
        assertEquals("nothing is left to do", emptyList<ListedStream>(), listed(phone))
    }

    @Test
    fun aDamagedStreamThatARestoreReplacedIsNotFetchedAgain() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        tablet.content.streamFile(id).writeBytes(ByteArray(bytes.size))
        tablet.database.useWriterConnection { it.executeSQL("UPDATE sync_stream SET here = 0, doesNotFit = 1") }
        tablet.findsThemDamaged()
        assertEquals(StreamWork.FETCH, listed(tablet).single().work)

        tablet.content.streamFile(id).writeBytes(bytes)
        tablet.client.lookAgainAfterRestore()

        assertEquals(emptyList<ListedStream>(), listed(tablet))
    }

    @Test
    fun aFileWhoseStreamHereDoesNotFitTakesTheDeletionOverItsVersionThatWouldWin() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()

        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()

        // The tablet's copy of the bytes is damaged, with its length kept: the Sync app finds that it does not fit its
        // hash, and Lists that it is damaged. So the tablet cannot send it either.
        tablet.content.streamFile(id).writeBytes(ByteArray(bytes.size))
        tablet.client.streamSent(tablet.call(), id, MessageDigest.getInstance("SHA-256").digest(bytes), fits = false)
        tablet.findsThemDamaged()

        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()
        assertFalse("nothing waits", tablet.status().hasOrdinaryChanges)
        assertTrue("the tablet takes the deletion", tablet.database.attachments().find(id)?.record?.deletedAt != null)
    }

    @Test
    fun aSyncAppThatSaysThatGoodBytesHereDoNotFitCannotMakeTheFileGo() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()

        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()

        // A Sync app that was taken over says that the tablet's bytes do not fit their hash. They do.
        tablet.client.streamSent(tablet.call(), id, MessageDigest.getInstance("SHA-256").digest(bytes), fits = false)

        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.run()
        assertNull("the tablet keeps its version", tablet.database.attachments().find(id)?.record?.deletedAt)
        assertEquals("and its bytes", TestDevice.sha256(bytes), tablet.storedStreams()[id])
    }

    /** An app of an older version believed the Sync app without a look at the bytes, and stored that they do not fit. */
    @Test
    fun goodBytesThatWonOverADeletionGoToTheServerAgainAlsoIfTheyCountedAsDamaged() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        phone.deleteForGood(id)
        phone.runUntilQuiet()
        tablet.database.useWriterConnection { it.executeSQL("UPDATE sync_stream SET onServer = 0, here = 0, doesNotFit = 1") }

        tablet.removeAndUndo(id)
        tablet.run()
        assertFalse("nothing waits", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals("the file is back on every phone", tablet.records(), phone.records())
        assertEquals(TestDevice.sha256(bytes), phone.storedStreams()[id])
    }

    @Test
    fun aFileThatIsNotHereComesBackFromAPhoneThatHasItAfterItTookTheDeletion() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()
        // The laptop has the file and its bytes.
        val laptop = device("laptop")
        laptop.fetchAll()
        laptop.moveStreams()

        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()

        // The tablet and the laptop each remove the file and tap Undo before they fetch that deletion.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        clock.advanceBy(10)
        laptop.deleteFile(id)
        laptop.attachments.restore(id)

        // The tablet cannot send its version, and takes the deletion. The laptop keeps its version and sends its bytes.
        tablet.runUntilQuiet()
        assertFalse("nothing waits on the tablet", tablet.status().hasOrdinaryChanges)
        assertTrue(tablet.database.attachments().find(id)?.record?.deletedAt != null)
        repeat(2) {
            laptop.runUntilQuiet()
            tablet.runUntilQuiet()
            phone.runUntilQuiet()
        }

        // So the file comes back on every phone, with its bytes on the server.
        assertEquals(laptop.records(), tablet.records())
        assertEquals(laptop.records(), phone.records())
        assertEquals(null, tablet.database.attachments().find(id)?.record?.deletedAt)
        assertEquals("the stream is on the server again", TestDevice.sha256(bytes), server.streams.entries.single().value.let(TestDevice::sha256))
        assertFalse("nothing waits on the tablet", tablet.status().hasOrdinaryChanges)
    }

    @Test
    fun aFileThatIsNotHereHoldsBackItsVersionThatUndoBringsBackAfterADeletionCame() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        // The tablet has the file's record, but the file is past its room for files.
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()

        // The phone deletes the file and, as Notes does, its bytes. Its chunks are deleted on the server.
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()
        assertTrue("the chunks are deleted", server.streams.isEmpty())

        // The tablet removes the file too, and syncs while Undo is still open: its own deletion is newer, and wins.
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.run()
        // Then Undo. No phone has the stream any more, so the version that it brings back waits for it.
        tablet.attachments.restore(id)
        tablet.run()
        assertTrue("the restored version waits", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertTrue("the phone keeps the deletion", phone.database.attachments().find(id)?.record?.deletedAt != null)
        assertTrue("the phone lists no stream", listed(phone).isEmpty())
    }

    @Test
    fun aVersionThatUndoBroughtBackAfterADeletionCameGivesWayWhenTheTabletComparesEverything() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.content.wantsStreams = { false }
        tablet.runUntilQuiet()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.run()
        tablet.attachments.restore(id)
        tablet.run()
        assertTrue("the restored version waits", tablet.status().hasOrdinaryChanges)

        // A comparison fetches every page again, and with it the deletion.
        tablet.client.compare(tablet.call())
        tablet.runUntilQuiet()

        assertTrue("the tablet takes the deletion", tablet.database.attachments().find(id)?.record?.deletedAt != null)
        assertFalse("nothing waits", tablet.status().hasOrdinaryChanges)
        phone.runUntilQuiet()
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun aFetchedStreamIsNotMovedInForARecordDeletedJustBefore() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes) }

        // The user deletes the file while sync checks the fetched bytes: after the check of the stream, before it moves in.
        var finds = 0
        tablet.content.onFind = { fileId ->
            if (fileId == id && ++finds == 2) {
                tablet.content.onFind = null
                clock.advanceBy(10)
                tablet.deleteFile(id)
                tablet.wipeFile(id)
            }
        }
        assertEquals(StreamFinish.NOT_WANTED, tablet.client.finishStream(tablet.call(), id))

        assertTrue(tablet.database.attachments().find(id)?.record?.deletedAt != null)
        assertFalse("not moved in", id in tablet.storedStreams())
        assertFalse("and its bytes are gone", tablet.fetchFolder.resolve(id).exists())
    }

    @Test
    fun aStreamTheAppDidNotMoveInIsNotWantedAndIsFetchedAgainOnceTheFileIsBack() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes) }

        // The user removes the file after sync's last check, while the app takes its lock to move the stream in.
        tablet.content.beforeMove = { fileId ->
            tablet.content.beforeMove = {}
            clock.advanceBy(10)
            tablet.deleteFile(fileId)
        }
        assertEquals(StreamFinish.NOT_WANTED, tablet.client.finishStream(tablet.call(), id))
        assertFalse("not moved in", id in tablet.storedStreams())
        assertEquals("nothing listed while the file is deleted", emptyList<ListedStream>(), listed(tablet))

        // Undo brings the file back, and sync sends it: its stream is not here, so it is fetched again, from the start.
        clock.advanceBy(10)
        tablet.attachments.restore(id)
        tablet.sendAll(comparison = false)
        val again = listed(tablet).single()
        assertEquals(StreamWork.FETCH, again.work)
        assertEquals(id, again.fileId)
        assertEquals(0L, again.bytesHere)
    }

    @Test
    fun theBytesOfAFetchThatStoppedGoWhenTheDeletionOfTheFileComes() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, 4_000) }
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.runUntilQuiet()

        tablet.fetchAll()
        assertFalse(tablet.fetchFolder.resolve(id).exists())
    }

    @Test
    fun theBytesOfAFetchThatStoppedGoWhenThisPhoneDeletesTheFileItself() = runBlocking {
        val (_, tablet, id) = fileOnTheServer()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, 4_000) }
        assertTrue(tablet.fetchFolder.resolve(id).exists())

        // A write of the app's own, not a record that sync took.
        tablet.deleteFile(id)

        assertEquals(emptyList<ListedStream>(), listed(tablet))
        assertFalse("nothing wants them now", tablet.fetchFolder.resolve(id).exists())
    }

    @Test
    fun withSyncOffTheBytesOfAFetchThatStoppedGoWhenTheAppStartsOnceItsFileIsDeleted() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        val other = phone.addFile("map.pdf", bytes)
        phone.runUntilQuiet()
        tablet.fetchAll()
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(bytes, 0, 4_000) }
        tablet.client.writeStream(tablet.call(), other.record.id, 0)!!.use { it.write(bytes, 0, 4_000) }
        val stray = tablet.fetchFolder.resolve("not-an-id").apply { writeBytes(ByteArray(3)) }
        tablet.client.setOn(false)
        tablet.deleteFile(id)

        // No call of the Sync app comes while sync is off.
        tablet.client.dropFetchesOfDeleted()

        assertFalse("its file is deleted", tablet.fetchFolder.resolve(id).exists())
        assertFalse("nothing names it", stray.exists())
        assertEquals("the fetch of a file that stays goes on later", 4_000L, tablet.fetchFolder.resolve(other.record.id).length())
    }

    @Test
    fun aNewDeviceIdOnTheSameServerKeepsTheDeletionOfChunksThatWasDue() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.sendAll(comparison = false)

        // The Sync app joins the same server again, as another device, before it asked for the deletion.
        phone.deviceId = SyncId(ByteArray(16) { 7 })
        phone.runUntilQuiet()
        assertTrue("the chunks are deleted", server.streams.isEmpty())
    }

    @Test
    fun aNewEpochKeepsTheDeletionOfChunksThatWasDue() = runBlocking {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.sendAll(comparison = false)

        // The server starts a new epoch before the phone asked for the deletion. Its copy of the record is still that
        // deletion, so the comparison finds it the same.
        server.newEpoch()
        phone.runUntilQuiet()
        assertTrue("the chunks are deleted", server.streams.isEmpty())
        assertEquals(TestServer.Mark.DELETED, server.copyOf(LISTS.value, id)?.mark)
    }

    @Test
    fun inAnAppThatDoesNotWipeADeletionThatWinsWithoutTheFileHereStillGoes() = runBlocking {
        val phone = device("phone", wipes = false)
        val file = phone.addFile("photo.jpg", bytes)
        phone.runUntilQuiet()

        // The tablet has the record from a backup that left the file out, deletes it, and then turns sync on.
        val tablet = device("tablet", wipes = false, on = false)
        tablet.attachments.takeFromBackup(phone.database.attachments().find(file.record.id)!!.copy(changeNumber = 0))
        clock.advanceBy(10)
        tablet.deleteFile(file.record.id)
        tablet.client.setOn(true)
        tablet.runUntilQuiet()
        phone.runUntilQuiet()

        assertTrue("the deletion reached the phone", phone.database.attachments().find(file.record.id)?.record?.deletedAt != null)
        assertEquals(phone.records(), tablet.records())
    }

    @Test
    fun inAnAppThatDoesNotWipeADeletionWithTheFileOnNoPhoneGoesOnceAVersionOfItComes() = runBlocking {
        val phone = device("phone", wipes = false, on = false)
        val file = phone.addFile("photo.jpg", bytes)

        // The tablet has the record from a backup that left the file out, deletes it, and turns sync on first.
        val tablet = device("tablet", wipes = false, on = false)
        tablet.attachments.takeFromBackup(phone.database.attachments().find(file.record.id)!!.copy(changeNumber = 0))
        clock.advanceBy(10)
        tablet.deleteFile(file.record.id)
        tablet.client.setOn(true)
        tablet.runUntilQuiet()
        assertEquals("nothing could be sealed, and the comparison ended", ComparisonState.NONE, tablet.status().comparison)

        // The phone then sends the file. The tablet answers with its deletion.
        phone.client.setOn(true)
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        phone.runUntilQuiet()
        assertTrue(phone.database.attachments().find(file.record.id)?.record?.deletedAt != null)
        assertEquals(phone.records(), tablet.records())
    }

    /** The tablet deletes the file; the phone brings it back, with a later edit. */
    private suspend fun bringBack(beforeTheDeletion: Boolean, whileItRuns: Boolean) {
        val (phone, tablet, id) = fileOnTheServer()
        tablet.moveStreams()
        phone.runUntilQuiet()
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.wipeFile(id)
        tablet.sendAll(comparison = false)
        if (!beforeTheDeletion) {
            if (whileItRuns) server.mark(LISTS.value, id, TestServer.Mark.BEING_DELETED) else tablet.moveStreams()
        }

        // The phone undoes its own deletion later: its version is newer and not deleted.
        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.attachments.restore(id)
        phone.run()
        if (whileItRuns) {
            assertTrue("not stored while the chunks are being deleted", phone.status().hasOrdinaryChanges)
            server.streams.keys.removeAll { it.first == id }
            server.mark(LISTS.value, id, TestServer.Mark.DELETED)
        }
        repeat(2) {
            phone.runUntilQuiet()
            tablet.runUntilQuiet()
        }

        assertEquals(phone.records(), tablet.records())
        assertEquals(null, tablet.database.attachments().find(id)?.record?.deletedAt)
        assertEquals("the stream is on the server again", TestDevice.sha256(bytes), server.streams.entries.single().value.let(TestDevice::sha256))
        assertEquals(TestDevice.sha256(bytes), tablet.storedStreams()[id])
    }

    @Test
    fun aFileThatCameBackBeforeTheChunksWereDeletedKeepsThem() = runBlocking {
        bringBack(beforeTheDeletion = true, whileItRuns = false)
    }

    @Test
    fun aFileThatCameBackWhileTheChunksWereBeingDeletedWaitsAndSendsThemAgain() = runBlocking {
        bringBack(beforeTheDeletion = false, whileItRuns = true)
    }

    @Test
    fun aFileThatCameBackAfterTheChunksWereDeletedSendsThemAgain() = runBlocking {
        bringBack(beforeTheDeletion = false, whileItRuns = false)
    }

    /**
     * Two phones that restored one backup, before either joined. On the
     * second one the storage cannot read the file. Each has an item of its
     * own.
     */
    private suspend fun aFileThatOnlyTheFirstPhoneCanRead(): Triple<TestDevice, TestDevice, String> {
        val first = device("first", on = false)
        val second = device("second", on = false)
        val file = first.addFile("photo.jpg", bytes)
        second.content.streamFile(file.record.id).apply { parentFile!!.mkdirs() }.writeBytes(bytes)
        second.restoreWithoutBytes(file)
        second.content.cannotRead = setOf(file.record.id)
        clock.advanceBy(1_000)
        first.addItem("written on the first")
        second.addItem("written on the second")
        first.client.setOn(true)
        first.runUntilQuiet()
        second.client.setOn(true)
        return Triple(first, second, file.record.id)
    }

    @Test
    fun aFileThatCannotBeReadHereHoldsUpNothingElseOfTheApp() = runBlocking {
        val (first, second, id) = aFileThatOnlyTheFirstPhoneCanRead()
        second.runUntilQuiet()
        first.runUntilQuiet()
        assertEquals(first.records(), second.records())
        assertEquals(2, first.database.items().all().size)
        assertEquals("the good stream stays on the server", TestDevice.sha256(bytes), server.streams.values.single().let(TestDevice::sha256))
        assertFalse(second.isDeleted(id))
        assertEquals("the file that cannot be read stays where it is", bytes.size.toLong(), second.content.streamFile(id).length())
    }

    @Test
    fun aFileThatCouldNotBeReadGoesOnOnceItCan() = runBlocking {
        val (first, second, id) = aFileThatOnlyTheFirstPhoneCanRead()
        second.runUntilQuiet()
        second.content.cannotRead = emptySet()
        clock.advanceBy(10)
        second.attachments.update(id) { it.copy(name = "beach.jpg") }
        second.runUntilQuiet()
        first.runUntilQuiet()
        assertEquals(first.records(), second.records())
        assertEquals("beach.jpg", first.database.attachments().find(id)?.name)
        assertEquals(second.storedStreams(), first.storedStreams())
    }

    /** An app that never wipes sends the deletion of a file with the hash of its stream. */
    @Test
    fun aDeletedFileThatCannotBeReadNowIsHeldBackAndGoesLater() = runBlocking {
        val phone = device("phone", wipes = false)
        val id = phone.addFile("photo.jpg", bytes).record.id
        phone.deleteFile(id)
        phone.addItem("another")
        phone.content.cannotRead = setOf(id)
        phone.sendAll(comparison = false)
        assertEquals("only the item went", 1, server.stored.size)
        assertFalse(id in server.stored)

        phone.content.cannotRead = emptySet()
        phone.runUntilQuiet()
        assertTrue("the deletion went too", id in server.stored)
    }

    @Test
    fun aStreamThatCannotBeOpenedIsNoStreamToReadAndIsNotTakenAsDamaged() = runBlocking {
        val phone = device("phone")
        val id = phone.addFile("photo.jpg", bytes).record.id
        phone.sendAll(comparison = false)
        assertEquals(StreamWork.SEND, listed(phone).single().work)
        phone.content.cannotOpen = setOf(id)
        assertNull(phone.client.readStream(phone.call(), id))
        phone.client.streamSent(phone.call(), id, Hex.parse(TestDevice.sha256(bytes))!!, fits = false)

        phone.content.cannotOpen = emptySet()
        phone.runUntilQuiet()
        assertTrue(server.has(id, TestDevice.sha256(bytes)))
        assertTrue(id in server.stored)
    }
}
