package app.shkriuss.tasks

import android.app.Application
import android.net.Uri
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.tasks.Due
import app.shkriuss.feature.tasks.INBOX
import app.shkriuss.feature.tasks.NewTask
import app.shkriuss.feature.tasks.Task
import app.shkriuss.feature.tasks.TaskBook
import app.shkriuss.feature.tasks.TaskLimits
import app.shkriuss.feature.tasks.TaskList
import app.shkriuss.feature.tasks.TasksRepository
import app.shkriuss.feature.tasks.TasksServices
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The app class of the test. */
val testApp: TasksTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as TasksTestApp

/** Writes what a test starts with, before the screen starts, as the user would have. */
fun <T> seed(write: suspend TasksRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/**
 * Writes as many tasks as Tasks keeps, before the screen starts. No
 * reminder listens meanwhile: after each new task the app's own
 * repository looks for reminders in every task there is, and 5,000 times
 * that takes about half a minute.
 */
fun seedTheMostTasks() = runBlocking {
    val test = testApp.test
    val book = TaskBook.of(ApplicationProvider.getApplicationContext<Application>())
    val repository = TasksRepository(test.database, test.clock, test.ids, test.services.time, book)
    repeat(TaskLimits.MOST_TASKS) { repository.addTask("Task ${it + 1}") }
}

/** Adds a task as the form would have, at the test's clock. */
suspend fun TasksRepository.addTask(title: String, due: Due? = null, listId: String = INBOX): Task =
    checkNotNull(addTask(NewTask(title, listId, due)))

/** Adds a list as New list would have. */
suspend fun TasksRepository.addAList(name: String): TaskList = checkNotNull(addList(name))

/** The tasks that are not deleted, as the database holds them now. */
fun storedTasks(): List<Task> = runBlocking { testApp.test.services.repository.tasks().first().getOrThrow() }

/** The lists that are not deleted, as the database holds them now. */
fun storedLists(): List<TaskList> = runBlocking { testApp.test.services.repository.lists().first().getOrThrow() }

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

/**
 * The row of the task or list [name], as TalkBack reads it: the one item
 * that holds [name] and offers a tap, not a text field, and not a tick
 * box, which TalkBack skips. It waits for it first, as [tap] does.
 */
fun ComposeTestRule.row(name: String): SemanticsNodeInteraction {
    waitFor(rowMatcher(name))
    return onNode(rowMatcher(name))
}

/** What [row] finds. */
fun rowMatcher(name: String): SemanticsMatcher =
    hasText(name) and hasClickAction() and
        !SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) and
        !SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)

/** Ticks the task [title], or clears its tick, as TalkBack does: by the row's action, "Mark as done" or "Mark as not done". */
fun ComposeTestRule.tick(title: String, @StringRes action: Int) {
    waitFor(hasText(title) and hasClickAction())
    val node = row(title).fetchSemanticsNode()
    val label = words(action)
    val actions = node.config[SemanticsActions.CustomActions]
    check(actions.any { it.label == label }) { "$title offers ${actions.map { it.label }}, not $label" }
    runOnUiThread { actions.single { it.label == label }.action() }
    waitForIdle()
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
    waitForText(words(app.shkriuss.feature.tasks.R.string.tasks_version))
    waitForText(words(BackupR.string.backup_make_backup))
    // The section Sync shows once it was read, which asks the Sync app.
    waitForText(words(app.shkriuss.core.sync.R.string.appsync_switch))
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** The backup file of the tests, as Tasks suggests its name on the day of [THE_TIME]. */
const val BACKUP_NAME = "tasks-2026-11-16.shkbackup"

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
 * another app, other recovery words or a newer version of Tasks would
 * write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = TasksServices.APP_NAME,
    name: String = BACKUP_NAME,
): Uri {
    val document = TestDocuments.uri(name)
    writeBackup(crypto, appName, content, testApp.test.clock, document)
    return document
}
