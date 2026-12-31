package app.shkriuss.meals

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performTextInput
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupContent
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.PhotoSource
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.meals.DayTime
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.MealsRepository
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.NewMeal
import app.shkriuss.feature.meals.R
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The app class of the test. */
val testApp: MealsTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as MealsTestApp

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
    photos: List<NewFile> = emptyList(),
): String = addMeal(NewMeal(kind, name, DayTime(day, minute), note, photos))

/**
 * A new photo made as the form makes one, from a JPEG of a plate in
 * [colour] on a table, ready to be saved with a meal. Photos are made only
 * while Meals is on the screen, so the test says it is, for the moment of
 * the make.
 */
fun newPhoto(colour: Int = Color.rgb(200, 120, 40)): NewFile = runBlocking {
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

/** The last byte of the stream of the photo [id] changes, as damage on the disk would do. */
fun damageTheStreamOf(id: String) {
    val stream = testApp.test.services.repository.store.stream(id)
    val bytes = stream.readBytes()
    bytes[bytes.size - 1] = (bytes[bytes.size - 1] + 1).toByte()
    stream.writeBytes(bytes)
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

/**
 * Opens the form on a meal whose time has not come yet, which Save
 * refuses: soup of yesterday at 20:00, with [photos], moved to today. The
 * time picker itself refuses such a time. [start] starts Meals, and waits
 * for the text it is given.
 */
fun ComposeTestRule.openAMealWithATimeThatHasNotComeYet(photos: List<NewFile> = emptyList(), start: (String) -> Unit) {
    seed { newMeal("Soup", day = TODAY.minusDays(1), minute = 20 * 60, photos = photos) }
    start(words(R.string.meals_no_meals_today))
    tap(destination(words(R.string.meals_history)))
    tap(rowMatcher("Yesterday, "))
    tap(rowMatcher("Soup, "))
    tap(rowMatcher("${words(R.string.meals_date)}, "))
    tap(hasText("Wednesday, December 16, 2026", substring = true) and isEnabled())
    tap(DesignR.string.shk_ok)
    waitFor(readsAs("${words(R.string.meals_date)}, Wed, Dec 16, 2026"))
}

/**
 * Android stops Meals in the background while the form of a new meal,
 * Khachapuri, holds a new photo, and brings it back later with its saved
 * state alone. [back] runs while Meals shows again.
 */
fun ComposeTestRule.afterAStopWithANewPhotoInTheForm(back: () -> Unit) {
    val state = Bundle()
    Robolectric.buildActivity(MealsActivity::class.java).setup().use { first ->
        tap(R.string.meals_add_meal)
        waitForText(words(R.string.meals_new_meal))
        onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri")
        tap(R.string.meals_choose_photos)
        val opened = shadowOf(first.get()).nextStartedActivityForResult
        shadowOf(first.get()).receiveResult(opened.intent, Activity.RESULT_OK, pickedAnswer(document("plate.jpg", plate(Color.RED))))
        waitFor(readsAs(words(R.string.meals_photo_of, "1", "1")))
        onNode(hasText(words(R.string.meals_photos_lost))).assertDoesNotExist()
        waitForTheWork()
        first.saveInstanceState(state)
    }
    Robolectric.buildActivity(MealsActivity::class.java).setup(state).use { back() }
}

/**
 * What Android keeps of Meals while the form of a new meal, Khachapuri, is
 * open over yesterday in History, which needs a meal of yesterday: every
 * value by its name, in one bundle. Another app can send the same along
 * when it starts Meals.
 */
fun ComposeTestRule.whatAndroidKeepsOfAnOpenDayAndForm(): Bundle {
    val state = Bundle()
    Robolectric.buildActivity(MealsActivity::class.java).setup().use { first ->
        tap(destination(words(R.string.meals_history)))
        tap(rowMatcher("Yesterday, "))
        tap(R.string.meals_add_meal)
        waitForText(words(R.string.meals_new_meal))
        onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri")
        waitForTheWork()
        first.saveInstanceState(state)
    }
    return everyValueOf(state).also { check("Khachapuri" in it.toString()) { "Android did not keep the form" } }
}

/** Every value of [state] and of the bundles in it, side by side. */
private fun everyValueOf(state: Bundle): Bundle = Bundle(state).apply {
    state.keySet().forEach { name -> state.getBundle(name)?.let { putAll(everyValueOf(it)) } }
}

/** A destination of the navigation bar or rail, named [name]. */
fun destination(name: String): SemanticsMatcher = hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading()

/** The text field labelled [label]. */
fun field(label: String): SemanticsMatcher = IS_EDITABLE and hasText(label, substring = true)

/** The phone's "Use 24-hour format", as in the spec's examples: "13:05". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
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
    waitForText(words(BackupR.string.backup_make_backup))
    // The section Sync shows once it was read, which asks the Sync app.
    waitForText(words(app.shkriuss.core.sync.R.string.appsync_switch))
    waitForText(words(R.string.meals_version))
}

/** The backup file of the tests, as Meals suggests its name on the day of [THE_TIME]. */
const val BACKUP_NAME = "meals-2026-12-16.shkbackup"

/**
 * Writes a backup of what the test's app holds now into the document
 * [name], past the screens, and checks it. The photos are read only while
 * Meals is on the screen, so for that time it counts as shown.
 */
fun writeABackup(name: String = BACKUP_NAME): Uri {
    val document = TestDocuments.uri(name)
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
    val document = TestDocuments.uri(name)
    writeBackup(crypto, appName, content, testApp.test.clock, document)
    return document
}

private const val WAIT_MILLIS = 5_000L

/** How many times [waitForTheWork] lets the screen and the work answer each other. */
private const val SETTLE_ROUNDS = 10
