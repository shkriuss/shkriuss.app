package app.shkriuss.repairs

import android.app.Application
import android.content.Intent
import android.graphics.Color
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
import app.shkriuss.core.data.DatabaseWithFiles
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoAdds
import app.shkriuss.core.photos.files.FilesLook
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.repairs.RepairsBackupContent
import app.shkriuss.feature.repairs.RepairsLimits
import app.shkriuss.feature.repairs.RepairsRepository
import app.shkriuss.feature.repairs.RepairsServices
import app.shkriuss.feature.repairs.data.RepairsDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex

/** The name that Repairs suggests for a backup on [TODAY]. */
const val BACKUP_NAME: String = "repairs-2026-12-24.shkbackup"

private val app: Application
    get() = ApplicationProvider.getApplicationContext()

private val appCrypto: ShkCrypto
    get() = (app as SecurityHost).crypto

/** Writes a backup of what the test's app holds now into the document [BACKUP_NAME], past the screens, and checks it. Repairs is on the screen for it. */
fun writeABackup(): Uri {
    val document = TestDocuments.uri(BACKUP_NAME)
    val services = testApp.repairs
    services.onScreen(true)
    try {
        val ended = runBlocking { services.backups.write(document) {} }
        check(ended is BackupStep.Written && ended.leftOut == 0L) { "The backup of the test was not written: $ended" }
    } finally {
        services.onScreen(false)
    }
    return document
}

/**
 * Writes a backup of [content] into the document [BACKUP_NAME], with the
 * backup keys of [crypto] for the app [appName]: as another phone, another
 * app, other recovery words or a newer version of Repairs would write it.
 */
fun writeABackupOf(content: BackupContent, crypto: ShkCrypto = appCrypto, appName: AppName = RepairsServices.APP_NAME): Uri =
    TestDocuments.uri(BACKUP_NAME).also { writeBackup(crypto, appName, content, testApp.test.clock, it) }

/**
 * Another phone with the same recovery key: a database and photos of its
 * own, on the test's clock. No reminder follows its writes.
 */
class OtherPhone internal constructor(database: RepairsDatabase) {
    private val clock = testApp.test.clock
    private val streams = StreamStore(DatabaseWithFiles(app, "other.db", "other-photos"))

    /** Its records, to be written as the screens would. */
    val repository: RepairsRepository = RepairsRepository(database, clock, IdSource.RandomUuid, streams, NoReminders, checkpoint = { true })
    private val files = repository.files
    private val isOnScreen = flowOf(true)
    private val look = FilesLook(files, StreamReader(files, appCrypto, isOnScreen, Dispatchers.IO), isOnScreen, Dispatchers.IO)

    /** What it puts into a backup. */
    internal val content = RepairsBackupContent(database, files, clock, IdSource.RandomUuid, look, NoReminders, afterRestore = {})

    /** A photo of its own, as [newPhoto] makes one here. */
    fun photo(colour: Int = Color.rgb(200, 120, 40)): NewFile = runBlocking {
        val adds = PhotoAdds(files, appCrypto.files, isOnScreen, Mutex(), Dispatchers.IO, RepairsLimits.MOST_PHOTO_BYTES)
        val added = adds.make(TestSource(plate(colour))) { 0 }
        (added as? PhotoAdded.Kept ?: error("The photo of the other phone was not made: $added")).photo
    }
}

/** Writes a backup of [OtherPhone], filled by [write], into the document [BACKUP_NAME]. */
fun writeABackupOfAnotherPhone(write: suspend OtherPhone.() -> Unit): Uri {
    val database = inMemoryTestDatabaseBuilder<RepairsDatabase>(app).addCallback(SecureDelete).build()
    try {
        val phone = OtherPhone(database)
        runBlocking { phone.write() }
        return writeABackupOf(phone.content)
    } finally {
        database.close()
    }
}

/** Taps **Make a backup** in Settings and picks [to] in the file picker that Repairs opens, or leaves the picker with null. [whilePicking] runs while that is open. */
fun ComposeTestRule.makeABackup(
    scenario: ActivityScenario<RepairsActivity>,
    to: Uri? = TestDocuments.uri(BACKUP_NAME),
    whilePicking: () -> Unit = {},
): Intent = pick(scenario, BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT, to, whilePicking)

/** Taps **Restore a backup** in Settings and picks [from] in the file picker that Repairs opens. [whilePicking] runs while that is open. */
fun ComposeTestRule.pickABackup(scenario: ActivityScenario<RepairsActivity>, from: Uri, whilePicking: () -> Unit = {}): Intent =
    pick(scenario, BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, from, whilePicking)

/** What Repairs asked the file picker for. */
private fun ComposeTestRule.pick(
    scenario: ActivityScenario<RepairsActivity>,
    @StringRes row: Int,
    action: String,
    picked: Uri?,
    whilePicking: () -> Unit,
): Intent {
    tap(row)
    val asked = waitForOpened(scenario) { it.action == action }
    whilePicking()
    theOpenedScreenCloses(scenario, picked = picked)
    return asked
}
