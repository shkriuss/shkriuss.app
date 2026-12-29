package app.shkriuss.core.sync

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two phones that hold different bytes for one file, as when one of the
 * two is damaged (docs/architecture/sync-protocol.md, "A stream that does
 * not fit"). Only the app can tell which: a stream here is whole if its
 * hash is one of [whole], as if its key had opened it.
 */
@RunWith(RobolectricTestRunner::class)
class DamagedStreamsTest : SyncTest() {
    private val good = ByteArray(5_000) { (it * 7).toByte() }
    private val whole = mutableSetOf(TestDevice.sha256(good))

    /** [good] with one byte changed. Which one decides which of the two hashes is larger. */
    private fun damaged(at: Int): ByteArray = good.copyOf().also { it[at] = (it[at] + 1).toByte() }

    private var phones = 0

    /** Two phones restored from one backup with one file, which never synced: the first holds [here], the second [there]. */
    private suspend fun restoredPhones(here: ByteArray, there: ByteArray): Triple<TestDevice, TestDevice, String> {
        newServer()
        val first = device("first${++phones}", on = false, seed = 100 + phones)
        val second = device("second$phones", on = false, seed = 500 + phones)
        val file = first.addFile("photo.jpg", here)
        val id = file.record.id
        second.streamFolder.mkdirs()
        second.content.streamFile(id).writeBytes(there)
        second.attachments.takeFromBackup(file.copy(changeNumber = 0))
        clock.advanceBy(1000)
        first.client.setOn(true)
        second.client.setOn(true)
        return Triple(first, second, id)
    }

    private fun TestDevice.stored(id: String): String? = storedStreams()[id]

    /** The app is open and unlocked: it reads the streams that sync asks it about. Returns the files it read. */
    private suspend fun TestDevice.look(): List<String> {
        val read = mutableListOf<String>()
        client.lookAtStreams { id ->
            read += id
            stored(id) in whole
        }
        return read
    }

    private suspend fun listed(device: TestDevice): List<ListedStream> =
        StreamListLayout.read(ByteArrayOutputStream().also { device.client.streams(device.call(), it) }.toByteArray()).orEmpty()

    /** A phone and a tablet with the same file, on the server too. */
    private suspend fun syncedFile(): Triple<TestDevice, TestDevice, String> {
        val phone = device("phone")
        val tablet = device("tablet")
        val id = phone.addFile("photo.jpg", good).record.id
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        assertEquals(TestDevice.sha256(good), tablet.stored(id))
        return Triple(phone, tablet, id)
    }

    /** What the Sync app finds when it hashes the stream here before it sends it. */
    private suspend fun TestDevice.doesNotFit(id: String) = client.streamSent(call(), id, Hex.parse(TestDevice.sha256(good))!!, fits = false)

    @Test
    fun aGoodFileIsNeverReplacedByTheDamagedOneOfAnotherPhone() = runBlocking {
        for (at in 0 until 8) for (damagedFirst in listOf(true, false)) for (edit in listOf("none", "damaged", "good")) {
            val (bad, fine, id) = restoredPhones(damaged(at), good)
            if (edit == "damaged") bad.attachments.update(id) { it.copy(name = "new.jpg") }
            if (edit == "good") fine.attachments.update(id) { it.copy(name = "new.jpg") }
            val order = if (damagedFirst) listOf(bad, fine) else listOf(fine, bad)
            repeat(3) { order.forEach { it.runUntilQuiet() } }

            val case = "byte $at, the damaged one first: $damagedFirst, a later edit on: $edit"
            assertEquals(case, TestDevice.sha256(good), fine.stored(id))
            assertEquals("$case, the records", bad.records(), fine.records())

            repeat(3) {
                order.forEach { it.look() }
                order.forEach { it.runUntilQuiet() }
            }
            assertEquals("$case, after the looks", TestDevice.sha256(good), fine.stored(id))
            assertEquals("$case, the records after the looks", bad.records(), fine.records())
        }
    }

    @Test
    fun theDamagedFileIsReplacedOnceItsAppReadItIfTheGoodOneCameToTheServerFirst() = runBlocking {
        for (at in 0 until 8) {
            val (bad, fine, id) = restoredPhones(damaged(at), good)
            fine.runUntilQuiet()
            bad.runUntilQuiet()
            assertEquals("byte $at: kept until it was read", TestDevice.sha256(damaged(at)), bad.stored(id))
            assertEquals("nothing is fetched or sent", emptyList<ListedStream>(), listed(bad))

            assertEquals(listOf(id, id), bad.look())
            assertEquals(StreamWork.FETCH, listed(bad).single().work)
            bad.runUntilQuiet()

            assertEquals("byte $at: replaced", TestDevice.sha256(good), bad.stored(id))
            assertEquals("the good one stays", TestDevice.sha256(good), fine.stored(id))
            assertEquals("nothing is left to read", emptyList<String>(), bad.look() + fine.look())
        }
    }

    /** The damaged one was on the server first. The good one goes out only if the order of conflicts lets it win: no phone answers it then. */
    @Test
    fun aGoodFileThatWinsGoesToEveryPhoneAndOneThatLosesStaysHere() = runBlocking {
        val outcomes = (0 until 12).map { at ->
            val (bad, fine, id) = restoredPhones(damaged(at), good)
            bad.runUntilQuiet()
            fine.runUntilQuiet()
            assertEquals(listOf(id), fine.look())
            repeat(2) {
                fine.runUntilQuiet()
                bad.runUntilQuiet()
                bad.look()
                bad.runUntilQuiet()
            }
            assertEquals("byte $at", TestDevice.sha256(good), fine.stored(id))
            val wins = TestDevice.sha256(good) > TestDevice.sha256(damaged(at))
            assertEquals("byte $at", TestDevice.sha256(if (wins) good else damaged(at)), bad.stored(id))
            if (!wins) {
                // Its next change on the phone with the good one takes the good one along.
                clock.advanceBy(10)
                fine.attachments.update(id) { it.copy(name = "new.jpg") }
                fine.runUntilQuiet()
                bad.runUntilQuiet()
                bad.look()
                bad.runUntilQuiet()
                assertEquals("byte $at, after a change", TestDevice.sha256(good), bad.stored(id))
            }
            wins
        }
        assertEquals("both cases were tried", setOf(true, false), outcomes.toSet())
    }

    @Test
    fun twoWholeStreamsOfOneFileDoNotGoBackAndForth() = runBlocking {
        for (at in 0 until 6) {
            val other = damaged(at)
            whole += TestDevice.sha256(other)
            val (first, second, id) = restoredPhones(good, other)
            var stored = -1
            var rounds = 0
            while (server.stored.size != stored) {
                stored = server.stored.size
                assertTrue("byte $at: they still answer each other", ++rounds < 5)
                for (phone in listOf(first, second)) {
                    phone.runUntilQuiet()
                    phone.look()
                    phone.runUntilQuiet()
                }
            }
            assertEquals("byte $at: each keeps its own", TestDevice.sha256(good), first.stored(id))
            assertEquals("byte $at: each keeps its own", TestDevice.sha256(other), second.stored(id))
            assertEquals(first.records(), second.records())
        }
    }

    @Test
    fun aStreamThatWasDamagedLaterWaitsForTheAppAndIsThenFetched() = runBlocking {
        val (_, tablet, id) = syncedFile()
        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.doesNotFit(id)
        assertEquals("it waits", emptyList<ListedStream>(), listed(tablet))
        assertFalse("the Sync app has nothing to do for it", tablet.status().hasStreamsToMove)

        assertEquals("read twice", listOf(id, id), tablet.look())
        assertTrue(tablet.status().hasStreamsToMove)
        tablet.runUntilQuiet()

        assertEquals(TestDevice.sha256(good), tablet.stored(id))
    }

    @Test
    fun whatTheAppFoundDamagedIsKnownAfterItStartsAgain() = runBlocking {
        val phone = device("phone")
        val id = phone.addFile("photo.jpg", good).record.id
        phone.runUntilQuiet()
        val tablet = device("tablet", databaseName = "tablet.db")
        tablet.runUntilQuiet()
        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.doesNotFit(id)
        tablet.look()

        val again = reopened(tablet)
        assertEquals(StreamWork.FETCH, listed(again).single().work)
        again.runUntilQuiet()
        assertEquals(TestDevice.sha256(good), again.stored(id))
    }

    /** The storage failed for a moment: the second read finds the stream whole. */
    @Test
    fun aStreamThatOnlyOneReadFindsDamagedStays() = runBlocking {
        val (bad, fine, id) = restoredPhones(damaged(1), good)
        bad.runUntilQuiet()
        fine.runUntilQuiet()
        var reads = 0
        assertTrue(fine.client.lookAtStreams { ++reads > 1 })
        assertEquals(2, reads)

        fine.runUntilQuiet()
        assertEquals(TestDevice.sha256(good), fine.stored(id))
    }

    /** The key cannot be used now, or a read failed: the stream is kept, also when an older deletion of the file comes. */
    @Test
    fun aStreamThatTheAppCannotTellAboutIsKeptAndAskedAboutAgain() = runBlocking {
        val (phone, tablet, id) = syncedFile()
        val other = damaged(2)
        whole += TestDevice.sha256(other)
        tablet.content.streamFile(id).writeBytes(other)
        tablet.doesNotFit(id)
        assertFalse(tablet.client.lookAtStreams { null })
        assertFalse("nor when only the second read tells nothing", asked(tablet, false, null))

        clock.advanceBy(10)
        phone.deleteFile(id)
        phone.wipeFile(id)
        phone.content.streamFile(id).delete()
        phone.runUntilQuiet()
        clock.advanceBy(10)
        tablet.deleteFile(id)
        tablet.attachments.restore(id)
        tablet.fetchAll()
        assertNull("the later version stays", tablet.database.attachments().find(id)?.record?.deletedAt)
        assertEquals("and its bytes", TestDevice.sha256(other), tablet.stored(id))

        assertEquals("it asks again", listOf(id), tablet.look())
        tablet.runUntilQuiet()
        phone.runUntilQuiet()
        assertEquals("the file is back on every phone", tablet.records(), phone.records())
        assertEquals(TestDevice.sha256(other), phone.stored(id))
    }

    /**
     * The app found the stream damaged, and a restore put a good one in its place, which sync has not heard of. Then an
     * older deletion of the file comes. It removes only bytes that were read now and are the damaged ones.
     */
    @Test
    fun aStreamThatWasFoundDamagedAndCannotBeReadNowIsKeptWhenAnOlderDeletionComes() = runBlocking {
        for (fault in listOf("opens", "reads", "looks", "none")) for (mended in listOf(true, false)) {
            newServer()
            val phone = device("phone $fault $mended")
            val tablet = device("tablet $fault $mended")
            val id = phone.addFile("photo.jpg", good).record.id
            phone.runUntilQuiet()
            tablet.runUntilQuiet()
            tablet.content.streamFile(id).writeBytes(damaged(3))
            tablet.doesNotFit(id)
            assertEquals(listOf(id, id), tablet.look())
            if (mended) tablet.content.streamFile(id).writeBytes(good)

            clock.advanceBy(10)
            phone.deleteFile(id)
            phone.wipeFile(id)
            phone.content.streamFile(id).delete()
            phone.runUntilQuiet()
            clock.advanceBy(10)
            tablet.deleteFile(id)
            tablet.attachments.restore(id)
            when (fault) {
                "opens" -> tablet.content.cannotOpen = setOf(id)
                "reads" -> tablet.content.cannotRead = setOf(id)
                "looks" -> tablet.whileItsStorageFails(id) { tablet.fetchAll() }
            }
            tablet.fetchAll()
            tablet.content.cannotOpen = emptySet()
            tablet.content.cannotRead = emptySet()

            val case = "a fault of the storage: $fault, mended: $mended"
            val stays = mended || fault != "none"
            assertEquals(case, stays, tablet.database.attachments().find(id)?.record?.deletedAt == null)
            assertEquals(case, stays, tablet.content.streamFile(id).exists())

            // A damaged one that is still here waits for a fetch of bytes that no phone has (ADR 0050, consequence 1).
            if (!mended) continue
            tablet.look()
            tablet.runUntilQuiet()
            phone.runUntilQuiet()
            assertEquals("$case: the file is back on every phone", TestDevice.sha256(good), phone.stored(id))
        }
    }

    /** Asks the app of [device] about its streams, with [answers] in turn. */
    private suspend fun asked(device: TestDevice, vararg answers: Boolean?): Boolean {
        val left = answers.toMutableList()
        return device.client.lookAtStreams { left.removeAt(0) }.also { assertTrue("every answer was asked for", left.isEmpty()) }
    }

    /** A restore puts a whole stream here while the app reads the damaged one: what it read says nothing of the new one. */
    @Test
    fun anAnswerAboutBytesThatAreGoneByNowDoesNotCount() = runBlocking {
        val (_, tablet, id) = syncedFile()
        val other = damaged(4)
        whole += TestDevice.sha256(other)
        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.doesNotFit(id)
        val found = tablet.client.lookAtStreams {
            tablet.content.streamFile(id).writeBytes(other)
            false
        }
        assertFalse(found)
        assertEquals("nothing is fetched over it", emptyList<ListedStream>(), listed(tablet))
        tablet.look()
        tablet.runUntilQuiet()
        assertEquals(TestDevice.sha256(other), tablet.stored(id))
    }

    /** A restore moves a whole stream in after the app found the one before damaged, and the app stops before it says so. */
    @Test
    fun aFetchedStreamDoesNotReplaceOtherBytesThanTheDamagedOnes() = runBlocking {
        val (_, tablet, id) = syncedFile()
        val other = damaged(4)
        whole += TestDevice.sha256(other)
        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.doesNotFit(id)
        tablet.look()
        assertEquals(StreamWork.FETCH, listed(tablet).single().work)

        tablet.content.streamFile(id).writeBytes(other)
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(good) }
        assertEquals(StreamFinish.NOT_WANTED, tablet.client.finishStream(tablet.call(), id))

        assertEquals("the bytes stay", TestDevice.sha256(other), tablet.stored(id))
        assertEquals("and wait for the app", emptyList<ListedStream>(), listed(tablet))
        assertEquals(listOf(id), tablet.look())
    }

    /** The stream was missing when the Sync app was told to fetch it, and a restore moved one in since. */
    @Test
    fun aFetchedStreamDoesNotReplaceOneThatCameMeanwhile() = runBlocking {
        val (_, tablet, id) = syncedFile()
        val other = damaged(4)
        tablet.content.streamFile(id).delete()
        tablet.client.compare(tablet.call())
        tablet.fetchAll()
        assertEquals(StreamWork.FETCH, listed(tablet).single().work)
        tablet.client.writeStream(tablet.call(), id, 0)!!.use { it.write(good) }

        tablet.content.beforeMove = { tablet.content.streamFile(id).writeBytes(other) }
        assertEquals(StreamFinish.NOT_WANTED, tablet.client.finishStream(tablet.call(), id))
        assertEquals(TestDevice.sha256(other), tablet.stored(id))
        assertEquals("the app is asked which it is", listOf(id, id), tablet.look())
    }

    /** The phone hashed and sent its damaged bytes, and a restore then mended the file. */
    @Test
    fun aFileThatARestoreMendedGoesUnderItsOwnHash() = runBlocking {
        for (at in 0 until 6) {
            newServer()
            val phone = device("mended$at")
            val id = phone.addFile("photo.jpg", damaged(at)).record.id
            phone.runUntilQuiet()

            phone.client.restoreBrings(setOf(id))
            phone.content.streamFile(id).writeBytes(good)
            phone.client.lookAgainAfterRestore()
            assertEquals("byte $at", listOf(id), phone.look())
            phone.runUntilQuiet()
            assertTrue("byte $at: the good stream is on the server", server.has(id, TestDevice.sha256(good)))

            // A new server gets the good one, and the damaged one of another phone never comes back.
            val tablet = device("tablet$at")
            tablet.runUntilQuiet()
            clock.advanceBy(10)
            phone.attachments.update(id) { it.copy(name = "new.jpg") }
            phone.runUntilQuiet()
            tablet.runUntilQuiet()
            tablet.look()
            tablet.runUntilQuiet()
            assertEquals("byte $at", TestDevice.sha256(good), phone.stored(id))
            assertEquals("byte $at", TestDevice.sha256(good), tablet.stored(id))
        }
    }

    /** The app says in the restore's own transaction which streams come. After that a stop at any point changes nothing. */
    @Test
    fun aFileThatARestoreMendedGoesAlsoWhenTheAppStoppedBeforeSyncLookedAgain() = runBlocking {
        for (removedBefore in listOf(false, true)) {
            newServer()
            val phone = device("stopped $removedBefore", wipes = false)
            val id = phone.addFile("photo.jpg", damaged(3)).record.id
            phone.runUntilQuiet()
            if (removedBefore) {
                phone.deleteFile(id)
                phone.runUntilQuiet()
            }
            phone.database.withWriteTransaction {
                if (removedBefore) phone.attachments.restore(id)
                phone.client.restoreBrings(setOf(id))
            }
            phone.content.streamFile(id).writeBytes(good)
            assertEquals("nothing is sent under the old hash", emptyList<ListedStream>(), listed(phone))

            assertEquals(listOf(id), phone.look())
            phone.runUntilQuiet()
            assertTrue("removed before: $removedBefore", server.has(id, TestDevice.sha256(good)))
        }
    }

    /** The app stopped before the streams moved: what is here is what sync knew, or it is still missing. */
    @Test
    fun aRestoreThatStoppedBeforeItsStreamsMovedLeavesSyncAsItWas() = runBlocking {
        val (_, tablet, id) = syncedFile()
        tablet.client.restoreBrings(setOf(id, UUID(0, 1).toString()))
        assertEquals("sync finds by itself that the stream is the one it knew", emptyList<String>(), tablet.look())
        assertFalse(tablet.status().hasStreamsToMove)

        tablet.content.streamFile(id).delete()
        tablet.client.restoreBrings(setOf(id))
        assertEquals("a missing one is still fetched", StreamWork.FETCH, listed(tablet).single().work)
        tablet.runUntilQuiet()
        assertEquals(TestDevice.sha256(good), tablet.stored(id))
    }

    /** The app found the stream damaged, and a restore put another whole one in its place. The mark is not about that one. */
    @Test
    fun aStreamThatARestoreBringsIsAskedAboutAgainAlsoIfTheOneBeforeWasFoundDamaged() = runBlocking {
        val (_, tablet, id) = syncedFile()
        val other = damaged(4)
        whole += TestDevice.sha256(other)
        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.doesNotFit(id)
        assertEquals(listOf(id, id), tablet.look())

        tablet.client.restoreBrings(setOf(id))
        tablet.content.streamFile(id).writeBytes(other)
        assertEquals("nothing is fetched over it", emptyList<ListedStream>(), listed(tablet))
        assertEquals(listOf(id), tablet.look())
    }

    /**
     * The server lost the file's stream, and only this phone has it. A comparison takes the record while a restore moves
     * the stream in, or after the app stopped right behind that: the stream still goes to the server.
     */
    @Test
    fun aStreamThatARestoreBringsGoesToAServerThatLostIt() = runBlocking {
        for (stopped in listOf(false, true)) for (wasHere in listOf(false, true)) for (edited in listOf(false, true)) {
            newServer()
            val phone = device("brings $stopped $wasHere $edited")
            val tablet = device("edits $stopped $wasHere $edited")
            val id = phone.addFile("photo.jpg", good).record.id
            phone.runUntilQuiet()
            tablet.runUntilQuiet()
            clock.advanceBy(10)
            if (edited) tablet.attachments.update(id) { it.copy(name = "new.jpg") }
            tablet.runUntilQuiet()
            if (wasHere) phone.content.streamFile(id).writeBytes(damaged(3)) else phone.content.streamFile(id).delete()
            server.streams.clear()
            phone.client.compare(phone.call())

            phone.client.restoreBrings(setOf(id))
            if (stopped) phone.content.streamFile(id).writeBytes(good) else phone.content.movingIn = setOf(id)
            phone.fetchAll()
            phone.content.streamFile(id).writeBytes(good)
            phone.content.movingIn = emptySet()
            if (!stopped) phone.client.lookAgainAfterRestore()
            phone.look()

            val case = "stopped: $stopped, a damaged one was here: $wasHere, a later version came: $edited"
            assertEquals(case, StreamWork.SEND, listed(phone).singleOrNull()?.work)
            phone.runUntilQuiet()
            assertTrue(case, server.has(id, TestDevice.sha256(good)))
        }
    }

    /**
     * Sync runs after the restore took its records, and before the good stream has moved in over the damaged one, which is
     * still here: with a stream that it never hashed, and with one that it sent and a later version that names it.
     */
    @Test
    fun whatSyncDoesWhileARestoreMovesAStreamInSettlesNothingAboutTheOneThatWasHere() = runBlocking {
        for (sentBefore in listOf(false, true)) {
            newServer()
            val phone = device("restores $sentBefore")
            val tablet = device("edits too $sentBefore")
            val id = phone.addFile("photo.jpg", damaged(3)).record.id
            if (sentBefore) {
                phone.runUntilQuiet()
                tablet.runUntilQuiet()
                clock.advanceBy(10)
                tablet.attachments.update(id) { it.copy(name = "new.jpg") }
                tablet.runUntilQuiet()
            }

            phone.content.movingIn = setOf(id)
            phone.client.restoreBrings(setOf(id))
            repeat(2) { phone.run() }
            val case = "sent before: $sentBefore"
            assertEquals("$case: nothing goes while it moves in", emptyList<ListedStream>(), listed(phone))
            phone.content.streamFile(id).writeBytes(good)
            phone.content.movingIn = emptySet()
            phone.client.lookAgainAfterRestore()
            phone.look()

            phone.runUntilQuiet()
            assertTrue(case, server.has(id, TestDevice.sha256(good)))
            assertEquals(case, TestDevice.sha256(good), phone.stored(id))
        }
    }

    /**
     * The app stopped right after the restore, and a later version comes with the hash that sync knew, while the storage
     * cannot be read. The length of the stream alone does not make it that one.
     */
    @Test
    fun aLaterVersionDoesNotSettleAStreamThatCannotBeReadNow() = runBlocking {
        val phone = device("phone")
        val tablet = device("tablet")
        val id = phone.addFile("photo.jpg", damaged(3)).record.id
        phone.runUntilQuiet()
        tablet.runUntilQuiet()
        clock.advanceBy(10)
        tablet.attachments.update(id) { it.copy(name = "new.jpg") }
        tablet.runUntilQuiet()

        phone.client.restoreBrings(setOf(id))
        phone.content.streamFile(id).writeBytes(good)
        phone.content.cannotOpen = setOf(id)
        phone.fetchAll()
        phone.content.cannotOpen = emptySet()

        assertEquals(listOf(id), phone.look())
        phone.runUntilQuiet()
        assertTrue(server.has(id, TestDevice.sha256(good)))
    }

    /** An app of an older version kept only that the stream does not fit, and wanted it fetched. */
    @Test
    fun aRowOfAnOlderVersionWaitsForTheApp() = runBlocking {
        val (_, tablet, id) = syncedFile()
        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.database.useWriterConnection { it.executeSQL("UPDATE sync_stream SET here = 0, doesNotFit = 1") }
        assertEquals(emptyList<ListedStream>(), listed(tablet))
        tablet.look()
        tablet.runUntilQuiet()
        assertEquals(TestDevice.sha256(good), tablet.stored(id))
    }

    @Test
    fun theAppIsAskedOnceForEachThingThatSyncFindsAndNotForItsOwnLook() = runBlocking {
        val (_, tablet, id) = syncedFile()
        val before = tablet.client.streamsToLookAt.value
        tablet.runUntilQuiet()
        assertEquals("nothing to look at", before, tablet.client.streamsToLookAt.value)

        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.doesNotFit(id)
        val asked = tablet.client.streamsToLookAt.value
        assertTrue(asked > before)
        tablet.client.lookAtStreams { null }
        tablet.runUntilQuiet()
        assertEquals("a look that tells nothing asks for no other", asked, tablet.client.streamsToLookAt.value)
    }

    @Test
    fun theAppIsAskedWhenAVersionThatComesNamesAnotherStream() = runBlocking {
        val (first, second, _) = restoredPhones(here = damaged(0), there = good)
        first.runUntilQuiet()
        val before = second.client.streamsToLookAt.value
        second.runUntilQuiet()
        assertTrue(second.client.streamsToLookAt.value > before)
    }

    @Test
    fun withSyncOffTheAppReadsNothing() = runBlocking {
        val (_, tablet, id) = syncedFile()
        tablet.content.streamFile(id).writeBytes(damaged(3))
        tablet.doesNotFit(id)
        tablet.client.setOn(false)
        assertEquals(emptyList<String>(), tablet.look())
        val before = tablet.client.streamsToLookAt.value
        tablet.client.setOn(true)
        assertTrue("turned on, it asks", tablet.client.streamsToLookAt.value > before)
        assertEquals(listOf(id, id), tablet.look())
    }
}
