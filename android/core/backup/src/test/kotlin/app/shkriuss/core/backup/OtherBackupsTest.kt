package app.shkriuss.core.backup

import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.keysOfOtherWords
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.writeBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The backups of another writer of `core/testing`, with which every app
 * tests what it says to a backup it cannot take: each is a real backup that
 * holds what the test named, and the wrong keys are really other keys.
 */
@RunWith(RobolectricTestRunner::class)
class OtherBackupsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var crypto: ShkCrypto
    private lateinit var app: FakeApp
    private val clock = TestClock()
    private val document get() = TestDocuments.uri("other.shkbackup")

    @Before
    fun anAppWithKeysAndAPicker() {
        pickerDocuments()
        crypto = SoftwareKeysApp(temporary.newFolder(), WATER).crypto
        crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())
        app = FakeApp(temporary.newFolder())
    }

    private fun check(): CheckResult = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        Backups(context.contentResolver, crypto.backups, WATER, app, temporary.newFolder(), clock, Dispatchers.Unconfined).check(document)
    }

    @Test
    fun theBackupHoldsTheRecordsAndTheFilesThatTheTestNamed() {
        val id = TestIdSource.idNumber(7)
        val content = OtherContent(dataVersion = 1, listOf(otherRecord("note"), otherRecord("note", 2)), listOf(id to pattern(300)))
        val written = writeBackup(crypto, WATER, content, clock, document)
        assertEquals(2L to 1L, written.records to written.files)
        val checked = check()
        assertTrue("$checked", checked is CheckResult.Good)
        assertEquals(
            listOf(
                "checker 1",
                "record 00000000-0000-4000-8000-000000abc001",
                "record 00000000-0000-4000-8000-000000abc002",
                "file $id 300",
                "end",
            ),
            app.checked,
        )
    }

    @Test
    fun aBackupThatCouldNotBeWrittenFailsTheTest() {
        val noKeys = SoftwareKeysApp(temporary.newFolder(), WATER).crypto
        val failure = assertThrows(IllegalStateException::class.java) { writeBackup(noKeys, WATER, OtherContent(1), clock, document) }
        assertEquals("The backup of the test was not written: NotReady", failure.message)
    }

    @Test
    fun theKeysOfOtherWordsAreNotTheAppsAndStayTheSameInEveryRun() {
        val other = keysOfOtherWords(WATER)
        writeBackup(other, WATER, OtherContent(1), clock, document)
        val keyId = other.backups.keyId()
        assertEquals(CheckResult.Refused(BackupAnswer.OtherRecoveryKey(keyId)), check())
        assertEquals(keyId, keysOfOtherWords(WATER).backups.keyId())
    }
}
