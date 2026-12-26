package app.shkriuss.core.testing

import android.net.Uri
import app.shkriuss.core.backup.BackupChecker
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.Backups
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.ExportResult
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.RecoveryWords
import app.shkriuss.core.crypto.RecoveryWordsResult
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.RecordFields
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment

/*
 * Backups that the app of the test did not write itself: those of another
 * phone, another app, other recovery words or a newer version.
 */

/**
 * Writes a backup of [content] into the document [to], past the app's
 * screens, with the backup keys of [crypto] for the app [appName]. Fails
 * unless it was written, and returns what the writer says it wrote.
 */
fun writeBackup(crypto: ShkCrypto, appName: AppName, content: BackupContent, clock: Clock, to: Uri): ExportResult.Written {
    val app = RuntimeEnvironment.getApplication()
    val staging = File(app.cacheDir, "staging-of-another-writer").apply { mkdirs() }
    val written = runBlocking {
        Backups(app.contentResolver, crypto.backups, appName, content, staging, clock, Dispatchers.Unconfined).export(to)
    }
    check(written is ExportResult.Written) { "The backup of the test was not written: $written" }
    return written
}

/**
 * What a backup of another writer holds, with the data version
 * [dataVersion]: the [records] as they are, then a file entry for each of
 * [files], with its `id` and its bytes. Nothing checks that they fit
 * together, so a test can write what the app itself never would. It is
 * only written, never restored.
 */
class OtherContent(
    override val dataVersion: Int,
    private val records: List<BackupRecord> = emptyList(),
    private val files: List<Pair<String, ByteArray>> = emptyList(),
) : BackupContent {
    override suspend fun list(into: BackupSink) {
        records.forEach { into.record(it) }
        files.forEach { (id, bytes) -> into.file(id, bytes.size.toLong(), bytes.inputStream()) }
    }

    override fun checker(dataVersion: Int): BackupChecker = error("Only written, never checked")

    override suspend fun restore(from: CheckedBackup) = error("Only written, never restored")
}

/** A record of the type [type], which the app does not know, not deleted. Each [number] has an ID of its own. */
fun otherRecord(type: String, number: Long = 1): BackupRecord =
    BackupRecord(type, RecordFields("00000000-0000-4000-8000-%012x".format(0xabc000 + number), 1_000, 2_000, null), ByteArray(4))

/**
 * The keys of a second app named [appName], with its keyset files in a
 * folder of its own, from recovery words that are not those of the test's
 * app. The words are fixed, so the short name of their key is the same in
 * every run, and a screenshot that shows it stays the same.
 */
fun keysOfOtherWords(appName: AppName): ShkCrypto {
    val app = RuntimeEnvironment.getApplication()
    val folder = File(app.cacheDir, "keys-of-other-words-$appName").apply { deleteRecursively() }
    val other = SoftwareKeysApp(folder, appName)
    other.crypto.setup.storeDerivedKeys((RecoveryWords.parse(OTHER_WORDS) as RecoveryWordsResult.Accepted).recoveryKey)
    return other.crypto
}

/** 24 recovery words: the BIP-39 words of 32 zero bytes. */
private val OTHER_WORDS = (List(23) { "abandon" } + "art").joinToString(" ")
