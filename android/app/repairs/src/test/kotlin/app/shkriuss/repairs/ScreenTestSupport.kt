package app.shkriuss.repairs

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.Money
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.repairs.EntryContent
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.OTHER
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsRepository
import app.shkriuss.feature.repairs.Thing
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The app class of the test. */
val testApp: RepairsTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as RepairsTestApp

/** One year after [TODAY], at 09:00: "Fri, 24 Dec 2027". */
val NEXT_YEAR: NextOne = NextOne(TODAY.plusYears(1), 9 * 60)

/** Writes what a test starts with, or what a sync would bring while a screen shows. */
fun <T> seed(write: suspend RepairsRepository.() -> T): T = runBlocking { testApp.repairs.repository.write() }

/** Adds the thing [name], and gives its `id`. */
suspend fun RepairsRepository.newThing(name: String): String = checkNotNull(addThing(name))

/** Adds an entry as the form would have, and gives its `id`. */
suspend fun RepairsRepository.newEntry(
    thing: String = OTHER,
    title: String = "Oil change",
    kind: EntryKind = EntryKind.SERVICE,
    day: LocalDate = TODAY,
    cost: Money? = null,
    note: String = "",
    next: NextOne? = null,
    photos: List<NewFile> = emptyList(),
): String = newEntryId().also { check(addEntry(it, EntryContent(thing, kind, title, day, cost, note, next), photos)) }

/** Every thing that is not deleted, as the database holds it now. */
fun storedThings(): List<Thing> = seed { thingNames().first().getOrThrow() }

/** What the entry [id] holds in the database now, or null if it is deleted. */
fun stored(id: String): EntryContent? = seed { findEntry(id)?.content }

/** Every entry of [thing] that is not deleted, the latest first, as the database holds it now. */
fun entriesOf(thing: String): List<EntryContent> = runBlocking {
    testApp.repairs.database.entries().run { if (thing == OTHER) shownOfOther() else shownOf(thing) }.map { checkNotNull(stored(it.id)) }
}

/**
 * A new photo made as the form makes one, ready to be saved with an entry:
 * a plate in [colour] on a grey table, so that a screenshot shows which way
 * up it is. Photos are made only while Repairs is on the screen, so the
 * test says it is, for the moment of the make.
 */
fun newPhoto(colour: Int = Color.rgb(200, 120, 40)): NewFile = runBlocking {
    val services = testApp.repairs
    services.onScreen(true)
    try {
        val added = services.adds.make(TestSource(plate(colour))) { 0 }
        (added as? PhotoAdded.Kept ?: error("The photo of the test was not made: $added")).photo
    } finally {
        services.onScreen(false)
    }
}

/** A JPEG of 640 by 480 pixels: a plate in [colour] on a grey table. */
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

/** The stream of the photo [id]. */
fun streamOf(id: String): File = testApp.repairs.repository.files.store.stream(id)

/** The last byte of the stream of the photo [id] changes, as damage on the disk would do. */
fun damageTheStreamOf(id: String) {
    val stream = streamOf(id)
    stream.writeBytes(stream.readBytes().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() })
}

/** The last byte of the wrapped key of the photo [id] changes: the key can no longer be opened, so it cannot move to the recovery key. */
fun damageTheKeyOf(id: String) {
    val key = runBlocking { checkNotNull(testApp.repairs.database.photos().find(id)) }.wrappedKey.copyOf()
    key[key.size - 1] = (key[key.size - 1] + 1).toByte()
    sql("UPDATE photo SET wrappedKey = x'${key.joinToString("") { "%02x".format(it) }}' WHERE id = '$id'")
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** The square of photo [number] of [count] in the form, once it can be opened: "Photo 2 of 3". */
fun photoOf(number: Int, count: Int): SemanticsMatcher = readsAs(photoName(number, count))

/** How the photo [number] of [count] is called: "Photo 2 of 3". */
fun photoName(number: Int, count: Int): String = words(R.string.repairs_photo_of, "$number", "$count")

/** The photo view shows a photo that it could read: it offers **Zoom in** and **Zoom out**. */
val hasZoomActions: SemanticsMatcher = SemanticsMatcher("offers Zoom in and Zoom out") { node ->
    node.config.getOrNull(SemanticsActions.CustomActions)?.map { it.label } == listOf(words(R.string.repairs_zoom_in), words(R.string.repairs_zoom_out))
}

/**
 * Android stops Repairs in the background while the form of a new entry,
 * Oil change, holds a new photo, and brings it back later with its saved
 * state alone. [back] runs while Repairs shows again. Repairs holds one
 * thing at least.
 */
fun ComposeTestRule.afterAStopWithANewPhotoInTheForm(thing: String, back: () -> Unit) {
    val state = Bundle()
    Robolectric.buildActivity(RepairsActivity::class.java).setup().use { first ->
        waitForText(thing)
        openThing(thing)
        openNewEntry()
        type(R.string.repairs_what_was_done, "Oil change")
        tap(R.string.repairs_choose_photos)
        val opened = shadowOf(first.get()).nextStartedActivityForResult
        shadowOf(first.get()).receiveResult(opened.intent, Activity.RESULT_OK, pickedAnswer(document("plate.jpg", plate(Color.RED))))
        waitFor(photoOf(1, 1))
        waitForTheWork()
        first.saveInstanceState(state)
    }
    Robolectric.buildActivity(RepairsActivity::class.java).setup(state).use { back() }
}

/** Runs [statements] on the database of the test. */
fun sql(vararg statements: String) = runBlocking {
    testApp.repairs.database.useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

/** Every write to [table] fails from now on, as on a disk that refuses. */
fun refuseWritesTo(table: String) = sql(
    "CREATE TRIGGER no_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
    "CREATE TRIGGER no_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
)

/** Ends [refuseWritesTo]. */
fun acceptWritesTo(table: String) = sql("DROP TRIGGER no_insert_$table", "DROP TRIGGER no_update_$table")

/** A document of the test's picker named [name], holding [bytes]. */
fun document(name: String, bytes: ByteArray = ByteArray(0)): Uri {
    TestDocuments.file(name).writeBytes(bytes)
    return TestDocuments.uri(name)
}

/** The user allowed Repairs' notifications, so that no line about them shows. */
fun allowNotifications(allowed: Boolean = true) = NotifyTestDevice(ApplicationProvider.getApplicationContext()).allowNotifications(allowed)

/** The phone's "Use 24-hour format", as in the specification's examples: "09:00". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/** The text field with the words of string [label]. */
fun field(label: Int): SemanticsMatcher = IS_EDITABLE and hasText(words(label), substring = true)

/** The heading with the words of string [text]. */
fun heading(text: Int): SemanticsMatcher = hasText(words(text)) and isHeading()

/** Puts [text] in the field with the words of string [label], once it shows. */
fun ComposeTestRule.type(label: Int, text: String) {
    waitFor(field(label))
    onNode(field(label)).performTextReplacement(text)
}

/** Taps the destination with the words of string [label] in the navigation. */
fun ComposeTestRule.destination(label: Int) =
    tap(hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading())

/** Taps the row of the thing [name] in the list, and waits until it is open. */
fun ComposeTestRule.openThing(name: String) {
    tap(rowMatcher("$name, "))
    waitFor(hasText(name) and isHeading())
    waitFor(hasContentDescription(words(R.string.repairs_add_entry)) or hasText(words(R.string.repairs_add_entry)))
}

/**
 * Opens Settings, and waits until it shows all of its sections: Backup and
 * Security come once the keys were read, on a thread that Compose does not
 * wait for.
 */
fun ComposeTestRule.openSettings() {
    destination(R.string.repairs_settings)
    waitForText(words(R.string.repairs_version))
    waitForTheKeys()
}

/** Waits until Settings shows Backup and Security, which come once the keys were read. */
fun ComposeTestRule.waitForTheKeys() = waitFor(rowMatcher("${words(SecurityR.string.sec_settings_app_lock)}, "))

/** Opens Licences from Settings. */
fun ComposeTestRule.openLicences() {
    openSettings()
    tap(DesignR.string.shk_licences)
    waitForText(words(DesignR.string.shk_licences_intro, "Repairs"))
}

/** Opens the menu of the top bar in front. */
fun ComposeTestRule.openMenu() = tap(hasContentDescription(words(DesignR.string.shk_more_options)))

/** Presses **Add an entry** in the open thing, and waits for the form. */
fun ComposeTestRule.openNewEntry() {
    tap(R.string.repairs_add_entry)
    waitFor(heading(R.string.repairs_new_entry))
}

/** Taps the entry [title] of the open thing, or of Next, and waits for its form with its thing. */
fun ComposeTestRule.openEntry(title: String) {
    tap(rowMatcher("$title, "))
    waitFor(heading(R.string.repairs_edit_entry))
}

/** Swipes the form's sheet down, as its drag handle's "Dismiss" does for TalkBack. */
fun ComposeTestRule.swipeTheSheetDown() {
    val handle = hasContentDescription(words(DesignR.string.shk_drag_handle))
    waitFor(handle)
    onNode(handle).performSemanticsAction(SemanticsActions.Dismiss)
    waitForIdle()
}

/**
 * Waits until the screen is still and the work of the database and of the
 * services has ended, as after the decode of every photo it shows, and the
 * screen drew what that gave it. Not for a test that holds the database:
 * that work never ends.
 */
fun ComposeTestRule.waitForTheWork() {
    val test = testApp.test
    val isIdle = { test.work.isIdle && test.databaseWork.isIdle }
    repeat(SETTLE_ROUNDS) {
        waitForIdle()
        if (isIdle()) {
            waitForIdle()
            if (isIdle()) return
        }
        waitUntil(WAIT_MILLIS) { isIdle() }
    }
    error("The work of the database and the services did not end")
}

/** Only a fault takes this long: a phone or a computer under load can need seconds. */
const val WAIT_MILLIS: Long = 30_000L

/** How many times [waitForTheWork] lets the screen and the work answer each other. */
private const val SETTLE_ROUNDS = 10
