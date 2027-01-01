package app.shkriuss.calendar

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
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.calendar.CalendarBackupContent
import app.shkriuss.feature.calendar.CalendarRepository
import app.shkriuss.feature.calendar.CalendarServices
import kotlinx.coroutines.runBlocking

/** The name that Calendar suggests for a backup on the day of the tests. */
const val BACKUP_NAME = "calendar-2026-11-16.shkbackup"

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
 * app, other recovery words or a newer version of Calendar would write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = CalendarServices.APP_NAME,
): Uri = TestDocuments.uri(BACKUP_NAME).also { writeBackup(crypto, appName, content, testApp.test.clock, it) }

/**
 * Writes a backup of another phone with the same recovery key into the
 * document [BACKUP_NAME]: a database of its own, on the test's clock, that
 * [write] fills as the screens would. With [ids] as those of the test's app,
 * what it adds in the same order are the same records, edited later.
 */
fun writeABackupOfAnotherPhone(ids: IdSource = IdSource.RandomUuid, write: suspend CalendarRepository.() -> Unit): Uri {
    val other = memoryDatabase(ApplicationProvider.getApplicationContext(), DatabaseGate())
    try {
        val clock = testApp.test.clock
        runBlocking { CalendarRepository(other, clock, ids, checkpoint = { true }).write() }
        return writeABackupOf(CalendarBackupContent(other, clock, IdSource.RandomUuid) { write -> write() })
    } finally {
        other.close()
    }
}

/** Taps **Make a backup** in Settings and picks [to] in the file picker that Calendar opens, or leaves the picker with null. */
fun ComposeTestRule.makeABackup(scenario: ActivityScenario<CalendarActivity>, to: Uri? = TestDocuments.uri(BACKUP_NAME)): Intent =
    pick(scenario, BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, to)

/** Taps **Restore a backup** in Settings and picks [from] in the file picker that Calendar opens. */
fun ComposeTestRule.pickABackup(scenario: ActivityScenario<CalendarActivity>, from: Uri): Intent =
    pick(scenario, BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, from)

/** What Calendar asked the file picker for. */
private fun ComposeTestRule.pick(scenario: ActivityScenario<CalendarActivity>, @StringRes row: Int, action: String, picked: Uri?): Intent {
    tap(row)
    val asked = waitForOpened(scenario) { it.action == action }
    theOpenedScreenCloses(scenario, picked = picked)
    return asked
}
