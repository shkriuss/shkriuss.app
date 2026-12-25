package app.shkriuss.meals

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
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
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.rename
import app.shkriuss.feature.meals.BackupStep
import app.shkriuss.feature.meals.DayTime
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.MealsRepository
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.NewMeal
import app.shkriuss.feature.meals.NewPhoto
import app.shkriuss.feature.meals.PhotoAdded
import app.shkriuss.feature.meals.PhotoSource
import app.shkriuss.feature.meals.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The app class of the test. */
val testApp: MealsTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as MealsTestApp

/** The words of string [id] of the app, with [args]. */
fun words(@StringRes id: Int, vararg args: Any): String =
    ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

/** The day of [THE_TIME]: Wednesday 16 December 2026. */
val TODAY: LocalDate = THE_TIME.toLocalDate()

/** 13:05, the minute of [THE_TIME]. */
const val FIVE_PAST_ONE: Int = 13 * 60 + 5

/** Writes what a test starts with, before the screen starts, as the user would have. */
fun <T> seed(write: suspend MealsRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** Adds a meal as the form would have, and returns its `id`. */
suspend fun MealsRepository.newMeal(
    name: String,
    kind: MealKind = MealKind.LUNCH,
    day: LocalDate = TODAY,
    minute: Int = FIVE_PAST_ONE,
    note: String = "",
    photos: List<NewPhoto> = emptyList(),
): String = addMeal(NewMeal(kind, name, DayTime(day, minute), note, photos))

/**
 * A new photo made as the form makes one, from a JPEG of a plate in
 * [colour] on a table, ready to be saved with a meal. Photos are made only
 * while Meals is on the screen, so the test says it is, for the moment of
 * the make.
 */
fun newPhoto(colour: Int = Color.rgb(200, 120, 40)): NewPhoto = runBlocking {
    val services = testApp.test.services
    services.onScreen(true)
    try {
        val added = services.adds.make(TestPhoto(plate(colour))) { services.repository.shownBytes() }
        (added as? PhotoAdded.Kept ?: error("The photo of the test was not made: $added")).photo
    } finally {
        services.onScreen(false)
    }
}

/** A JPEG of 640 by 480 pixels: a plate in [colour] on a grey table, so a screenshot shows which way up it is. */
fun plate(colour: Int): ByteArray {
    val image = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
    Canvas(image).apply {
        drawColor(Color.rgb(120, 120, 120))
        drawCircle(320f, 240f, 200f, Paint().apply { color = Color.WHITE })
        drawCircle(320f, 240f, 140f, Paint().apply { color = colour })
        drawRect(0f, 0f, 640f, 40f, Paint().apply { color = Color.rgb(60, 60, 60) })
    }
    return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

/** A photo that a test gives, as the picker or the camera would. */
class TestPhoto(private val bytes: ByteArray) : PhotoSource {
    override val fromCamera: Boolean = false

    override fun isEmpty(): Boolean = bytes.isEmpty()

    override fun decoderSource(): ImageDecoder.Source = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
}

/** The stream of the photo [id] goes from the phone, as after a restore that could not move it in: "Not on this phone". */
fun removeTheStreamOf(id: String) {
    check(testApp.test.services.repository.store.stream(id).delete()) { "The stream of the test was not there" }
}

/**
 * Changes the last byte of the wrapped key of the photo [id] in the
 * database, as damage on the disk would: the key can no longer be opened,
 * so it can no longer move to the recovery key.
 */
fun damageTheKeyOf(id: String) = runBlocking {
    val database = testApp.test.database
    val key = checkNotNull(database.photos().find(id)).wrappedKey
    key[key.size - 1] = (key[key.size - 1] + 1).toByte()
    val hex = key.joinToString("") { "%02x".format(it) }
    database.useWriterConnection { it.executeSQL("UPDATE photo SET wrappedKey = x'$hex' WHERE id = '$id'") }
}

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
 */
fun refuseReadsOf(table: String) = runBlocking {
    testApp.test.database.useWriterConnection {
        it.executeSQL("ALTER TABLE $table RENAME COLUMN deletedAt TO gone")
        it.executeSQL("UPDATE $table SET id = id")
    }
}

/**
 * While a form with photos is open, the read of their keys fails from now
 * on, and that of the list of the photos does not run again: Room is not
 * told that the table went. The form reads the states of its photos
 * again, as after a stream that sync moved in.
 */
fun refuseThePhotosKeys() {
    testApp.test.database.rename("photo RENAME TO photo_away")
    testApp.test.services.reader.streamMovedIn("another photo")
}

/** Ends [refuseThePhotosKeys]. */
fun acceptThePhotosKeys() = testApp.test.database.rename("photo_away RENAME TO photo")

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** Waits up to five seconds, for the database, until something matches [matcher]. */
fun ComposeTestRule.waitFor(matcher: SemanticsMatcher, useUnmergedTree: Boolean = false) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher, useUnmergedTree).fetchSemanticsNodes().isNotEmpty() }
}

/** Waits until nothing matches [matcher] any more. */
fun ComposeTestRule.waitForGone(matcher: SemanticsMatcher) {
    waitUntil(WAIT_MILLIS) { onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
}

/**
 * Waits until the screen is still and the work of the database and of the
 * services has ended, as after the reads and the decode of every photo it
 * shows, and the screen drew what that work gave it. Not for a test that
 * holds the database or a document: that work never ends.
 */
fun ComposeTestRule.waitForTheWork() {
    val test = testApp.test
    val idle = { test.work.isIdle && test.databaseWork.isIdle }
    repeat(SETTLE_ROUNDS) {
        waitForIdle()
        if (idle()) {
            waitForIdle()
            if (idle()) return
        }
        waitUntil(WAIT_MILLIS) { idle() }
    }
    error("The work of the database and the services did not end")
}

/** Waits until something shows [text]. */
fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) = waitFor(hasText(text, substring = substring))

/** A destination of the navigation bar or rail, named [name]. */
fun destination(name: String): SemanticsMatcher = hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading()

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

/** What TalkBack reads as words that start with [start], one item that can be tapped. */
fun rowMatcher(start: String): SemanticsMatcher =
    SemanticsMatcher("TalkBack reads \"$start…\"") { node ->
        node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith(start) }
    } and hasClickAction()

/** An item that TalkBack reads as exactly [words]. */
fun readsAs(words: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(words))

/** The phone's "Use 24-hour format", as in the spec's examples: "13:05". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/**
 * Sets up the documents of the test's pickers, as files in a new folder of
 * the test app (`TestDocuments` of core/testing). Robolectric shows no
 * picker: a test hands the screen a document with [theOpenedScreenCloses].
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

/** The screen of Android that Meals opened for a result and that still waits, or null. */
fun ActivityScenario<MealsActivity>.openedForResult(): Intent? {
    var opened: Intent? = null
    onActivity { opened = shadowOf(it).peekNextStartedActivityForResult()?.intent }
    return opened
}

/** Waits until Meals has opened a screen for a result that [matches], and gives its intent. */
fun ComposeTestRule.waitForOpened(scenario: ActivityScenario<MealsActivity>, matches: (Intent) -> Boolean): Intent {
    waitUntil(WAIT_MILLIS) { scenario.openedForResult()?.let(matches) == true }
    return checkNotNull(scenario.openedForResult())
}

/**
 * The screen Meals opened for a result closes. With [answer], it gives
 * that answer: the camera took a photo, or the picker gave its documents.
 * With null, the user left it.
 */
fun ComposeTestRule.theOpenedScreenCloses(scenario: ActivityScenario<MealsActivity>, answer: Intent? = null, ok: Boolean = answer != null) {
    scenario.onActivity { activity ->
        val opened = shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(opened.intent, if (ok) Activity.RESULT_OK else Activity.RESULT_CANCELED, answer)
    }
    waitForIdle()
}

/** The picker's answer: the documents [picked], in the order they were picked. */
fun pickedAnswer(vararg picked: Uri): Intent = Intent().apply {
    clipData = ClipData.newRawUri("", picked.first()).apply { picked.drop(1).forEach { addItem(ClipData.Item(it)) } }
}

/** A document of the test's picker named [name], holding [bytes]. */
fun document(name: String, bytes: ByteArray = ByteArray(0)): Uri {
    TestDocuments.file(name).writeBytes(bytes)
    return TestDocuments.uri(name)
}

/**
 * Waits until Settings shows all of its sections. Backup, Sync and
 * Security come once the keys and the state of sync were read, on threads
 * Compose does not wait for, so a screenshot waits for them: otherwise it
 * could be taken without them.
 */
fun ComposeTestRule.waitForSettings() {
    waitForText(words(R.string.meals_make_backup))
    // The section Sync shows once it was read, which asks the Sync app.
    waitForText(words(app.shkriuss.core.sync.R.string.appsync_switch))
    waitForText(words(R.string.meals_version))
}

/** The backup file of the tests, as Meals suggests its name on the day of [THE_TIME]. */
const val BACKUP_NAME = "meals-2026-12-16.shkbackup"

/** The answer of the file picker that picked [document]. */
fun picked(document: Uri): Intent = Intent().setData(document)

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
 * another app, other recovery words or a newer version of Meals would
 * write it.
 */
fun writeABackupOf(
    content: BackupContent,
    crypto: ShkCrypto = (ApplicationProvider.getApplicationContext<Application>() as SecurityHost).crypto,
    appName: AppName = MealsServices.APP_NAME,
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

/** What a backup of another writer holds: [records], with the data version [dataVersion]. It is only written, never restored. */
class OtherContent(override val dataVersion: Int, private val records: List<BackupRecord> = emptyList()) : BackupContent {
    override suspend fun list(into: BackupSink) = records.forEach { into.record(it) }

    override fun checker(dataVersion: Int): BackupChecker = error("Only written, never checked")

    override suspend fun restore(from: CheckedBackup) = error("Only written, never restored")
}

/** One record of the type [type], which Meals does not know, not deleted. */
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

/** How many times [waitForTheWork] lets the screen and the work answer each other. */
private const val SETTLE_ROUNDS = 10
