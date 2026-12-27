package app.shkriuss.core.crypto

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun whatAStoppedReplacementLeftBehindAndCannotBeDeletedNowStopsNothingAndGoesLater() {
        val folder = temporary.newFolder()
        var refused = setOf("file-key.tmp")
        val files = KeysetFiles(folder, deleteFile = { file -> if (file.name in refused) throw IOException("The storage refused") else assertTrue(file.delete()) })
        files.replace(KeysetName.RECORD, byteArrayOf(1, 2, 3))
        files.replace(KeysetName.FILE_KEY, byteArrayOf(4, 5))
        listOf("backup.tmp", "file-key.tmp", "record.tmp").forEach { File(folder, it).writeBytes(byteArrayOf(9)) }

        assertEquals("every keyset file was seen", setOf(KeysetName.RECORD, KeysetName.FILE_KEY), files.tidy())

        assertEquals("the others are gone", listOf("file-key", "file-key.tmp", "record"), folder.list()!!.sorted())
        assertArrayEquals("the key file is whole", byteArrayOf(4, 5), files.read(KeysetName.FILE_KEY))
        assertArrayEquals(byteArrayOf(1, 2, 3), files.read(KeysetName.RECORD))

        refused = emptySet()
        assertEquals(setOf(KeysetName.RECORD, KeysetName.FILE_KEY), files.tidy())
        assertEquals("each start tries again", listOf("file-key", "record"), folder.list()!!.sorted())
    }

    @Test
    fun aWriteThatFailsIsReportedAndLeavesTheOldFileWhole() {
        val folder = temporary.newFolder()
        val files = KeysetFiles(folder)
        files.replace(KeysetName.RECORD, byteArrayOf(1, 2, 3))

        // The new file cannot even be made: a folder that is not empty has its name.
        val inTheWay = File(folder, "record.tmp/file").apply { assertTrue(parentFile!!.mkdir() && createNewFile()) }
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { files.replace(KeysetName.RECORD, byteArrayOf(9)) })
        assertArrayEquals("the old file is whole", byteArrayOf(1, 2, 3), files.read(KeysetName.RECORD))

        assertTrue(inTheWay.parentFile!!.deleteRecursively())
        files.replace(KeysetName.RECORD, byteArrayOf(9))
        assertArrayEquals(byteArrayOf(9), files.read(KeysetName.RECORD))
    }

    @Test
    fun aWriteThatStopsBeforeItsRenameLeavesNothingBehind() {
        val folder = temporary.newFolder()
        val files = KeysetFiles(folder)
        // The new file is written, but cannot take its place: a folder that is not empty is there.
        assertTrue(File(folder, "record/file").run { parentFile!!.mkdir() && createNewFile() })

        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { files.replace(KeysetName.RECORD, byteArrayOf(9)) })

        assertEquals("no copy of the keyset stays", listOf("record"), folder.list()!!.toList())
    }

    @Test
    fun aWriteIsDoneOnlyOnceItsNameIsOnStorage() {
        val folder = temporary.newFolder()
        var storageFails = false
        val files = KeysetFiles(folder, flush = { if (storageFails) throw IOException("The folder could not be flushed") })
        files.replace(KeysetName.RECORD, byteArrayOf(1, 2, 3))

        // A power loss could still bring the old file back.
        storageFails = true
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { files.replace(KeysetName.RECORD, byteArrayOf(9)) })

        assertArrayEquals("one of the two is there, whole", byteArrayOf(9), files.read(KeysetName.RECORD))
        assertEquals(listOf("record"), folder.list()!!.toList())
    }

    @Test
    fun aFileThatCannotBeDeletedNowIsNotCalledRemoved() {
        val folder = temporary.newFolder()
        var storageRefuses = true
        val files = KeysetFiles(folder, deleteFile = { file -> if (storageRefuses) throw IOException("The storage refused") else assertTrue(file.delete()) })
        files.replace(KeysetName.FILE_KEY_OLD, byteArrayOf(1))

        repeat(2) { call ->
            assertEquals("call $call", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { files.delete(KeysetName.FILE_KEY_OLD) })
        }
        assertArrayEquals("the file is as it was", byteArrayOf(1), files.read(KeysetName.FILE_KEY_OLD))

        storageRefuses = false
        files.delete(KeysetName.FILE_KEY_OLD)
        assertTrue(files.isMissing(KeysetName.FILE_KEY_OLD))
    }

    @Test
    fun aRemovalIsDoneOnlyOnceItIsOnStorage() {
        val folder = temporary.newFolder()
        var storageFails = false
        val files = KeysetFiles(folder, flush = { if (storageFails) throw IOException("The folder could not be flushed") })
        files.replace(KeysetName.RECORD, byteArrayOf(1))

        // The file is gone after the first call. A power loss could still bring it back, so no call may call it removed.
        storageFails = true
        repeat(2) { call ->
            assertEquals("call $call", BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { files.delete(KeysetName.RECORD) })
        }
        storageFails = false
        files.delete(KeysetName.RECORD)
    }

    @Test
    fun aFileThatAndroidCannotLookAtIsNotCalledRemoved() {
        // A file in the place of the folder: Android cannot say whether anything is in it.
        val files = KeysetFiles(temporary.newFile())

        assertFalse("it may be there", files.isMissing(KeysetName.RECORD))
        assertEquals(BlobAnswer.NEEDS_KEYS_NOT_HERE_NOW, TestKeys.answerOf { files.delete(KeysetName.RECORD) })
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
    fun aKeysetFileThatAndroidCannotLookAtForAMomentIsNeverDeletedAtStart() {
        KeysetName.entries.forEach { name ->
            val path = temporary.newFolder().path
            KeysetFiles(File(path)).replace(name, byteArrayOf(1, 2, 3))

            assertNull("${name.text}: not every file was seen, so no hardware key may go", KeysetFiles(FolderWithOneFailedLook(path)).tidy())

            assertArrayEquals("${name.text} is still there", byteArrayOf(1, 2, 3), KeysetFiles(File(path)).read(name))
        }
    }

    @Test
    fun aLeftOverFileThatAndroidCannotLookAtForAMomentGoesAtALaterStart() {
        val path = temporary.newFolder().path
        KeysetFiles(File(path)).replace(KeysetName.FILE_KEY, byteArrayOf(1, 2, 3))
        File(path, "file-key.tmp").writeBytes(byteArrayOf(9))

        assertNull(KeysetFiles(FolderWithOneFailedLook(path)).tidy())

        assertEquals(setOf(KeysetName.FILE_KEY), KeysetFiles(File(path)).tidy())
        assertEquals(listOf("file-key"), File(path).list()!!.toList())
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

    /** The folder at [path]. Android cannot look at any of its files the first time it is asked, and can after that. */
    private class FolderWithOneFailedLook(path: String) : File(path) {
        override fun listFiles(): Array<File>? = super.listFiles()?.map { OneFailedLook(it.path) }?.toTypedArray()
    }

    /** `isFile` says "no" also for a file whose details cannot be read. */
    private class OneFailedLook(path: String) : File(path) {
        private var looks = 0

        override fun isFile(): Boolean = looks++ > 0 && super.isFile()
    }
}
