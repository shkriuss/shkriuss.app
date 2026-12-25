package app.shkriuss.core.crypto

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The keyset files in `shk-keys/`: one file per keyset, named after it,
 * and replaced so that a stop leaves the old file or the new one, whole.
 */
class KeysetFilesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun aFileHasTheNameOfItsKeyset() {
        val folder = File(temporary.root, "shk-keys")
        val files = KeysetFiles(folder)
        assertNull(files.read(KeysetName.RECORD))

        KeysetName.entries.forEach { files.replace(it, it.text.toByteArray()) }

        assertEquals(
            listOf("backup", "file-key", "file-key-kept", "file-key-old", "record", "recovery"),
            folder.list()!!.sorted(),
        )
        KeysetName.entries.forEach { assertArrayEquals(it.text.toByteArray(), files.read(it)) }
    }

    @Test
    fun replacingLeavesOnlyTheNewFile() {
        val folder = temporary.newFolder()
        val files = KeysetFiles(folder)
        files.replace(KeysetName.RECORD, byteArrayOf(1, 2, 3))
        files.replace(KeysetName.RECORD, byteArrayOf(4, 5))

        assertArrayEquals(byteArrayOf(4, 5), files.read(KeysetName.RECORD))
        assertEquals(listOf("record"), folder.list()!!.toList())
    }

    @Test
    fun deletingRemovesTheFile() {
        val folder = temporary.newFolder()
        val files = KeysetFiles(folder)
        files.replace(KeysetName.FILE_KEY_OLD, byteArrayOf(1))
        files.delete(KeysetName.FILE_KEY_OLD)
        files.delete(KeysetName.FILE_KEY_OLD)

        assertNull(files.read(KeysetName.FILE_KEY_OLD))
        assertEquals(emptyList<String>(), folder.list()!!.toList())
    }

    @Test
    fun whatAStoppedReplacementLeftBehindIsRemoved() {
        val folder = temporary.newFolder()
        val files = KeysetFiles(folder)
        files.replace(KeysetName.RECORD, byteArrayOf(1, 2, 3))
        // The app stopped after it wrote the new file and before it renamed it.
        File(folder, "record.tmp").writeBytes(byteArrayOf(9))
        File(folder, "backup.tmp").writeBytes(byteArrayOf(9))

        assertEquals(setOf(KeysetName.RECORD), files.tidy())

        assertEquals(listOf("record"), folder.list()!!.toList())
        assertArrayEquals("the old file is whole", byteArrayOf(1, 2, 3), files.read(KeysetName.RECORD))
        assertNull(files.read(KeysetName.BACKUP))
    }

    @Test
    fun anUnknownFileMeansNotEveryKeysetWasSeen() {
        val folder = temporary.newFolder()
        val files = KeysetFiles(folder)
        files.replace(KeysetName.RECORD, byteArrayOf(1))
        File(folder, "something-else").writeBytes(byteArrayOf(1))

        assertNull(files.tidy())
        assertTrue("it is left alone", File(folder, "something-else").exists())
    }

    @Test
    fun aSetAsideCopyGoesNextToTheFolderIsNumberedAndIsNeverWrittenOver() {
        val folder = File(temporary.root, "shk-keys")
        val setAside = File(temporary.root, "shk-keys-set-aside")
        val files = KeysetFiles(folder)
        files.replace(KeysetName.FILE_KEY, byteArrayOf(1))
        files.replace(KeysetName.FILE_KEY_OLD, byteArrayOf(7))

        files.setAside(KeysetName.FILE_KEY)
        files.setAside(KeysetName.FILE_KEY)
        files.replace(KeysetName.FILE_KEY, byteArrayOf(2))
        files.setAside(KeysetName.FILE_KEY)
        files.setAside(KeysetName.FILE_KEY_OLD)
        files.setAside(KeysetName.RECORD)

        assertEquals("the same bytes are copied once", listOf("file-key-1", "file-key-2", "file-key-old-1"), setAside.list()!!.sorted())
        assertArrayEquals(byteArrayOf(1), File(setAside, "file-key-1").readBytes())
        assertArrayEquals(byteArrayOf(2), File(setAside, "file-key-2").readBytes())
        assertArrayEquals("the file itself stays", byteArrayOf(2), files.read(KeysetName.FILE_KEY))
        assertEquals("start-up cleaning still sees only keyset files", setOf(KeysetName.FILE_KEY, KeysetName.FILE_KEY_OLD), files.tidy())
    }

    @Test
    fun aSetAsideCopyIsSafeOnlyOnceItsNameIsOnStorage() {
        val folder = temporary.newFolder("shk-keys")
        var storageFails = true
        val files = KeysetFiles(folder, flush = { if (storageFails) throw IOException("The folder could not be flushed") })
        File(folder, "record").writeBytes(byteArrayOf(1, 2, 3))

        // The copy is there after the first call. A power loss could still take it back, so no call may call it safe.
        repeat(2) { call ->
            assertEquals("call $call", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { files.setAside(KeysetName.RECORD) })
        }
        storageFails = false
        files.setAside(KeysetName.RECORD)

        assertEquals("one copy", listOf("record-1"), File(temporary.root, "shk-keys-set-aside").list()!!.toList())
    }

    @Test
    fun aFolderThatDoesNotExistYetHoldsNoKeysetButItsListSaysNothing() {
        val files = KeysetFiles(File(temporary.root, "not-there"))
        // A missing folder looks the same as one Android cannot read, so start deletes no key then.
        assertNull(files.tidy())
        assertNull(files.read(KeysetName.RECORD))
        files.delete(KeysetName.RECORD)
    }

    @Test
    fun aFolderThatCannotBeListedSaysNothing() {
        val path = temporary.newFolder().path
        KeysetFiles(File(path)).replace(KeysetName.RECORD, byteArrayOf(1))
        val unlistable = object : File(path) {
            override fun listFiles(): Array<File>? = null
        }

        assertNull(KeysetFiles(unlistable).tidy())
    }
}
