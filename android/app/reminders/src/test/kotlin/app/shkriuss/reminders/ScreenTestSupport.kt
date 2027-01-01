package app.shkriuss.reminders

import android.app.Application
import android.net.Uri
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.reminders.ClockReading
import app.shkriuss.feature.reminders.Reminder
import app.shkriuss.feature.reminders.RemindersRepository
import app.shkriuss.feature.reminders.Schedule
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The app class of the test. */
val testApp: RemindersTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as RemindersTestApp

/** Writes what a test starts with, before the screen starts, as the user would have. */
fun seed(write: suspend RemindersRepository.() -> Unit) = runBlocking { testApp.test.services.repository.write() }

/**
 * Adds a reminder as the form would have, saved at [savedAt], local time,
 * which is UTC in the tests. A one-time reminder saved after its time is
 * past.
 */
suspend fun RemindersRepository.addSaved(title: String, schedule: Schedule, savedAt: LocalDateTime = THE_TIME): Reminder =
    checkNotNull(add(title, schedule, ClockReading(savedAt.toInstant(ZoneOffset.UTC).toEpochMilli(), ZoneOffset.UTC)))

/** The reminders that are not deleted, as the database holds them now. */
fun storedReminders(): List<Reminder> = runBlocking { testApp.test.services.repository.reminders().first().getOrThrow() }

/** The phone's "Use 24-hour format", as in the spec's examples: "09:00". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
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

/** The text field labelled [label]. It waits for it first, as [tap] does. */
fun ComposeTestRule.field(label: String): SemanticsNodeInteraction {
    val field = hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
    waitFor(field)
    return onNode(field)
}

/** Swipes the form's sheet down, as its drag handle's "Dismiss" does for TalkBack. */
fun ComposeTestRule.swipeTheSheetDown() {
    val handle = hasContentDescription(words(DesignR.string.shk_drag_handle))
    waitFor(handle)
    onNode(handle).performSemanticsAction(SemanticsActions.Dismiss)
    waitForIdle()
}

/**
 * Waits until Settings shows all of its sections. Backup and Security come
 * once the keys were read, on a thread Compose does not wait for, so a
 * screenshot waits for them: otherwise it could be taken without them.
 */
fun ComposeTestRule.waitForSettings() {
    waitForText(words(app.shkriuss.feature.reminders.R.string.reminders_version))
    waitForText(words(BackupR.string.backup_make_backup))
    // The section Sync shows once it was read, which asks the Sync app.
    waitForText(words(app.shkriuss.core.sync.R.string.appsync_switch))
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** The backup file of the tests, as Reminders suggests its name on the day of [THE_TIME]. */
const val BACKUP_NAME = "reminders-2026-11-16.shkbackup"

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
