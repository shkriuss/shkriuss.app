package app.shkriuss.shelf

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
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.shelf.ShelfRepository
import app.shkriuss.feature.shelf.ShelfServices
import kotlinx.coroutines.runBlocking

/** The name that Shelf suggests for a backup on the day of the tests. */
const val BACKUP_NAME = "shelf-2026-12-16.shkbackup"

/**
 * Writes a backup of what the test's app holds now into the document
 * [BACKUP_NAME], past the screens, and checks it. The photos are read only
 * while Shelf is on the screen, so for that time it counts as shown.
 */
fun writeABackup(): Uri {
    val document = TestDocuments.uri(BACKUP_NAME)
    val services = testApp.test.services
    services.onScreen(true)
    val ended = try {
        runBlocking { services.backups.write(document) {} }
    } finally {
        services.onScreen(false)
    }
    check(ended is BackupStep.Written) { "The backup of the test was not written: $ended" }
    return document
}

/**
 * Writes a backup of [content] into the document [BACKUP_NAME], with the
 * backup keys of [crypto] for the app [appName]: as another phone, another
 * app, other recovery words or a newer version of Shelf would write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = ShelfServices.APP_NAME,
): Uri = TestDocuments.uri(BACKUP_NAME).also { writeBackup(crypto, appName, content, testApp.test.clock, it) }

/**
 * Writes a backup of another phone with the same recovery key into the
 * document [BACKUP_NAME]: Shelf holds what [write] wrote, and then nothing,
 * as if that had been on the other phone. Before Shelf shows.
 */
fun writeABackupOfAnotherPhone(write: suspend ShelfRepository.() -> Unit): Uri {
    seed(write)
    return writeABackup().also {
        sql("DELETE FROM photo", "DELETE FROM item", "DELETE FROM place")
        check(testApp.test.services.repository.files.store.folder.deleteRecursively()) { "The streams of the test stay" }
    }
}

/** Taps **Make a backup** in Settings and picks [to] in the file picker that Shelf opens, or leaves the picker with null. */
fun ComposeTestRule.makeABackup(scenario: ActivityScenario<ShelfActivity>, to: Uri? = TestDocuments.uri(BACKUP_NAME)): Intent =
    pick(scenario, BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, to)

/** Taps **Restore a backup** in Settings and picks [from] in the file picker that Shelf opens. */
fun ComposeTestRule.pickABackup(scenario: ActivityScenario<ShelfActivity>, from: Uri): Intent =
    pick(scenario, BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, from)

/** What Shelf asked the file picker for. */
private fun ComposeTestRule.pick(scenario: ActivityScenario<ShelfActivity>, @StringRes row: Int, action: String, picked: Uri?): Intent {
    tap(row)
    val asked = waitForOpened(scenario) { it.action == action }
    theOpenedScreenCloses(scenario, picked = picked)
    return asked
}
