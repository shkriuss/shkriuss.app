package app.shkriuss.core.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Which key sealed a file key, read from the sealed file key alone ("Kind
 * 4: wrapped file key" in crypto-design.md). Sync sends the record of a
 * file only if it names the key that sync seals with.
 */
class WrappedFileKeyTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val fileId = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"

    @Test
    fun theKeyIdOfTheExampleInCryptoDesign() {
        // The first bytes of its blob, up to the nonce.
        assertEquals("b19d376f", WrappedFileKey.keyIdOf(hex("53484b010401b19d376f808182838485868788898a8b8c8d")).toString())
    }

    @Test
    fun aFileKeyNamesTheKeyThatSealedIt() {
        val app = TestApp(temporary.newFolder())
        val before = app.open().files
        val sealedBefore = before.wrap(fileId, before.newFileKey())
        val recoveryKey = TestKeys.vectorRecoveryKey()
        assertEquals(KeySetupResult.STORED, app.open().setup.storeDerivedKeys(recoveryKey))

        val files = app.open().files
        val sealedAgain = files.sealAgain(fileId, sealedBefore)

        assertEquals(recoveryKey.keyId, WrappedFileKey.keyIdOf(sealedAgain))
        assertTrue(files.isSealedByCurrentKey(sealedAgain))
        assertFalse("the key of before has an ID of its own", recoveryKey.keyId == WrappedFileKey.keyIdOf(sealedBefore))
        assertFalse(files.isSealedByCurrentKey(sealedBefore))
    }

    @Test
    fun oneTooShortToNameAKeyNamesNone() {
        val start = hex("53484b010401f1020304")
        (0 until start.size).forEach { length -> assertNull("$length bytes", WrappedFileKey.keyIdOf(start.copyOf(length))) }
        assertEquals("f1020304", WrappedFileKey.keyIdOf(start).toString())
    }
}
