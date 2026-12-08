package app.shkriuss.core.crypto

import app.shkriuss.core.crypto.fixtures.SoftwareHardwareKeys
import java.io.ByteArrayInputStream
import java.security.MessageDigestSpi
import java.security.Provider
import java.security.Security
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * No Play services provider ("No Play services provider" in
 * crypto-design.md, item 8 of "What the tests must cover"): `core/crypto`
 * refuses to work if a provider named `GmsCore_OpenSSL` is installed. This
 * test installs a fake one and expects the refusal, before any work: no
 * way in hashes anything first.
 */
class ProviderCheckTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /**
     * A provider with the name of the one that Play services installs. It
     * offers only a SHA-256, which counts each time it is taken, so that a
     * hash worked out before the refusal shows.
     */
    private class FakePlayServicesProvider : Provider("GmsCore_OpenSSL", 1.0, "A fake for the test") {
        init {
            putService(
                object : Service(this, "MessageDigest", "SHA-256", CountedSha256::class.java.name, null, null) {
                    override fun newInstance(constructorParameter: Any?): Any = CountedSha256()
                },
            )
        }
    }

    /** A SHA-256 that only counts that it was taken. Its digest is not a hash. */
    private class CountedSha256 : MessageDigestSpi() {
        init {
            taken++
        }

        override fun engineUpdate(input: Byte) = Unit

        override fun engineUpdate(input: ByteArray, offset: Int, length: Int) = Unit

        override fun engineDigest(): ByteArray = ByteArray(32)

        override fun engineReset() = Unit
    }

    @After
    fun removeTheFake() {
        Security.removeProvider("GmsCore_OpenSSL")
    }

    @Test
    fun everyWayInRefusesWhileTheProviderIsInstalled() {
        val app = TestApp(temporary.newFolder())
        val crypto = app.open()
        val key = TestKeys.vectorRecoveryKey()
        val wordList = key.words()
        val words = wordList.joinToString(" ")
        val notInTheList = (listOf("notaword") + wordList.drop(1)).joinToString(" ")
        val notTogether = (wordList.dropLast(1) + wrongChecksum(wordList.last())).joinToString(" ")
        assertTrue(RecoveryWords.parse(notInTheList) is RecoveryWordsResult.WordNotInList)
        assertTrue(RecoveryWords.parse(notTogether) is RecoveryWordsResult.DoNotBelongTogether)
        crypto.setup.storeDerivedKeys(key)
        val fileKey = crypto.files.newFileKey()
        val id = "00112233-4455-4677-8899-aabbccddeeff"
        val sealed = crypto.records.seal(id, ByteArray(4))
        val sync = TestApp(temporary.newFolder(), SoftwareHardwareKeys(), RecoveryKeyDeriver.SYNC).open().sync
        val deviceKey = sync.makeDeviceKey(1)

        // First in the order, as Play services puts its own.
        Security.insertProviderAt(FakePlayServicesProvider(), 1)

        val waysIn = mapOf<String, () -> Unit>(
            "seal a record" to { crypto.records.seal(id, ByteArray(4)) },
            "open a record" to { crypto.records.open(id, sealed) },
            "make a file key" to { crypto.files.newFileKey() },
            "wrap a file key" to { crypto.files.wrap(id, fileKey) },
            "encrypt a file" to { TestKeys.encryptFile(fileKey, id, ByteArray(4)) },
            "read a backup's key ID" to { crypto.backups.keyId() },
            "create a recovery key" to { crypto.setup.createRecoveryKey() },
            "read the words" to { RecoveryWords.parse(words) },
            "read a word that is not in the list" to { RecoveryWords.parse(notInTheList) },
            "read words that do not belong together" to { RecoveryWords.parse(notTogether) },
            "show the words" to { key.words() },
            "check words at their positions" to { key.hasWordsAt(mapOf(1 to wordList.first())) },
            "hash a stream" to { StreamHash.of(ByteArrayInputStream(ByteArray(4))) },
            "name a device" to { DeviceId.ofPublicKey(ByteArray(P256.PUBLIC_KEY_BYTES)) },
            "make a join request" to {
                DeviceJoinRequest.of(ByteArray(16), "https://sync.example.workers.dev", ByteArray(P256.PUBLIC_KEY_BYTES))
            },
            "sign a request" to { sync.signRequest(deviceKey, ByteArray(16), 0, RequestMethod.GET, "/v1/heads", ByteArray(0)) },
            "store derived keys" to { crypto.setup.storeDerivedKeys(key) },
            "read the app lock state" to { crypto.appLock.state() },
            "read the status" to { crypto.status() },
            "start" to { app.open() },
        )
        waysIn.forEach { (what, way) ->
            val before = taken
            try {
                way()
                fail("$what worked next to a Play services provider")
            } catch (_: PlayServicesProviderException) {
                // core/crypto refuses to work.
            }
            assertEquals("$what hashed with the Play services provider before it refused", before, taken)
        }
    }

    @Test
    fun withoutTheProviderEverythingWorksAgain() {
        val words = TestKeys.vectorRecoveryKey().words().joinToString(" ")
        Security.addProvider(FakePlayServicesProvider())
        try {
            RecoveryWords.parse(words)
            fail("worked next to a Play services provider")
        } catch (_: PlayServicesProviderException) {
            // Refused.
        }
        Security.removeProvider("GmsCore_OpenSSL")

        val accepted = RecoveryWords.parse(words) as RecoveryWordsResult.Accepted
        assertEquals("b19d376f", accepted.recoveryKey.keyId.toString())
        assertEquals(words, accepted.recoveryKey.words().joinToString(" "))
    }

    /** The word next to [last] in the list: the same first three bits, so only the checksum is wrong. */
    private fun wrongChecksum(last: String): String = RecoveryWords.list[RecoveryWords.list.indexOf(last) xor 1]

    private companion object {
        /** How many times the fake provider's SHA-256 was taken. */
        @Volatile
        var taken = 0
    }
}
