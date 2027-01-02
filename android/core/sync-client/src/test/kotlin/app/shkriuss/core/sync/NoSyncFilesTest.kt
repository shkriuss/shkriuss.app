package app.shkriuss.core.sync

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What an app that stores no files answers sync ([NoSyncFiles]). */
class NoSyncFilesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val id = "6f0c2b8e-7a5d-4c3e-9b1a-2d4e6f8a0c1e"

    @Test
    fun noFileIsHereOrWantedAndNoFileKeyHoldsARecordBack() = runBlocking<Unit> {
        assertFalse(NoSyncFiles.hasStream(id, 0))
        assertFalse(NoSyncFiles.mayHaveStream(id, 0))
        assertFalse(NoSyncFiles.isMovingIn(id))
        assertFalse(NoSyncFiles.wantsStream(id))
        assertFalse(NoSyncFiles.fileKeysOnlyOnThisPhone())
        assertThrows(IllegalStateException::class.java) { NoSyncFiles.openStream(id) }
    }

    @Test
    fun aStreamThatCameAllTheSameIsDeletedAndDoesNotCountAsHere() = runBlocking<Unit> {
        val fetched = File(temporary.newFolder(), "fetched").apply { writeBytes(ByteArray(3)) }
        assertFalse(NoSyncFiles.moveStreamIn(id, fetched))
        assertFalse("no record names it", fetched.exists())

        fetched.writeBytes(ByteArray(3))
        assertFalse(NoSyncFiles.replaceStream(id, fetched) { true })
        assertFalse("no record names it", fetched.exists())
    }
}
