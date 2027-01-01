package app.shkriuss.shelf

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
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.photos.PhotoAdded
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestSource
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.shelf.ItemContent
import app.shkriuss.feature.shelf.NO_PLACE
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.ShelfRepository
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf

/** The app class of the test. */
val testApp: ShelfTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as ShelfTestApp

/** Writes what a test starts with, or what a sync would bring while a screen shows. */
fun <T> seed(write: suspend ShelfRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** Adds an item as the form would have, and returns its `id`. */
suspend fun ShelfRepository.newItem(
    name: String,
    placeId: String = NO_PLACE,
    spot: String = "",
    pieces: Int = 1,
    note: String = "",
    photos: List<NewFile> = emptyList(),
): String = newItemId().also { id -> check(addItem(id, ItemContent(name, placeId, spot, pieces, note), photos)) }

/** Adds the place [name] as the place dialog would have, and returns its `id`. */
suspend fun ShelfRepository.newPlace(name: String): String = checkNotNull(addPlace(name))

/** Adds the place and the item of the specification's examples: two chairs in the storage room. Returns the `id` of each. */
suspend fun ShelfRepository.newChair(photos: List<NewFile> = emptyList(), note: String = ""): Chair {
    val storageRoom = newPlace("Storage room")
    return Chair(newItem("Folding chair", storageRoom, "Box 3, top shelf", pieces = 2, note = note, photos = photos), storageRoom)
}

/** The `id`s of what [newChair] added. */
class Chair(val item: String, val storageRoom: String)

/**
 * A new photo made as the form makes one, from a JPEG of a chair in
 * [colour] on a grey wall, ready to be saved with an item. Photos are made
 * only while Shelf is on the screen, so the test says it is, for the
 * moment of the make.
 */
fun newPhoto(colour: Int = Color.rgb(200, 120, 40)): NewFile = runBlocking {
    val services = testApp.test.services
    services.onScreen(true)
    try {
        val added = services.adds.make(TestSource(chair(colour))) { 0 }
        (added as? PhotoAdded.Kept ?: error("The photo of the test was not made: $added")).photo
    } finally {
        services.onScreen(false)
    }
}

/** A JPEG of 640 by 480 pixels: a chair in [colour] on a grey wall, so that a screenshot shows which way up it is. */
fun chair(colour: Int): ByteArray {
    val image = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
    Canvas(image).apply {
        drawColor(Color.rgb(170, 170, 170))
        val wood = Paint().apply { color = colour }
        drawRect(200f, 40f, 440f, 200f, wood)
        drawRect(180f, 230f, 460f, 290f, wood)
        drawRect(190f, 290f, 230f, 460f, wood)
        drawRect(410f, 290f, 450f, 460f, wood)
    }
    return ByteArrayOutputStream().also { image.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

/** A document of the test's picker named [name], holding [bytes]. */
fun document(name: String, bytes: ByteArray = ByteArray(0)): Uri {
    TestDocuments.file(name).writeBytes(bytes)
    return TestDocuments.uri(name)
}

/** The stream of the photo [id] goes from the phone, as after a restore that could not move it in: "Not on this phone". */
fun removeTheStreamOf(id: String) {
    check(testApp.test.services.repository.files.store.stream(id).delete()) { "The stream of the test was not there" }
}

/** The last byte of the stream of the photo [id] changes, as damage on the disk would do. Its length stays right. */
fun damageTheStreamOf(id: String) {
    val stream = testApp.test.services.repository.files.store.stream(id)
    stream.writeBytes(stream.readBytes().apply { this[size - 1] = (this[size - 1] + 1).toByte() })
}

/** Changes the last byte of the wrapped key of the photo [id], as damage on the disk would: it can no longer move to the recovery key. */
fun damageTheKeyOf(id: String) {
    val key = runBlocking { checkNotNull(testApp.test.database.photos().find(id)) }.wrappedKey
    key[key.size - 1] = (key[key.size - 1] + 1).toByte()
    sql("UPDATE photo SET wrappedKey = x'${key.joinToString("") { "%02x".format(it) }}' WHERE id = '$id'")
}

/** Android cannot read the key file [name] of the test's app from now on: a folder stands in its place. */
fun keyFileCannotBeRead(name: String) {
    val file = File(ApplicationProvider.getApplicationContext<Application>().filesDir, "shk-keys/$name")
    check(file.delete() && file.mkdir()) { "The key file of the test was not there" }
}

/** Runs [statements] on the database of the test. */
fun sql(vararg statements: String) = runBlocking {
    testApp.test.database.useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

/** Every write to [table] fails from now on, as on a disk that refuses. */
fun refuseWritesTo(table: String) = sql(
    "CREATE TRIGGER no_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
    "CREATE TRIGGER no_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'refused'); END",
)

/** Ends [refuseWritesTo]. */
fun acceptWritesTo(table: String) = sql("DROP TRIGGER no_insert_$table", "DROP TRIGGER no_update_$table")

/**
 * Every read of the table [table] fails from now on, as when the database
 * cannot be read, and the screens read it again: its column `deletedAt`
 * has another name, and a write of each row tells Room the table changed.
 */
fun refuseReadsOf(table: String) = sql("ALTER TABLE $table RENAME COLUMN deletedAt TO gone", "UPDATE $table SET id = id")

/**
 * While a form with photos is open, the read of their keys fails from now
 * on, and that of the lists does not run again: Room is not told that the
 * table went. The form reads the states of its photos again, as after a
 * stream that sync moved in.
 */
fun refuseThePhotosKeys() {
    testApp.test.database.rename("photo RENAME TO photo_away")
    testApp.test.services.reader.streamMovedIn("another photo")
}

/** The name of the item [id] as the database holds it, also of a deleted one. */
fun storedName(id: String): String? = runBlocking { testApp.test.database.items().find(id) }?.name

/** What every item holds that is not deleted, the first added first. */
fun storedItems(): List<ItemContent> = runBlocking {
    testApp.test.database.items().changedSince(0, 1_000).filter { it.record.deletedAt == null }.sortedBy { it.record.createdAt }
        .map { ItemContent(it.name, it.placeId, it.spot, it.pieces, it.note) }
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

/** The text field labelled [label]. */
fun field(label: String): SemanticsMatcher = IS_EDITABLE and hasText(label, substring = true)

/** A dialog, but not the sheet of the form, which is one too for TalkBack: only the sheet has a drag handle. */
val DIALOG: SemanticsMatcher
    get() = isDialog() and !hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))

/** The field **Name** of the open place dialog, not that of the form behind it. */
val PLACE_NAME: SemanticsMatcher
    get() = field(words(R.string.shelf_name)) and hasAnyAncestor(DIALOG)

/** The name of an open place, or of a destination, in its top bar. */
fun title(text: String): SemanticsMatcher = hasText(text) and isHeading()

/** Puts [text] in the field with the words of string [label]. */
fun ComposeTestRule.type(label: Int, text: String) {
    waitFor(field(words(label)))
    onNode(field(words(label))).performTextReplacement(text)
    waitForIdle()
}

/** Taps the destination with the words of string [label] in the navigation. */
fun ComposeTestRule.destination(label: Int) =
    tap(hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading())

/** The phone's "Use 24-hour format", for the time of a backup: "12:00". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/**
 * Opens Settings, and waits until it shows all of its sections. Backup and
 * Security come once the keys were read, on a thread Compose does not wait
 * for.
 */
fun ComposeTestRule.openSettings() {
    destination(R.string.shelf_settings)
    waitForTheKeys()
}

/** Waits until Settings shows Backup and Security, which come once the keys were read. */
fun ComposeTestRule.waitForTheKeys() = waitFor(rowMatcher("${words(SecurityR.string.sec_settings_app_lock)}, "))

/** Opens Licences from Settings. */
fun ComposeTestRule.openLicences() {
    openSettings()
    tap(DesignR.string.shk_licences)
    waitForText(words(DesignR.string.shk_licences_intro, "Shelf"))
}

/** Opens Licences, and in it the word list, whose licence is the shortest. */
fun ComposeTestRule.openTheNoticeOfTheWordList() {
    openLicences()
    tap("BIP-39 English word list")
    waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
}

/** Presses **Add an item**, and waits for its form. */
fun ComposeTestRule.openNewItem() {
    tap(R.string.shelf_add_item)
    waitFor(title(words(R.string.shelf_new_item)))
    waitFor(field(words(R.string.shelf_name)))
}

/** Taps the row of the item [name], and waits for its form. */
fun ComposeTestRule.openItem(name: String) {
    tap(rowMatcher(name))
    waitFor(title(words(R.string.shelf_edit_item)))
    waitFor(field(words(R.string.shelf_name)))
}

/** Opens Places, taps the row of the place [name], and waits for its page. */
fun ComposeTestRule.openPlace(name: String) {
    destination(R.string.shelf_places)
    tap(rowMatcher("$name, "))
    waitFor(title(name))
}

/** Taps the row **Place** of the form, and waits for the dialog. */
fun ComposeTestRule.openTheChooser() {
    tap(rowMatcher("${words(R.string.shelf_place)}, "))
    waitFor(inTheChooser(words(R.string.shelf_no_place)))
}

/** The choice [name] of the dialog "Place" of the form. */
fun inTheChooser(name: String): SemanticsMatcher =
    hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and hasAnyAncestor(DIALOG)

/** The button [label] of the dialog in front, not that of the form behind it. */
fun inTheDialog(label: Int): SemanticsMatcher = hasText(words(label)) and hasClickAction() and hasAnyAncestor(DIALOG)

/** Opens the menu of the top bar in front. */
fun ComposeTestRule.openMenu() = tap(hasContentDescription(words(DesignR.string.shk_more_options)))

/** Opens the photo [number] of the [count] of the open form in the photo view. */
fun ComposeTestRule.openPhoto(number: Int, count: Int) {
    val name = words(R.string.shelf_photo_of, "$number", "$count")
    tap(readsAs(name))
    waitFor(title(name))
}

/** Swipes the form's sheet down, as its drag handle's "Dismiss" does for TalkBack. */
fun ComposeTestRule.swipeTheSheetDown() {
    val handle = hasContentDescription(words(DesignR.string.shk_drag_handle))
    waitFor(handle)
    onNode(handle).performSemanticsAction(SemanticsActions.Dismiss)
    waitForIdle()
}

/**
 * Android stops Shelf in the background while [before] left it as it is,
 * and brings it back later with its saved state alone, which this returns.
 * [after] runs while it shows again.
 */
fun ComposeTestRule.stoppedByAndroid(before: (ShelfActivity) -> Unit, after: () -> Unit): Bundle {
    val state = Bundle()
    Robolectric.buildActivity(ShelfActivity::class.java).setup().use { first ->
        before(first.get())
        waitForTheWork()
        first.saveInstanceState(state)
    }
    Robolectric.buildActivity(ShelfActivity::class.java).setup(state).use { after() }
    return state
}

/** [stoppedByAndroid] while the form of a new item, Folding chair, holds a new photo. */
fun ComposeTestRule.stoppedWithANewPhotoInTheForm(after: () -> Unit) {
    pickerDocuments()
    stoppedByAndroid(
        before = { activity ->
            openNewItem()
            type(R.string.shelf_name, "Folding chair")
            tap(R.string.shelf_choose_photos)
            val opened = shadowOf(activity).nextStartedActivityForResult
            shadowOf(activity).receiveResult(opened.intent, Activity.RESULT_OK, pickedAnswer(document("chair.jpg", chair(Color.RED))))
            waitFor(readsAs(words(R.string.shelf_photo_of, "1", "1")))
            onNode(hasText(words(R.string.shelf_photos_lost))).assertDoesNotExist()
        },
        after = after,
    )
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"

private const val WAIT_MILLIS = 5_000L

/** How many times [waitForTheWork] lets the screen and the work answer each other. */
private const val SETTLE_ROUNDS = 10
