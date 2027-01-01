package app.shkriuss.core.photos.files

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.BlobAnswer
import app.shkriuss.core.crypto.BlobException
import app.shkriuss.core.crypto.RecoveryWords
import app.shkriuss.core.crypto.RecoveryWordsResult
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The bytes of a thumbnail on the phone, and when one goes ("Thumbnails" in
 * docs/architecture/large-files.md), with real keys.
 */
@RunWith(RobolectricTestRunner::class)
class ThumbnailStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val keys by lazy { SoftwareKeysApp(File(temporary.newFolder(), "shk-keys"), AppName.of("water")) }
    private val files get() = keys.crypto.files
    private val streams = StreamStore(testDatabaseFile())
    private val store = streams.thumbnails

    /** The app has its keys from the recovery key of the test vectors in docs/security/crypto-design.md. */
    private fun takeRecoveryKey() {
        val words = "abandon amount liar amount expire adjust cage candy arch gather drum bullet absurd math era live " +
            "bid rhythm alien crouch range attend journey unaware"
        keys.crypto.setup.storeDerivedKeys((RecoveryWords.parse(words) as RecoveryWordsResult.Accepted).recoveryKey)
    }

    private fun write(id: String = FILE, content: ByteArray = CONTENT, isHere: () -> Boolean = { true }) =
        runBlocking { store.write(id, content, files, isHere) }

    private fun stored(id: String = FILE) = File(store.folder, id)

    private fun names(): Set<String> = store.folder.list().orEmpty().toSet()

    /** Whoever changes the bytes makes every thumbnail of every phone anew, so that has to be meant. */
    @Test
    fun theBytesAreThoseOfTheExample() {
        takeRecoveryKey()
        store.folder.mkdirs()
        stored().writeBytes(EXAMPLE)

        assertEquals("thumbnail test", store.read(FILE, files)?.decodeToString())
        assertTrue(stored().isFile)
    }

    @Test
    fun aThumbnailIsStoredEncryptedWithANewKeyEachTime() {
        write()
        val first = stored().readBytes()
        write()

        assertArrayEquals(CONTENT, store.read(FILE, files))
        assertEquals("No part is left", setOf(FILE), names())
        assertEquals(File(streams.folder.parentFile, "thumbnails"), store.folder)
        val second = stored().readBytes()
        assertFalse(first.contentEquals(second))
        val start = 2 + (first[0].toInt() shl 8) + (first[1].toInt() and 0xFF)
        val salts = listOf(first, second).map { it.copyOfRange(start + 6, start + 38).toList() }
        assertEquals("The salt of each stream", 2, salts.toSet().size)
        assertFalse(second.toString(Charsets.ISO_8859_1).contains(CONTENT.toString(Charsets.ISO_8859_1)))
    }

    @Test
    fun theIdOfAThumbnailIsTheOneOfItsFileWithVersionEight() =
        assertEquals("7c9e6679-7425-80de-944b-e07fc1f90ae7", thumbnailIdOf("7c9e6679-7425-40de-944b-e07fc1f90ae7"))

    /** What does not open is deleted, so that the app makes it again. */
    @Test
    fun whatIsNotTheThumbnailOfTheFileDoesNotOpenAndGoes() {
        write()
        val good = stored().readBytes()
        val length = good[1].toInt() and 0xFF
        fun changed(place: Int) = good.copyOf().also { it[place] = (it[place] + 1).toByte() }
        write(OTHER)
        val bad = mapOf(
            "another one" to stored(OTHER).readBytes(),
            "nothing" to ByteArray(0),
            "one byte" to good.copyOf(1),
            "no key" to byteArrayOf(0, 0) + good.drop(2),
            "a key longer than 1,024 bytes" to byteArrayOf(4, 1) + good.drop(2) + ByteArray(2_000),
            "a key longer than all of it" to good.copyOf(length),
            "no picture" to good.copyOf(2 + length),
            "a cut one" to good.copyOf(good.size - 1),
            "a longer one" to good + 0,
            "another length" to changed(1),
            "a changed key" to changed(length),
            "a changed picture" to changed(good.size - 20),
            "one of millions of bytes" to good + ByteArray(2_000_000),
        )

        bad.forEach { (what, bytes) ->
            stored().writeBytes(bytes)
            assertNull(what, store.read(FILE, files))
            assertFalse(what, stored().exists())
        }
        stored().writeBytes(good)
        assertArrayEquals(CONTENT, store.read(FILE, files))
        assertNull("There is none", store.read(ID_OF_NONE, files))
    }

    /** The stream of a file, and its key, in the place of a thumbnail: both are bound to another ID. */
    @Test
    fun aFileDoesNotOpenAsAThumbnail() {
        val key = files.newFileKey()
        val wrapped = files.wrap(FILE, key)
        store.folder.mkdirs()
        stored().outputStream().use { output ->
            output.write(byteArrayOf(0, wrapped.size.toByte()) + wrapped)
            key.encryptingStream(FILE, output).use { it.write(CONTENT) }
        }

        assertNull(store.read(FILE, files))
    }

    /** The app is locked: this says nothing against the thumbnail. */
    @Test
    fun aThumbnailStaysWhileTheKeysCannotBeUsed() {
        takeRecoveryKey()
        write()
        keys.crypto.onScreenOff()
        keys.phoneLocked = true

        val refused = assertThrows(BlobException::class.java) { store.read(FILE, files) }
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, refused.answer)
        assertThrows(BlobException::class.java) { write(OTHER) }
        assertEquals(setOf(FILE), names())

        keys.phoneLocked = false
        assertArrayEquals(CONTENT, store.read(FILE, files))
    }

    @Test
    fun aThumbnailThatThePhoneCannotStoreLeavesNothing() {
        store.folder.writeText("a file where the folder belongs")
        assertThrows(IOException::class.java) { write() }
        store.folder.delete()

        // A folder in the place of the thumbnail: the rename fails.
        File(stored(), "inside").mkdirs()
        assertThrows(IOException::class.java) { write() }
        assertEquals(setOf(FILE), names())
        assertNull(store.read(FILE, files))
    }

    /** The app writes none that is so large, so whatever it is, it is not read into memory. */
    @Test
    fun whatIsTooLargeForAThumbnailGoes() = runBlocking {
        store.write(FILE, ByteArray(2_000_000), files) { true }

        assertNull(store.read(FILE, files))
        assertEquals(emptySet<String>(), names())
    }

    @Test
    fun aThumbnailGoesWithTheStreamOfItsFile() {
        listOf(FILE, OTHER).forEach { id ->
            write(id)
            streams.folder.mkdirs()
            streams.stream(id).writeBytes(byteArrayOf(1))
        }

        assertTrue(streams.remove(FILE))
        assertEquals(setOf(OTHER), names())

        // The stream is gone already, as after a stop between the two.
        streams.stream(OTHER).delete()
        assertTrue(streams.remove(OTHER))
        assertEquals(emptySet<String>(), names())
        assertEquals("Each stream that went", 1, streams.changeCount)
    }

    @Test
    fun aThumbnailThatCannotBeRemovedIsToldAndTheStreamGoes() {
        File(stored(), "inside").mkdirs()
        streams.folder.mkdirs()
        streams.stream(FILE).writeBytes(byteArrayOf(1))

        assertFalse(streams.remove(FILE))
        assertFalse(streams.has(FILE))
    }

    @Test
    fun aStreamThatCannotBeRemovedIsToldAndTheThumbnailGoes() {
        write()
        File(streams.stream(FILE), "inside").mkdirs()

        assertFalse(streams.remove(FILE))
        assertEquals(emptySet<String>(), names())
    }

    @Test
    fun oneThatCannotBeRemovedHoldsUpNoOtherAndNotTheMoveOfTheKeys() = runBlocking {
        val stuck = File(stored(), "inside").apply { mkdirs() }
        write(OTHER)
        assertFalse(store.removeAllBut(listOf(stored(), stored(OTHER)), keep = emptySet()))
        assertEquals(setOf(FILE), names())
        assertFalse(store.removeAllAnd { throw AssertionError("The key goes before the thumbnail") })

        assertTrue(stuck.delete() && stored().delete() && store.folder.delete())
        store.folder.writeText("a file where the folder belongs")
        assertFalse("Nobody knows what is there", store.removeAllAnd { throw AssertionError("The key goes before the thumbnails") })
    }

    /** Whoever erases the file did not see the thumbnail, which came after it. */
    @Test
    fun aThumbnailWrittenWhileItsFileWasErasedGoes() {
        write(isHere = { false })

        assertEquals(emptySet<String>(), names())
    }

    /** The key that sealed them goes right after: one that is written in between would never open. */
    @Test
    fun noneIsWrittenBetweenTheRemovalOfAllAndWhatFollows() = runBlocking {
        write()
        File(store.folder, "$OTHER.part").writeBytes(byteArrayOf(1))
        lateinit var late: Deferred<Unit>

        val isDone = store.removeAllAnd {
            assertEquals(emptySet<String>(), names())
            late = async(start = CoroutineStart.UNDISPATCHED) { store.write(OTHER, CONTENT, files) { true } }
            assertEquals(emptySet<String>(), names())
            true
        }

        assertTrue(isDone)
        late.await()
        assertEquals(setOf(OTHER), names())
        assertFalse("The answer of what follows", store.removeAllAnd { false })
        store.folder.delete()
        assertTrue("There is no folder", store.removeAllAnd { true })
    }

    private companion object {
        const val FILE = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
        const val OTHER = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0fe"
        const val ID_OF_NONE = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0fd"
        val CONTENT = ByteArray(20_000) { (it % 251).toByte() }

        /** "Kind 4 and kind 2 in a thumbnail" in docs/security/crypto-design.md, for [FILE]. It was not made with the code that it tests. */
        val EXAMPLE = (
            "00b553484b010401b19d376f808182838485868788898a8b8c8d8e8f90919293" +
                "94959697cbcbd5a521af018ed74a13ea64fbbe296353cabfef7eb6763a10d101" +
                "c998fd871dee2a714739c22cc81c1910f4e485dd0bde9248d796be04fd4f7386" +
                "a016cf774dbb16b8010c32089de847b1133a229e418a73800db4463912ca3b3c" +
                "1f09602277ee917ce22f2fadd8c5b02f4fc7d65c6f2cadd30c68fe9afa9e0051" +
                "9fe825245026b48e1438d82e3e538db4fa1be7345f6d7c53484b010228606162" +
                "636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f101112" +
                "13141516b365c425a8dc81b1dd5180abc4b8e74ca54419b6a7897c495b0abd20" +
                "cfb2"
            ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
