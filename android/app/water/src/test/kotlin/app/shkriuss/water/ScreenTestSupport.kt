package app.shkriuss.water

import android.app.Application
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.room3.executeSQL
import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.tap as tapMatch
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.water.WaterRepository
import app.shkriuss.feature.water.WaterServices
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking

/** The app class of the test. */
val testApp: WaterTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as WaterTestApp

/** Writes what a test starts with, before the screen starts, as the user would have. */
fun seed(write: suspend WaterRepository.() -> Unit) = runBlocking { testApp.test.services.repository.write() }

/** From now on the database refuses every write to [table], as on a full disk, until [acceptWritesTo]. */
fun refuseWritesTo(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        it.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/** The database takes writes to [table] again. */
fun acceptWritesTo(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("DROP TRIGGER refuse_insert_$table")
        it.executeSQL("DROP TRIGGER refuse_update_$table")
    }
}

/**
 * Runs [block] while another write holds the database of the test: what
 * the screens ask of it meanwhile waits until [block] has ended.
 */
fun whileTheDatabaseIsHeld(block: () -> Unit) {
    val isHeld = CountDownLatch(1)
    val letGo = CountDownLatch(1)
    val holder = thread {
        runBlocking {
            testApp.test.database.useWriterConnection {
                it.immediateTransaction {
                    isHeld.countDown()
                    letGo.await()
                }
            }
        }
    }
    isHeld.await()
    try {
        block()
    } finally {
        letGo.countDown()
        holder.join()
    }
}

/** The phone's "Use 24-hour format", as in the spec's examples: "14:05". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/**
 * Taps the one thing that shows [text], as `tap` of core/testing does. In
 * Water's tests a label for TalkBack alone does not count.
 */
fun ComposeTestRule.tap(text: String, substring: Boolean = false) = tapMatch(hasText(text, substring = substring))

/** Taps the one thing that can be tapped with the words of string [id]. */
fun ComposeTestRule.tap(@StringRes id: Int) = tap(words(id))

/**
 * Waits until Settings shows all of its sections. Backup and Security come
 * once the keys were read, on a thread Compose does not wait for, so a
 * screenshot waits for them: otherwise it could be taken without them.
 */
fun ComposeTestRule.waitForSettings() {
    waitForText(words(app.shkriuss.feature.water.R.string.water_version))
    waitForText(words(app.shkriuss.core.backup.R.string.backup_make_backup))
    // The section Sync shows once it was read, which asks the Sync app.
    waitForText(words(app.shkriuss.core.sync.R.string.appsync_switch))
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** The backup file of the tests, as Water suggests its name on [THE_DAY]. */
const val BACKUP_NAME = "water-2026-11-13.shkbackup"

/** Writes a backup of what the test's app holds now into the document [name], past the screens, and checks it. */
fun writeABackup(name: String = BACKUP_NAME): Uri {
    val document = TestDocuments.uri(name)
    val ended = runBlocking {
        val backups = testApp.test.services.backups
        backups.write(document) {}
    }
    check(ended is BackupStep.Written) { "The backup of the test was not written: $ended" }
    return document
}

/**
 * Writes a backup of [content] into the document [name], past the
 * screens, with the backup keys of [crypto] for the app [appName]: as
 * another app, other recovery words or a newer version of Water would
 * write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = WaterServices.APP_NAME,
    name: String = BACKUP_NAME,
): Uri {
    val document = TestDocuments.uri(name)
    writeBackup(crypto, appName, content, testApp.test.clock, document)
    return document
}
