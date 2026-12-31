package app.shkriuss.trades

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.trades.TradesBackupContent
import app.shkriuss.feature.trades.TradesRepository
import app.shkriuss.feature.trades.TradesServices
import app.shkriuss.feature.trades.data.TradesDatabase
import kotlinx.coroutines.runBlocking

/** The name that Trades suggests for a backup on the day of the tests. */
const val BACKUP_NAME = "trades-2026-12-31.shkbackup"

/** Writes a backup of what the test's app holds now into the document [BACKUP_NAME], past the screens, and checks it. */
fun writeABackup(): Uri {
    val document = TestDocuments.uri(BACKUP_NAME)
    val ended = runBlocking { testApp.test.services.backups.write(document) {} }
    check(ended is BackupStep.Written) { "The backup of the test was not written: $ended" }
    return document
}

/**
 * Writes a backup of [content] into the document [BACKUP_NAME], with the
 * backup keys of [crypto] for the app [appName]: as another phone, another
 * app, other recovery words or a newer version of Trades would write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = TradesServices.APP_NAME,
): Uri = TestDocuments.uri(BACKUP_NAME).also { writeBackup(crypto, appName, content, testApp.test.clock, it) }

/**
 * Writes a backup of another phone with the same recovery key into the
 * document [BACKUP_NAME]: a database of its own, on the test's clock, that
 * [write] fills as the screens would.
 */
fun writeABackupOfAnotherPhone(write: suspend TradesRepository.() -> Unit): Uri {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val other = inMemoryTestDatabaseBuilder<TradesDatabase>(app).addCallback(SecureDelete).build()
    try {
        val clock = testApp.test.clock
        runBlocking { TradesRepository(other, clock, IdSource.RandomUuid, checkpoint = { true }).write() }
        return writeABackupOf(TradesBackupContent(other, clock, IdSource.RandomUuid, afterRestore = {}))
    } finally {
        other.close()
    }
}

/** Taps **Make a backup** in Settings and picks [to] in the file picker that Trades opens, or leaves the picker with null. */
fun ComposeTestRule.makeABackup(scenario: ActivityScenario<TradesActivity>, to: Uri? = TestDocuments.uri(BACKUP_NAME)): Intent =
    pick(scenario, BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, to)

/** Taps **Restore a backup** in Settings and picks [from] in the file picker that Trades opens. */
fun ComposeTestRule.pickABackup(scenario: ActivityScenario<TradesActivity>, from: Uri): Intent =
    pick(scenario, BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, from)

/** What Trades asked the file picker for. */
private fun ComposeTestRule.pick(scenario: ActivityScenario<TradesActivity>, @StringRes row: Int, action: String, picked: Uri?): Intent {
    tap(row)
    val asked = waitForOpened(scenario) { it.action == action }
    theOpenedScreenCloses(scenario, picked = picked)
    return asked
}
