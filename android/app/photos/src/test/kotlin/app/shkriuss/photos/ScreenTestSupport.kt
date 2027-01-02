package app.shkriuss.photos

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.core.graphics.createBitmap
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.photos.files.PickedFacts
import app.shkriuss.core.photos.files.PickedFile
import app.shkriuss.core.photos.files.PickedFileWriter
import app.shkriuss.core.photos.files.PickedFileWritten
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.photos.AlbumSaved
import app.shkriuss.feature.photos.PhotosRepository
import app.shkriuss.feature.photos.PickedPhoto
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.TakenFrom
import app.shkriuss.feature.photos.TakenTime
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.robolectric.Robolectric

/** The app class of the test. */
val testApp: PhotosTestApp
    get() = ApplicationProvider.getApplicationContext<Application>() as PhotosTestApp

/** Writes what a test starts with, or what changes while a screen shows. */
fun <T> seed(write: suspend PhotosRepository.() -> T): T = runBlocking { testApp.test.services.repository.write() }

/** The moment of [text], such as "2026-12-24T14:05", on the clock of the phone of the tests. It is what the time of a photo is stored as, too. */
fun moment(text: String): Long = LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli()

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

/** A photo of hills under a sky in the colour [sky], with the sun, so that a picture shows which part of it a square has. */
fun hills(sky: Int = Color.rgb(120, 180, 230), width: Int = 800, height: Int = 600): ByteArray {
    val picture = createBitmap(width, height).apply { eraseColor(sky) }
    val paint = Paint()
    Canvas(picture).apply {
        drawCircle(width * 0.65f, height * 0.25f, height * 0.1f, paint.apply { color = Color.rgb(255, 235, 150) })
        drawCircle(width * 0.25f, height * 1.3f, height * 0.75f, paint.apply { color = Color.rgb(70, 110, 70) })
        drawCircle(width * 0.85f, height * 1.4f, height * 0.75f, paint.apply { color = Color.rgb(45, 80, 60) })
    }
    return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}

/** Adds a photo or a video with [content], taken at [taken], such as "2026-12-24T14:05", and returns its `id`. */
fun photo(taken: String, content: ByteArray = hills(), type: String = "image/jpeg", name: String = "IMG.jpg"): String = runBlocking {
    val services = testApp.test.services
    val files = (testApp as SecurityHost).crypto.files
    // It does not need Photos on the screen.
    val writer = PickedFileWriter(services.repository.files, files, flowOf(true), Mutex(), services.work, Long.MAX_VALUE, keepFree = 0)
    val picked = object : PickedFile {
        override fun facts(stop: CancellationSignal) = PickedFacts()

        override fun open(stop: CancellationSignal) = content.inputStream()
    }
    val file = (writer.write(picked, saidSize = null, CancellationSignal()) as PickedFileWritten.Kept).file
    check(services.repository.addPhoto(file, PickedPhoto(albumId = null, name, type, TakenTime(moment(taken), TakenFrom.PHOTO)))) {
        "The photo of the test was not added"
    }
    file.id
}

/** Adds a video, of which Android gives no picture, taken at [taken]. */
fun video(taken: String): String = photo(taken, ByteArray(5_000) { 1 }, "video/mp4", "VID.mp4")

/** The `id`s of what [aFewPhotos] made. */
class FewPhotos(val today: String, val video: String, val christmas: List<String>, val old: String)

/** Makes the album [name] with the photos [ids], and returns its `id`. */
fun newAlbum(name: String, vararg ids: String): String = seed {
    (addAlbum(name) as AlbumSaved.Done).albumId.also { addToAlbum(it, ids.toList()) }
}

/** The names of the albums in the database, each with the `id`s of its photos, the latest first. */
fun storedAlbums(): Map<String, List<String>> = seed {
    albums().first().getOrThrow().associate { square -> square.name to checkNotNull(album(square.id).first().getOrThrow()).photos.map { it.id } }
}

/** Photos of today, of 24 December with a video, and of two years before. */
fun aFewPhotos(): FewPhotos = FewPhotos(
    today = photo("2026-12-26T09:12", hills(Color.rgb(250, 190, 120))),
    video = video("2026-12-24T18:40"),
    christmas = listOf(
        photo("2026-12-24T14:05"),
        photo("2026-12-24T11:30", hills(Color.rgb(200, 205, 215), width = 600, height = 800)),
        photo("2026-12-24T08:00", hills(Color.rgb(240, 150, 140))),
    ),
    old = photo("2024-07-02T15:00", hills(Color.rgb(90, 150, 240))),
)

/** Moves the photos [ids] to the trash, without a snackbar. */
fun trash(vararg ids: String) = seed { checkNotNull(moveToTrash(ids.toList())) { "Nothing of the test went to the trash" } }

/** The stream of the photo [id] goes from the phone, as after a restore that could not move it in: "Not on this phone". */
fun removeTheStreamOf(id: String) {
    check(testApp.test.services.repository.files.store.stream(id).delete()) { "The stream of the test was not there" }
}

/** The stream of the photo [id] is cut, as damage on the disk would do: "This photo is damaged". */
fun cutTheStreamOf(id: String) {
    val stream = testApp.test.services.repository.files.store.stream(id)
    stream.writeBytes(stream.readBytes().copyOf(100))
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

/** The `id`s of the shown photos in the database, the latest first. */
fun shownPhotos(): List<String> = seed { timeline().first().getOrThrow().map { it.id } }

/**
 * Waits until the screen is still and the work of the database and of the
 * services has ended, and the screen drew what that work gave it. Not for a
 * test that holds the database or a picked photo: that work never ends.
 */
fun ComposeTestRule.waitForTheWork() {
    val test = testApp.test
    val idle = { test.work.isIdle && test.databaseWork.isIdle }
    repeat(SETTLE_ROUNDS) {
        waitForIdle()
        if (idle()) {
            // A picture is decoded on a thread of its own, which [idle] does not see.
            everyThumbnailIsThere()
            // That reads the database itself. On a busy machine the end of its own reads would count as work in every round.
            waitUntil(WAIT_MILLIS) { idle() }
            waitForIdle()
            if (idle()) {
                waitForIdle()
                if (idle()) return
            }
        }
        waitUntil(WAIT_MILLIS) { idle() }
    }
    error("The work of the database and the services did not end")
}

/** Waits until each photo has its thumbnail, or is known to give none, as far as the keys may be used now. */
private fun everyThumbnailIsThere() = runBlocking {
    val services = testApp.test.services
    if (!services.fileKeysUsable.first()) return@runBlocking
    val shown = services.repository.timeline().first().getOrDefault(emptyList()).map { Triple(it.id, it.size, it.mimeType) }
    val inTrash = services.repository.trash().first().getOrDefault(emptyList()).map { Triple(it.id, it.size, it.mimeType) }
    withTimeout(WAIT_MILLIS) {
        (shown + inTrash).forEach { (id, size, type) -> services.looks.of(id, size, type).first { it.image != null || it.hasNoImage } }
    }
}

/** A dialog. */
val DIALOG: SemanticsMatcher
    get() = isDialog()

/** A bottom sheet. */
val SHEET: SemanticsMatcher
    get() = isDialog() and hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle)))

/** What matches [matcher] in the sheet in front. */
fun inTheSheet(matcher: SemanticsMatcher): SemanticsMatcher = matcher and hasAnyAncestor(SHEET)

/** The field **Name** of the open dialog. */
val NAME: SemanticsMatcher
    get() = hasSetTextAction() and hasText(words(R.string.photos_name), substring = true) and hasAnyAncestor(DIALOG)

/** Puts [name] in the field **Name**, and presses **Save**. */
fun ComposeTestRule.saveAs(name: String) {
    waitFor(NAME)
    onNode(NAME).performTextReplacement(name)
    waitForIdle()
    tap(inTheDialog(R.string.photos_save))
}

/** The title of a screen, in its top bar. */
fun title(text: String): SemanticsMatcher = hasText(text) and isHeading()

/** What TalkBack reads as "chosen" or "not chosen". */
fun isChosen(chosen: Boolean): SemanticsMatcher =
    SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, words(if (chosen) DesignR.string.shk_chosen else DesignR.string.shk_not_chosen))

/** Taps the destination with the words of string [label] in the navigation. */
fun ComposeTestRule.destination(label: Int) =
    tap(hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading())

/** Opens Licences from Settings. */
fun ComposeTestRule.openLicences() {
    destination(R.string.photos_settings)
    tap(DesignR.string.shk_licences)
    waitForText(words(DesignR.string.shk_licences_intro, "Photos"))
}

/** Opens Licences, and in it the word list, whose licence is the shortest. */
fun ComposeTestRule.openTheNoticeOfTheWordList() {
    openLicences()
    tap("BIP-39 English word list")
    waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
}

/** The phone's "Use 24-hour format", for the time of a photo: "14:05". */
fun use24HourClock() {
    Settings.System.putString(ApplicationProvider.getApplicationContext<Application>().contentResolver, Settings.System.TIME_12_24, "24")
}

/** Does [action] of the photo that TalkBack reads as [start], as TalkBack offers it. */
fun ComposeTestRule.actionOf(start: String, action: Int) {
    val chosen = actionsOf(start).single { it.label == words(action) }
    runOnUiThread { chosen.action() }
    waitForIdle()
}

/** What TalkBack offers for the photo that it reads as [start]. */
fun ComposeTestRule.actionsOf(start: String) = row(start).fetchSemanticsNode().config[SemanticsActions.CustomActions]

/** A long press on the photo that TalkBack reads as [start], as TalkBack does it. */
fun ComposeTestRule.longPress(start: String) {
    row(start).performSemanticsAction(SemanticsActions.OnLongClick)
    waitForIdle()
}

/** The button [label] of the dialog in front. */
fun inTheDialog(label: Int): SemanticsMatcher = hasText(words(label)) and hasClickAction() and hasAnyAncestor(DIALOG)

/** Opens the menu of the top bar. */
fun ComposeTestRule.openMenu() = tap(hasContentDescription(words(DesignR.string.shk_more_options)))

/** Presses **Add** and then **Add photos and videos**. */
fun ComposeTestRule.pressAdd() {
    tap(R.string.photos_add)
    tap(R.string.photos_add_photos)
}

/**
 * Presses **Add photos and videos**, with [press] by default in the
 * timeline, and answers Android's picker with [picked]. The dialog about
 * the originals was shown before.
 */
fun ComposeTestRule.addPhotos(scenario: ActivityScenario<PhotosActivity>, vararg picked: Uri, press: () -> Unit = { pressAdd() }) {
    testApp.test.services.phone.keepOriginalsShown()
    press()
    waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
    theOpenedScreenCloses(scenario, pickedAnswer(*picked))
}

/**
 * Android stops Photos in the background while [before] left it as it is,
 * and brings it back later with its saved state alone. [after] runs while
 * it shows again. Returns what Android kept.
 */
fun ComposeTestRule.stoppedByAndroid(before: (PhotosActivity) -> Unit, after: (PhotosActivity) -> Unit): Bundle {
    val state = Bundle()
    Robolectric.buildActivity(PhotosActivity::class.java).setup().use { first ->
        before(first.get())
        waitForTheWork()
        first.saveInstanceState(state)
    }
    // What is read from the state leaves it.
    val kept = state.deepCopy()
    Robolectric.buildActivity(PhotosActivity::class.java).setup(state).use { after(it.get()) }
    return kept
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

/** Wait limits are only for a fault. */
const val WAIT_MILLIS = 30_000L

/** How many times [waitForTheWork] lets the screen and the work answer each other. */
private const val SETTLE_ROUNDS = 10
