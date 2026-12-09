package app.shkriuss.core.backup

import app.shkriuss.core.testing.TestIdSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * A check gives what a backup holds to the app's own checks
 * (`BackupContent.checker`), and what they refuse passes through, as at a
 * restore. So a backup that the app cannot restore is found by the check
 * (item 8 of "What the tests must cover" in backup-format.md). A restore
 * that finds another backup in the file does the same before the app asks
 * again.
 */
class AppChecksTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val one = TestIdSource.idNumber(1)
    private val two = TestIdSource.idNumber(2)

    /** Every step of the app's checks for the backup of [backupOfTwoRecordsAndAFile], in order. */
    private val steps = listOf("checker 1", "record $one", "record $two", "file $two $FILE_SIZE", "end")

    /**
     * A device that made a backup of a record and a file record with its
     * file, and a second device of the same user. The file makes the
     * stream three segments long: the records and the start of the File
     * entry are in the first, so that a file cut at its end still gives
     * them to the app's checks.
     */
    private fun backupOfTwoRecordsAndAFile(secondDataVersion: Int = 1): Pair<ByteArray, Device> {
        val first = Device(temporary)
        val second = Device(temporary, secondDataVersion)
        second.giveKeys(first.giveKeys())
        first.app.add(record(1), record(2, type = "file"))
        first.app.putFile(2, pattern(FILE_SIZE))
        return first.backup() to second
    }

    @Test
    fun whatTheAppsChecksRefuseAtAnyStepPassesThroughTheCheckAndNothingChanges() {
        for (step in steps) {
            val (file, device) = backupOfTwoRecordsAndAFile()
            device.app.cannotRead = step

            val thrown = runCatching { device.check(file) }.exceptionOrNull()

            assertTrue("$step: ${thrown ?: "no refusal"}", thrown is CannotReadException)
            assertEquals("$step: the checks are not called after they refused", steps.takeWhile { it != step } + step, device.app.checked)
            assertEquals("$step: the check never restores", 0, device.app.restores)
            assertEquals("$step: the app is as it was", emptyMap<String, String>(), device.app.snapshot())
            assertEquals("$step: nothing is in staging", emptyList<String>(), device.stagingFolder.list().orEmpty().toList())
        }
    }

    @Test
    fun aFileCutAfterWhatTheAppsChecksRefuseIsDamaged() {
        for (step in steps) {
            val (file, device) = backupOfTwoRecordsAndAFile()
            device.app.cannotRead = step
            val cut = file.copyOf(file.size - 1)

            assertEquals("$step: the file is read to its end before the app's refusal", BackupAnswer.Damaged, device.answerOf(cut))
            // The records and the File entry are in the first segment, which is whole. A cut file has no end.
            val seen = if (step == "end") steps.dropLast(1) else steps.takeWhile { it != step } + step
            assertEquals("$step: the app's checks got what came before the cut, up to their refusal", seen, device.app.checked)
        }
    }

    @Test
    fun theAppsChecksGetTheDataVersionOfTheBackup() {
        val (file, device) = backupOfTwoRecordsAndAFile(secondDataVersion = 3)

        assertTrue(device.check(file) is CheckResult.Good)

        assertEquals("an older backup", steps, device.app.checked)
    }

    @Test
    fun anotherBackupFoundAtTheRestorePassesTheAppsChecksBeforeTheQuestionComesAgain() {
        for (step in steps + "none") {
            val (file, device) = backupOfTwoRecordsAndAFile()
            val now = (device.check(file) as CheckResult.Good).backup
            device.app.checked.clear()
            // The question showed an older backup. A storage app put this one into the document before Restore.
            val shown = now.copy(madeAt = now.madeAt - 60_000)
            device.app.cannotRead = step

            val answer = runCatching { device.restore(file, shown) }

            if (step == "none") {
                assertEquals("the app asks again", RestoreResult.Changed(now), answer.getOrNull())
                assertEquals("its checks took all of it first", steps, device.app.checked)
            } else {
                val thrown = answer.exceptionOrNull()
                assertTrue("$step: ${thrown ?: answer.getOrNull()}", thrown is CannotReadException)
                assertEquals("$step: the checks are not called after they refused", steps.takeWhile { it != step } + step, device.app.checked)
            }
            assertEquals("$step: nothing was restored", 0, device.app.restores)
            assertEquals("$step: the app is as it was", emptyMap<String, String>(), device.app.snapshot())
            assertEquals("$step: nothing is left in staging", emptyList<String>(), device.stagingFolder.list().orEmpty().toList())
        }
    }

    @Test
    fun aRestoreLeavesTheChecksToTheAppsRestore() {
        val (file, device) = backupOfTwoRecordsAndAFile()

        assertTrue(device.restore(file) is RestoreResult.Restored)

        assertEquals(emptyList<String>(), device.app.checked)
    }

    private companion object {
        /** Bytes of the file: a little over two segments of the stream. */
        const val FILE_SIZE = 2_500_000
    }
}
