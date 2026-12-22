package app.shkriuss.budget

import android.app.Activity
import android.app.Application
import android.content.Intent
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
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.budget.BackupStep
import app.shkriuss.feature.budget.BudgetBackupContent
import app.shkriuss.feature.budget.BudgetRepository
import app.shkriuss.feature.budget.BudgetServices
import app.shkriuss.feature.budget.Category
import app.shkriuss.feature.budget.Entry
import app.shkriuss.feature.budget.Kind
import app.shkriuss.feature.budget.Money
import app.shkriuss.feature.budget.MonthLimit
import app.shkriuss.feature.budget.Months
import app.shkriuss.feature.budget.NO_CATEGORY
import app.shkriuss.feature.budget.NewEntry
import app.shkriuss.feature.budget.R
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.SecureDelete
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The app class of the test. */
val testApp: BudgetTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as BudgetTestApp

/** The words of string [id] of the app, with [args]. */
fun words(@StringRes id: Int, vararg args: Any): String =
    ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

/** Writes what a test starts with, before the screen starts, as the user would have. */
fun <T> seed(write: suspend BudgetRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** The day of [THE_TIME]: Wednesday 16 December 2026. */
val TODAY: LocalDate = THE_TIME.toLocalDate()

/** December 2026, the month of [THE_TIME]. */
val DECEMBER: Int = Months.of(TODAY)

/** Adds a category as the category dialog would have. */
suspend fun BudgetRepository.newCategory(name: String, kind: Kind = Kind.SPENDING): Category = checkNotNull(addCategory(name, kind))

/** Adds an entry as the form would have: [minor] units of [currency], in [category] or No category. */
suspend fun BudgetRepository.newEntry(
    minor: Long,
    category: Category? = null,
    note: String = "",
    day: LocalDate = TODAY,
    kind: Kind = category?.kind ?: Kind.SPENDING,
    currency: String = "GEL",
): Entry = checkNotNull(addEntry(NewEntry(kind, Money(minor, currency), category?.id ?: NO_CATEGORY, day, note)))

/** The entries of the month of [day] that are not deleted, as the database holds them now. */
fun storedEntries(day: LocalDate = TODAY): List<Entry> = runBlocking {
    testApp.test.services.repository.month(Months.of(day)).first().getOrThrow().entries
}

/** The categories that are not deleted, as the database holds them now. */
fun storedCategories(): List<Category> = runBlocking {
    testApp.test.services.repository.month(DECEMBER).first().getOrThrow().categories
}

/** The limits that are not deleted, as the database holds them now. */
fun storedLimits(): List<MonthLimit> = runBlocking {
    testApp.test.services.repository.month(DECEMBER).first().getOrThrow().limits
}

/** The settings currency, as the database holds it now. */
fun storedCurrency(): String = runBlocking { testApp.test.services.repository.currency().first().getOrThrow() }

/** Every write to the table [table] fails from now on, as on a disk that refuses. */
fun refuseWritesTo(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("CREATE TRIGGER refuse_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
        it.executeSQL("CREATE TRIGGER refuse_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END")
    }
}

/**
 * Every read of the table [table] fails from now on, as when the database
 * cannot be read, and the screens read it again: its column `deletedAt`
 * has another name, and a write of each row tells Room the table changed.
 * The table needs a row.
 */
fun refuseReadsOf(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("ALTER TABLE $table RENAME COLUMN deletedAt TO gone")
        it.executeSQL("UPDATE $table SET id = id")
    }
}

/**
 * Fills the table of entries with 100,000 entries of 1.00 GEL that are not
 * deleted, the most Budget keeps, in one statement: adding them one by
 * one would take minutes. They are dated 1 December 2025, so this month's
 * screens stay as they were. They take the next 100,000 change numbers,
 * so a later write gets one of its own.
 */
fun keep100000Entries() = runBlocking {
    val day = LocalDate.of(2025, 12, 1).toEpochDay()
    testApp.test.database.useWriterConnection {
        it.executeSQL(
            "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 100000) " +
                "INSERT INTO entry (changeNumber, kind, amountMinor, currency, categoryId, day, note, id, createdAt, updatedAt, deletedAt) " +
                "SELECT (SELECT IFNULL(MAX(lastNumber), 0) FROM change_counter) + x, 0, 100, 'GEL', '', $day, '', " +
                "printf('00000000-0000-4000-8000-%012x', x + 1000), 1, 1, NULL FROM n",
        )
        it.executeSQL(
            "INSERT INTO change_counter (id, lastNumber) VALUES (1, 100000) ON CONFLICT (id) DO UPDATE SET lastNumber = lastNumber + 100000",
        )
    }
}

/** Waits up to five seconds, for the database, until something matches [matcher]. */
fun ComposeTestRule.waitFor(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher, useUnmergedTree).fetchSemanticsNodes().isNotEmpty() }
}

/** Waits until nothing matches [matcher] any more. */
fun ComposeTestRule.waitForGone(matcher: SemanticsMatcher) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
}

/** Waits until something shows [text]. */
fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) = waitFor(hasText(text, substring = substring))

/** A field whose error, which TalkBack announces, is [text]. */
fun hasError(text: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Error, text)

/** What can be typed in: a text field. */
val IS_EDITABLE: SemanticsMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)

/** The text field labelled [label]. */
fun field(label: String): SemanticsMatcher = IS_EDITABLE and hasText(label, substring = true)

/**
 * Taps the one thing that can be tapped and shows [text], or is labelled
 * [text] for TalkBack, as an icon button is, as TalkBack does: also below
 * the edge of the window, and without a ripple. It waits for it first.
 */
fun ComposeTestRule.tap(text: String, substring: Boolean = false) =
    tap(hasText(text, substring = substring) or hasContentDescription(text, substring = substring))

/** Taps the one thing that can be tapped with the words of string [id]. */
fun ComposeTestRule.tap(@StringRes id: Int) = tap(words(id))

/** Taps the one thing that can be tapped and matches [matcher], once it shows. */
fun ComposeTestRule.tap(matcher: SemanticsMatcher) {
    val target = matcher and hasClickAction() and !IS_EDITABLE
    waitFor(target)
    onNode(target).tapAsTalkBack()
    waitForIdle()
}

/** A tap as TalkBack makes it. */
fun SemanticsNodeInteraction.tapAsTalkBack(): SemanticsNodeInteraction = performSemanticsAction(SemanticsActions.OnClick)

/**
 * The item that TalkBack reads as words that start with [start], one item
 * that can be tapped. It waits for it first.
 */
fun ComposeTestRule.row(start: String): SemanticsNodeInteraction {
    waitFor(rowMatcher(start))
    return onNode(rowMatcher(start))
}

/** What [row] finds. */
fun rowMatcher(start: String): SemanticsMatcher =
    SemanticsMatcher("TalkBack reads \"$start…\"") { node ->
        node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith(start) }
    } and hasClickAction()

/**
 * Taps the row of the category [name] on Month and waits for its pane. A
 * tapped category opens only once the database has answered for the tap,
 * a moment after the tap.
 */
fun ComposeTestRule.openCategory(name: String) {
    tap(rowMatcher("$name, "))
    waitFor(hasText(name) and isHeading())
}

/** An item that TalkBack reads as exactly [words]. */
fun readsAs(words: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(words))

/** The phone's "Use 24-hour format", as in the spec's examples: "09:30". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/**
 * Waits until Settings shows all of its sections. Backup, Sync and
 * Security come once the keys and the state of sync were read, on threads
 * Compose does not wait for, so a screenshot waits for them: otherwise it
 * could be taken without them.
 */
fun ComposeTestRule.waitForSettings() {
    waitFor(rowMatcher("${words(R.string.budget_currency)}, "))
    waitForText(words(R.string.budget_make_backup))
    // The section Sync shows once it was read, which asks the Sync app.
    waitForText(words(app.shkriuss.core.sync.R.string.appsync_switch))
    waitForText(words(R.string.budget_version))
}

/** The backup file of the tests, as Budget suggests its name on the day of [THE_TIME]. */
const val BACKUP_NAME = "budget-2026-12-16.shkbackup"

/**
 * Sets up the documents of the test's file picker, as files in a new
 * folder of the test app (`TestDocuments` of core/testing). Robolectric
 * shows no picker: a test hands the screen a document with
 * [theOpenedScreenCloses].
 */
fun pickerDocuments() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    TestDocuments.folder = File(app.cacheDir, "picker-documents").apply {
        deleteRecursively()
        mkdirs()
    }
    TestDocuments.onOpen = {}
    Robolectric.setupContentProvider(TestDocuments::class.java, TestDocuments.AUTHORITY)
}

/** The screen of Android or of core/security that Budget opened for a result and that still waits, or null. */
fun ActivityScenario<BudgetActivity>.openedForResult(): Intent? {
    var opened: Intent? = null
    onActivity { opened = shadowOf(it).peekNextStartedActivityForResult()?.intent }
    return opened
}

/** Waits until Budget has opened a screen for a result that [matches], and gives its intent. */
fun ComposeTestRule.waitForOpened(scenario: ActivityScenario<BudgetActivity>, matches: (Intent) -> Boolean): Intent {
    waitUntil(WAIT_MILLIS) { scenario.openedForResult()?.let(matches) == true }
    return checkNotNull(scenario.openedForResult())
}

/**
 * The screen Budget opened for a result closes. With [picked], it is
 * Android's file picker and the user picked that document. With null, the
 * user left it, or it is a screen of core/security, which sets no result.
 */
fun ComposeTestRule.theOpenedScreenCloses(scenario: ActivityScenario<BudgetActivity>, picked: Uri? = null) {
    scenario.onActivity { activity ->
        val opened = shadowOf(activity).nextStartedActivityForResult
        val result = if (picked != null) Activity.RESULT_OK else Activity.RESULT_CANCELED
        shadowOf(activity).receiveResult(opened.intent, result, picked?.let { Intent().setData(it) })
    }
    waitForIdle()
}

/** The app of the test gets its keys from a new recovery key, as the create flow of core/security stores them. */
fun giveTheAppARecoveryKey() {
    val crypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto
    crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())
}

/** Writes a backup of what the test's app holds now into the document [name], past the screens, and checks it. */
fun writeABackup(name: String = BACKUP_NAME): Uri {
    val document = TestDocuments.uri(name)
    val ended = runBlocking { testApp.test.services.backups.write(document) {} }
    check(ended is BackupStep.Written) { "The backup of the test was not written: $ended" }
    return document
}

/**
 * Writes a backup of [content] into the document [name], past the
 * screens, with the backup keys of [crypto] for the app [appName]: as
 * another phone, another app, other recovery words or a newer version of
 * Budget would write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = BudgetServices.APP_NAME,
    name: String = BACKUP_NAME,
): Uri {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val document = TestDocuments.uri(name)
    val staging = File(app.cacheDir, "staging-of-another-writer").apply { mkdirs() }
    val written = runBlocking {
        Backups(app.contentResolver, crypto.backups, appName, content, staging, testApp.test.clock, Dispatchers.Unconfined).export(document)
    }
    check(written is ExportResult.Written) { "The backup of the test was not written: $written" }
    return document
}

/**
 * Writes a backup of another phone with the same recovery key into the
 * document [BACKUP_NAME]: a database of its own, on the test's clock,
 * that [write] fills as the screens would.
 */
fun writeABackupOfAnotherPhone(write: suspend BudgetRepository.() -> Unit): Uri {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val other = inMemoryTestDatabaseBuilder<BudgetDatabase>(app).addCallback(SecureDelete).build()
    try {
        val clock = testApp.test.clock
        runBlocking { BudgetRepository(other, clock, IdSource.RandomUuid, checkpoint = { true }, defaultCurrency = { "GEL" }).write() }
        return writeABackupOf(BudgetBackupContent(other, clock, IdSource.RandomUuid))
    } finally {
        other.close()
    }
}

/** What a backup of another writer holds: [records], with the data version [dataVersion]. It is only written, never restored. */
class OtherContent(override val dataVersion: Int, private val records: List<BackupRecord> = emptyList()) : BackupContent {
    override suspend fun list(into: BackupSink) = records.forEach { into.record(it) }

    override fun checker(dataVersion: Int): BackupChecker = error("Only written, never checked")

    override suspend fun restore(from: CheckedBackup) = error("Only written, never restored")
}

/** One record of the type [type], which Budget does not know, not deleted. */
fun otherRecord(type: String): BackupRecord =
    BackupRecord(type, RecordFields("00000000-0000-4000-8000-000000abc001", 1_000, 2_000, null), ByteArray(4))

/**
 * The keys of a second app named [appName], with its keyset files in a
 * folder of its own, from recovery words that are not those of the test's
 * app. The words are fixed, so the short name of their key is the same in
 * every run, and a screenshot that shows it stays the same.
 */
fun keysOfOtherWords(appName: AppName): ShkCrypto {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val folder = File(app.cacheDir, "keys-of-other-words-$appName").apply { deleteRecursively() }
    val other = SoftwareKeysApp(folder, appName)
    other.crypto.setup.storeDerivedKeys((RecoveryWords.parse(OTHER_WORDS) as RecoveryWordsResult.Accepted).recoveryKey)
    return other.crypto
}

/** 24 recovery words: the BIP-39 words of 32 zero bytes. */
private val OTHER_WORDS = (List(23) { "abandon" } + "art").joinToString(" ")

private const val WAIT_MILLIS = 5_000L
