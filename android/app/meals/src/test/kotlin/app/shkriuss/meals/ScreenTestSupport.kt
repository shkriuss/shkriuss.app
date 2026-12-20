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
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.feature.meals.DayTime
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.MealsRepository
import app.shkriuss.feature.meals.NewMeal
import app.shkriuss.feature.meals.NewPhoto
import app.shkriuss.feature.meals.PhotoAdded
import app.shkriuss.feature.meals.PhotoSource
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

private const val WAIT_MILLIS = 5_000L

/** How many times [waitForTheWork] lets the screen and the work answer each other. */
private const val SETTLE_ROUNDS = 10
