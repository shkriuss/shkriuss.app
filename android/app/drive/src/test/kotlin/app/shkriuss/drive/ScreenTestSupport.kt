package app.shkriuss.drive

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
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
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import app.shkriuss.core.photos.files.PickedFileWriter
import app.shkriuss.core.photos.files.PickedFileWritten
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.drive.DriveRepository
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.NameSaved
import app.shkriuss.feature.drive.PickedRecord
import app.shkriuss.feature.drive.R
import java.io.RandomAccessFile
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.robolectric.Robolectric

/** The app class of the test. */
val testApp: DriveTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as DriveTestApp

/** Writes what a test starts with, or what changes while a screen shows. */
fun <T> seed(write: suspend DriveRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** Noon on [day] of November 2026, as the time at which something was added or changed. */
fun november(day: Int): Long = LocalDate.of(2026, 11, day).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

/** Runs [write] while the clock of the test shows [time]. */
fun <T> at(time: Long, write: () -> T): T {
    val clock = testApp.test.clock
    val before = clock.nowMillis
    clock.nowMillis = time
    try {
        return write()
    } finally {
        clock.nowMillis = before
    }
}

/** Makes the folder [name] in the folder [place] as the dialog would, and returns its `id`. */
fun newFolder(name: String, place: String = FIRST_LEVEL): String = seed {
    val folders = testApp.test.database.folders()
    val before = folders.live().map { it.id }.toSet()
    check(addFolder(place, name) == NameSaved.DONE) { "The folder of the test was not made" }
    folders.live().single { it.id !in before }.id
}

/**
 * Adds the file [name] of [size] bytes to the folder [place], and returns
 * its `id`. Its key is a real one, and its stream has the right length, so
 * it can be opened as far as its row knows. Its content is made for an
 * empty file, or is all zeros on the disk, and can't be read.
 */
fun file(name: String, size: Long, type: String = "application/pdf", place: String = FIRST_LEVEL, modifiedAt: Long? = null): String {
    val empty = encrypted(ByteArray(0))
    RandomAccessFile(testApp.test.services.repository.files.store.stream(empty.id), "rw").use { it.setLength(StreamLength.of(size)) }
    return add(NewFile(empty.id, size, empty.wrappedKey), name, type, place, modifiedAt)
}

/** Adds the file [name] with [content], which can be read, to the folder [place], and returns its `id`. */
fun fileOf(name: String, content: ByteArray, type: String = "text/plain", place: String = FIRST_LEVEL): String =
    add(encrypted(content), name, type, place, modifiedAt = null)

private fun add(file: NewFile, name: String, type: String, place: String, modifiedAt: Long?): String = seed {
    check(addFile(file, PickedRecord(place, name, type, modifiedAt))) { "The file of the test was not added" }
    file.id
}

private val RULES = listOf("Close the windows when you leave.", "The bins go out on Tuesday.", "No loud music after ten.", "Water the herbs in the kitchen.")

/** A text with [rules] numbered lines, an empty line and a line that wraps. 60 are longer than a screen. */
fun houseRules(rules: Int = 60): ByteArray = buildString {
    append("House rules\n\nPlease leave your shoes at the door, and take the slippers that stand under the bench. ")
    append("There is a pair for everyone.\n\n")
    for (rule in 1..rules) append("$rule. ${RULES[rule % RULES.size]}\n")
}.toByteArray()

/** A new file with [content], with a key of the test app. It does not need Drive on the screen. */
private fun encrypted(content: ByteArray): NewFile = runBlocking {
    val services = testApp.test.services
    val files = (testApp as SecurityHost).crypto.files
    val writer = PickedFileWriter(services.repository.files, files, flowOf(true), Mutex(), services.work, Long.MAX_VALUE, keepFree = 0)
    val picked = object : PickedFile {
        override fun facts(stop: CancellationSignal) = PickedFacts()

        override fun open(stop: CancellationSignal) = content.inputStream()
    }
    (writer.write(picked, saidSize = null, CancellationSignal()) as PickedFileWritten.Kept).file
}

/** The `id`s of what [aFewThings] made. */
class FewThings(val trips: String, val norway: String, val ticket: String, val film: String)

/**
 * What the specification's examples speak of: the folder Trips with the
 * folder Norway, a ticket and a film in it, the empty folder Receipts, and
 * a file of each kind on the first level.
 */
fun aFewThings(): FewThings = at(november(16)) {
    val trips = newFolder("Trips")
    val norway = newFolder("Norway", trips)
    newFolder("Receipts")
    val ticket = file("ticket.jpg", 2_400_000, "image/jpeg", trips, modifiedAt = november(3))
    val film = file("Boat at night.mp4", 1_260_000_000, "video/mp4", trips)
    file("Map of the harbour.pdf", 830_000, "application/pdf", norway)
    file("Garden.jpg", 3_100_000, "image/jpeg")
    file("House rules.txt", 4_210, "text/plain")
    file("Insurance 2026.pdf", 1_204_000, "application/pdf")
    file("Interview.m4a", 18_300_000, "audio/mp4")
    file("Old letters.zip", 48_900_000, "application/zip")
    FewThings(trips, norway, ticket, film)
}

/** Moves the items [ids] to the trash, without a snackbar. */
fun trash(vararg ids: String) = seed { checkNotNull(moveToTrash(ids.toList())) { "Nothing of the test went to the trash" } }

/** The stream of the file [id] goes from the phone, as after a restore that could not move it in: "Not on this phone". */
fun removeTheStreamOf(id: String) {
    check(testApp.test.services.repository.files.store.stream(id).delete()) { "The stream of the test was not there" }
}

/** The last byte of the stream of the file [id] changes, as damage on the disk would do. Its length stays right. */
fun damageTheStreamOf(id: String) {
    val stream = testApp.test.services.repository.files.store.stream(id)
    stream.writeBytes(stream.readBytes().apply { this[size - 1] = (this[size - 1] + 1).toByte() })
}

/** Changes the last byte of the wrapped key of the file [id], as damage on the disk would: "This file can no longer be opened". */
fun damageTheKeyOf(id: String) {
    val key = runBlocking { checkNotNull(testApp.test.database.files().find(id)) }.wrappedKey
    key[key.size - 1] = (key[key.size - 1] + 1).toByte()
    sql("UPDATE file SET wrappedKey = x'${key.joinToString("") { "%02x".format(it) }}' WHERE id = '$id'")
}

/** The stream of the file [id] is cut, as damage on the disk would do: "This file is damaged". */
fun cutTheStreamOf(id: String) {
    RandomAccessFile(testApp.test.services.repository.files.store.stream(id), "rw").use { it.setLength(100) }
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

/** The names of what shows in the folder [place] in the database, in the order of the alphabet. */
fun names(place: String = FIRST_LEVEL): List<String> = seed {
    val open = checkNotNull(folder(place).first().getOrThrow()) { "The folder is not shown" }
    (open.folders.map { it.folder.name } + open.files.map { it.name }).sorted()
}

/**
 * Waits until the screen is still and the work of the database and of the
 * services has ended, and the screen drew what that work gave it. Not for a
 * test that holds the database or a document: that work never ends.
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

/** A dialog, but not the sheet of **Move**, which is one too for TalkBack: only the sheet has a drag handle. */
val DIALOG: SemanticsMatcher
    get() = isDialog() and !hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))

/** The sheet of **Move**. */
val SHEET: SemanticsMatcher
    get() = isDialog() and hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))

/** The field **Name** of the open dialog. */
val NAME: SemanticsMatcher
    get() = field(words(R.string.drive_name)) and hasAnyAncestor(DIALOG)

/** The title of a screen, in its top bar. */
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

/** Opens Licences from Settings. */
fun ComposeTestRule.openLicences() {
    destination(R.string.drive_settings)
    tap(DesignR.string.shk_licences)
    waitForText(words(DesignR.string.shk_licences_intro, "Drive"))
}

/** Opens Licences, and in it the word list, whose licence is the shortest. */
fun ComposeTestRule.openTheNoticeOfTheWordList() {
    openLicences()
    tap("BIP-39 English word list")
    waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
}

/** The phone's "Use 24-hour format", for the times in **Details**: "12:00". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/** Opens the folder [name] with a tap on its row, and waits until it shows. */
fun ComposeTestRule.openFolder(name: String) {
    tap(rowOfFolder(name))
    waitFor(title(name))
}

/** The row of the folder [name]. */
fun rowOfFolder(name: String): SemanticsMatcher = rowMatcher("$name, ${words(R.string.drive_spoken_folder)}")

/** Does [action] of the row that TalkBack reads as [start], as TalkBack offers it, and as the menu of its **More** button does. */
fun ComposeTestRule.actionOfRow(start: String, action: Int) {
    val name = words(action)
    row(start)
    waitUntil(WAIT_MILLIS) { actionsOfRow(start).any { it.label == name } }
    val chosen = actionsOfRow(start).single { it.label == name }
    runOnUiThread { chosen.action() }
    waitForIdle()
}

/** What TalkBack offers for the row that it reads as [start]. */
fun ComposeTestRule.actionsOfRow(start: String) = row(start).fetchSemanticsNode().config[SemanticsActions.CustomActions]

/** Opens the menu of the row that TalkBack reads as [start], with the button at its end. */
fun ComposeTestRule.openMenuOfRow(start: String) {
    val place = row(start).fetchSemanticsNode().boundsInRoot
    onNode(MORE_OF_A_ROW and SemanticsMatcher("is at the end of $start") { it.boundsInRoot.center.y in place.top..place.bottom }).tapAsTalkBack()
    waitForIdle()
}

/** Taps the row of the file [name], and waits until it shows. */
fun ComposeTestRule.openFile(name: String) {
    tap(rowMatcher("$name, "))
    waitFor(title(name))
}

/** Presses **Save a copy** in the menu of the row of the file [name], and answers Android's "create document" screen with [target]. */
fun ComposeTestRule.saveACopyOf(name: String, scenario: ActivityScenario<DriveActivity>, target: Uri) {
    actionOfRow("$name, ", R.string.drive_save_copy)
    waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
    theOpenedScreenCloses(scenario, target)
}

/** A long press on the row that TalkBack reads as [start], as TalkBack does it. */
fun ComposeTestRule.longPress(start: String) {
    row(start).performSemanticsAction(SemanticsActions.OnLongClick)
    waitForIdle()
}

/** The button [label] of the dialog in front. */
fun inTheDialog(label: Int): SemanticsMatcher = hasText(words(label)) and hasClickAction() and hasAnyAncestor(DIALOG)

/** What matches [matcher] in the sheet of **Move**. */
fun inTheSheet(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(SHEET)

/** The button with the menu of a row. TalkBack does not stop at it, since it offers the menu on the row. */
private val MORE_OF_A_ROW: SemanticsMatcher
    get() = hasContentDescription(words(R.string.drive_more)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)

/** Opens the menu of the top bar in front. */
fun ComposeTestRule.openMenu() = tap(hasContentDescription(words(DesignR.string.shk_more_options)) and !MORE_OF_A_ROW)

/** Presses **Add** and then [item] of its menu. */
fun ComposeTestRule.add(item: Int) {
    tap(R.string.drive_add)
    tap(item)
}

/** Presses **Add files**, and answers Android's picker with [picked]. The dialog about the originals was shown before. */
fun ComposeTestRule.addFiles(scenario: ActivityScenario<DriveActivity>, vararg picked: Uri) {
    testApp.test.services.phone.files.keepOriginalsShown()
    add(R.string.drive_add_files)
    waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    theOpenedScreenCloses(scenario, pickedAnswer(*picked))
}

/**
 * Android stops Drive in the background while [before] left it as it is,
 * and brings it back later with its saved state alone, which this returns.
 * [after] runs while it shows again.
 */
fun ComposeTestRule.stoppedByAndroid(before: (DriveActivity) -> Unit, after: (DriveActivity) -> Unit): Bundle {
    val state = Bundle()
    Robolectric.buildActivity(DriveActivity::class.java).setup().use { first ->
        before(first.get())
        waitForTheWork()
        first.saveInstanceState(state)
    }
    // What is read from the state leaves it.
    val kept = state.deepCopy()
    Robolectric.buildActivity(DriveActivity::class.java).setup(state).use { after(it.get()) }
    return kept
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
const val TABLET = "w1280dp-h800dp-xlarge-long-notround-land-xhdpi"

/** Wait limits are only for a fault. */
const val WAIT_MILLIS = 30_000L

/** How many times [waitForTheWork] lets the screen and the work answer each other. */
private const val SETTLE_ROUNDS = 10
