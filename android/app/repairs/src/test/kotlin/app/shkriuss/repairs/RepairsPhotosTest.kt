package app.shkriuss.repairs

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.R
import java.io.FileNotFoundException
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The photos of an entry on the screens (docs/apps/repairs/spec.md,
 * "Photos"): the camera, the photo picker, the squares of the form, the
 * photo view and **Save a copy**, with the real activity, real JPEGs and
 * the app lock off. How the queue of a form decides has its own tests in
 * core/photos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsPhotosTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<RepairsActivity>
    private val mayRead = CountDownLatch(1)

    @Before
    fun theDocumentsOfThePicker() {
        pickerDocuments()
        allowNotifications()
    }

    @After
    fun closeTheScreen() {
        letThePhotosBeRead()
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    private fun resolver() = ApplicationProvider.getApplicationContext<Application>().contentResolver

    /** Starts Repairs, opens its thing Car, and waits for its entries. */
    private fun startInCar() {
        scenario = ActivityScenario.launch(RepairsActivity::class.java)
        compose.waitForText("Car")
        compose.openThing("Car")
    }

    /** Opens the form of a new entry of Car. */
    private fun startInANewEntry() {
        seed { newThing("Car") }
        startInCar()
        compose.openNewEntry()
    }

    /** Answers the open photo picker with [documents]. */
    private fun pick(vararg documents: Uri) {
        compose.tap(R.string.repairs_choose_photos)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_PICK_IMAGES }
        compose.theOpenedScreenCloses(scenario, pickedAnswer(*documents))
    }

    /** Each photo picked from now on waits to be read, as from a slow cloud app, until [letThePhotosBeRead]. */
    private fun holdThePhotos() {
        TestDocuments.onOpen = { mode -> if (mode == "r") check(mayRead.await(WAIT_MILLIS, TimeUnit.MILLISECONDS)) }
    }

    private fun letThePhotosBeRead() = mayRead.countDown()

    // The camera and the picker.

    @Test
    fun takeAPhotoStartsAndroidsCameraIntoTheCaptureFileAndItsPhotoJoinsTheForm() {
        startInANewEntry()
        compose.tap(R.string.repairs_take_photo)

        val camera = compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        val capture = testApp.repairs.camera.captures.single().uri
        @Suppress("DEPRECATION")
        assertEquals(capture, camera.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT))
        assertTrue(camera.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        // The camera app writes the photo through the camera provider, while Repairs waits for it.
        checkNotNull(resolver().openOutputStream(capture, "w")).use { it.write(plate(Color.RED)) }
        compose.theOpenedScreenCloses(scenario, answer = null, ok = true)

        compose.waitFor(photoOf(1, 1))
        assertThrows("The camera returned: the provider opens the file no more", FileNotFoundException::class.java) {
            resolver().openOutputStream(capture, "w")
        }
        assertEquals("nothing of the camera stays", emptyList<String>(), testApp.repairs.camera.folder.list().orEmpty().toList())
    }

    /** Android answers for a camera app that crashed as for one that was left: "cancelled". */
    @Test
    fun aCameraThatCrashedAfterItWroteThePhotoLosesNothingAndOneThatGaveNoPhotoSaysSo() {
        startInANewEntry()
        compose.tap(R.string.repairs_take_photo)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        val capture = testApp.repairs.camera.captures.single().uri
        checkNotNull(resolver().openOutputStream(capture, "w")).use { it.write(plate(Color.RED)) }
        compose.theOpenedScreenCloses(scenario, answer = null, ok = false)
        compose.waitFor(photoOf(1, 1))

        compose.tap(R.string.repairs_take_photo)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        compose.theOpenedScreenCloses(scenario, answer = null, ok = true)

        compose.waitForText(words(R.string.repairs_camera_gave_no_photo))
        compose.onNode(photoOf(1, 1)).assertExists()
    }

    @Test
    fun choosePhotosAsksForTheFreePlacesAndThePhotosAreStoredInTheOrderPicked() {
        startInANewEntry()
        compose.type(R.string.repairs_what_was_done, "New tyres")
        compose.tap(R.string.repairs_choose_photos)
        val picker = compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_PICK_IMAGES }
        assertEquals(8, picker.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        val documents = listOf(Color.RED, Color.BLUE, Color.GREEN).mapIndexed { index, colour -> document("$index.jpg", plate(colour)) }
        compose.theOpenedScreenCloses(scenario, pickedAnswer(*documents.toTypedArray()))
        compose.waitFor(photoOf(3, 3))
        compose.onNode(photoOf(1, 3)).assert(opens)

        compose.tap(hasContentDescription(words(R.string.repairs_remove_photo, "1")))
        compose.waitFor(photoOf(2, 2))
        compose.waitForGone(photoOf(3, 3))
        compose.tap(R.string.repairs_save)

        compose.waitFor(rowMatcher("New tyres, "))
        compose.onNode(rowMatcher("New tyres, ")).assert(hasContentDescription("2 photos", substring = true))
        val entry = runBlocking { testApp.repairs.database.entries().shownOf(storedThings().single().id) }.single()
        val stored = seed { checkNotNull(findEntry(entry.id)) }.photos
        assertEquals("a stream for each photo, and none for the one removed", stored.map { it.id }.toSet(), streams())
    }

    /** What the words "An entry holds at most 8 photos." stand for: the first of the picked ones fill the places. */
    @Test
    fun aFullEntryTakesNoMorePhotosAndSaysHowManyWereNotAdded() {
        seed { newEntry(newThing("Car"), photos = List(7) { newPhoto() }) }
        startInCar()
        compose.openEntry("Oil change")
        compose.waitFor(photoOf(7, 7))

        // Android's picker keeps to the one free place. An older one may not.
        pick(document("a.jpg", plate(Color.RED)), document("b.jpg", plate(Color.BLUE)), document("c.jpg", plate(Color.GREEN)))

        compose.waitFor(photoOf(8, 8))
        compose.waitForText("An entry holds at most 8 photos. 2 photos were not added.")
        // No place is free, so the two buttons go.
        compose.waitForGone(hasText(words(R.string.repairs_take_photo)))
        compose.waitForGone(hasText(words(R.string.repairs_choose_photos)))
    }

    @Test
    fun whatIsNoPhotoSaysSoAndTheFormKeepsTheRest() {
        startInANewEntry()
        pick(document("a.jpg", plate(Color.RED)), document("text.txt", "no photo at all".toByteArray()))

        compose.waitForText(words(R.string.repairs_cannot_decode))
        compose.waitFor(photoOf(1, 1))
    }

    // While a photo is on its way.

    /** A photo that is being made is work of the user already: Back asks, Save and Log it wait. */
    @Test
    fun whileAPhotoIsBeingMadeSaveAndLogItWaitAndASwipeDownAsksFirst() {
        seed { newEntry(newThing("Car"), next = NextOne(LocalDate.of(2026, 12, 12), 540)) }
        startInCar()
        compose.openEntry("Oil change")
        compose.waitFor(hasText(words(R.string.repairs_log_it)))
        holdThePhotos()
        pick(document("a.jpg", plate(Color.RED)))

        compose.waitForText(words(R.string.repairs_adding_photo))
        compose.onNode(hasText(words(R.string.repairs_save))).assertIsNotEnabled()
        compose.waitForGone(hasText(words(R.string.repairs_log_it)))
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.repairs_discard_question))
        compose.tap(R.string.repairs_keep_editing)
        letThePhotosBeRead()

        compose.waitFor(photoOf(1, 1))
        compose.waitForGone(hasText(words(R.string.repairs_adding_photo)))
        compose.onNode(hasText(words(R.string.repairs_save))).assertIsEnabled()
    }

    /** A photo whose form was closed before it was made is nobody's: no stream of it stays. */
    @Test
    fun discardingTheFormWhileAPhotoIsBeingMadeLeavesNothingOfIt() {
        startInANewEntry()
        holdThePhotos()
        pick(document("a.jpg", plate(Color.RED)))
        compose.waitForText(words(R.string.repairs_adding_photo))
        compose.swipeTheSheetDown()
        compose.tap(R.string.repairs_discard)
        compose.waitForGone(hasText(words(R.string.repairs_discard_question)))

        letThePhotosBeRead()

        compose.waitForTheWork()
        compose.waitUntil(WAIT_MILLIS) { streams().isEmpty() }
        assertEquals(emptyList<Any>(), entriesOf(storedThings().single().id))
    }

    @Test
    fun cancelInAFormWithANewPhotoAsksForNothingAndTheStreamGoes() {
        startInANewEntry()
        pick(document("a.jpg", plate(Color.RED)))
        compose.waitFor(photoOf(1, 1))
        assertEquals(1, streams().size)

        compose.tap(R.string.repairs_cancel)

        compose.waitForGone(heading(R.string.repairs_new_entry))
        compose.waitUntil(WAIT_MILLIS) { streams().isEmpty() }
    }

    /** Android stops Repairs in the background while the form is open, and brings it back later with its saved state alone. */
    @Test
    fun aFormThatComesBackAfterAStopSaysThatItsNewPhotosWereNotKept() {
        seed { newThing("Car") }
        compose.afterAStopWithANewPhotoInTheForm("Car") {
            compose.waitForText(words(R.string.repairs_photos_lost))
            compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change"))
            compose.onNode(photoOf(1, 1)).assertDoesNotExist()
        }
    }

    // The photo view.

    @Test
    fun aPhotoOpensInThePhotoViewWhoseSaveACopyWritesItIntoTheDocumentChosen() {
        val photos = listOf(newPhoto(), newPhoto(GREEN))
        seed { newEntry(newThing("Car"), photos = photos) }
        startInCar()
        compose.openEntry("Oil change")
        compose.tap(photoOf(2, 2))

        compose.waitFor(hasText(photoName(2, 2)) and isHeading())
        compose.waitFor(hasContentDescription(photoName(2, 2)) and hasZoomActions)
        compose.openMenu()
        compose.tap(R.string.repairs_save_copy)
        val create = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals("repair-2026-12-24-2.jpg", create.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("image/jpeg", create.type)
        compose.theOpenedScreenCloses(scenario, document("copy.jpg"))

        compose.waitForText(words(R.string.repairs_copy_saved))
        assertEquals(photos[1].size, TestDocuments.file("copy.jpg").length())
        assertArrayEquals("a JPEG", byteArrayOf(0xFF.toByte(), 0xD8.toByte()), TestDocuments.file("copy.jpg").readBytes().copyOf(2))
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitFor(heading(R.string.repairs_edit_entry))
        compose.waitFor(photoOf(2, 2))
    }

    /** What is typed, and that the form was changed, outlives a look at a photo. */
    @Test
    fun theFormKeepsWhatIsTypedWhileAPhotoIsLookedAt() {
        seed { newEntry(newThing("Car"), photos = listOf(newPhoto())) }
        startInCar()
        compose.openEntry("Oil change")
        compose.type(R.string.repairs_what_was_done, "Oil and filter")
        compose.tap(photoOf(1, 1))
        compose.waitFor(hasContentDescription(photoName(1, 1)) and hasZoomActions)
        compose.tap(hasContentDescription(words(DesignR.string.shk_back)))

        compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil and filter"))
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.repairs_discard_question))
    }

    @Test
    fun theListIsWhereItWasAfterAPhotoWasLookedAt() {
        seed {
            val car = newThing("Car")
            repeat(30) { newEntry(car, title = "Oil change $it", day = TODAY.minusDays(it.toLong()), photos = if (it == 29) listOf(newPhoto()) else emptyList()) }
        }
        startInCar()
        compose.waitFor(rowMatcher("Oil change 0, "))
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(rowMatcher("Oil change 29, "))
        compose.onNode(rowMatcher("Oil change 0, ")).assertDoesNotExist()
        compose.openEntry("Oil change 29")
        compose.tap(photoOf(1, 1))
        compose.waitFor(hasContentDescription(photoName(1, 1)) and hasZoomActions)
        compose.tap(hasContentDescription(words(DesignR.string.shk_back)))
        compose.waitFor(photoOf(1, 1))
        compose.tap(R.string.repairs_cancel)

        compose.waitForGone(heading(R.string.repairs_edit_entry))
        compose.onNode(rowMatcher("Oil change 29, ")).assertExists()
        compose.onNode(rowMatcher("Oil change 0, ")).assertDoesNotExist()
    }

    @Test
    fun aPhotoFoundDamagedSaysSoInTheFormAndThePhotoViewOffersNoSaveACopy() {
        val second = newPhoto(GREEN)
        seed { newEntry(newThing("Car"), photos = listOf(newPhoto(), second)) }
        // The stream keeps its length: only a read of the whole photo finds it.
        damageTheStreamOf(second.id)
        startInCar()
        compose.openEntry("Oil change")

        val damaged = words(R.string.repairs_photo_damaged)
        compose.waitFor(readsAs("${photoName(2, 2)}, $damaged"))
        compose.onNode(photoOf(1, 2)).assertExists()
        compose.tap(readsAs("${photoName(2, 2)}, $damaged"))

        compose.waitFor(hasText(photoName(2, 2)) and isHeading())
        compose.waitForText(damaged)
        compose.onNode(hasContentDescription(words(DesignR.string.shk_more_options))).assertDoesNotExist()
    }

    @Test
    fun aPhotoThatCannotBeReadForAMomentIsNotCalledDamagedAndTryAgainShowsIt() {
        seed { newEntry(newThing("Car"), photos = listOf(newPhoto())) }
        startInCar()
        compose.openEntry("Oil change")
        compose.waitFor(photoOf(1, 1))
        compose.waitForTheWork()
        testApp.test.photosCannotBeRead = true
        compose.tap(photoOf(1, 1))
        compose.waitForText(words(R.string.repairs_photo_not_opened))
        compose.waitForTheWork()
        compose.onNode(hasText(words(R.string.repairs_photo_damaged))).assertDoesNotExist()

        testApp.test.photosCannotBeRead = false
        compose.tap(R.string.repairs_try_again)

        compose.waitFor(hasContentDescription(photoName(1, 1)) and hasZoomActions)
    }

    // A stream that comes later.

    @Test
    fun aPhotoWhoseStreamMovesInShowsAtOnceInTheRowAndInTheForm() {
        val photo = newPhoto(ORANGE)
        seed { newEntry(newThing("Car"), photos = listOf(photo)) }
        // The record came through sync, its stream not yet.
        val stream = testApp.repairs.repository.files.store.stream(photo.id)
        val bytes = stream.readBytes()
        assertTrue(stream.delete())
        startInCar()
        val row = rowMatcher("Oil change, ")
        compose.waitFor(row)
        compose.waitForTheWork()
        assertFalse("no image while the photo is not here", draws(row, ORANGE))
        compose.openEntry("Oil change")
        compose.waitFor(readsAs("${photoName(1, 1)}, ${words(R.string.repairs_not_on_phone)}"))

        // Sync moves the stream in, as the end of its fetch does.
        stream.writeBytes(bytes)
        testApp.repairs.reader.streamMovedIn(photo.id)

        compose.waitFor(photoOf(1, 1))
        compose.onNode(hasText(words(R.string.repairs_cancel))).performScrollTo()
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(heading(R.string.repairs_edit_entry))
        compose.waitUntil(WAIT_MILLIS) { draws(row, ORANGE) }
    }

    /** The names of the streams on the disk. */
    private fun streams(): Set<String> = testApp.repairs.repository.files.store.run { folder.list().orEmpty().toSet() }

    /** A square of the form that opens its photo. */
    private val opens = SemanticsMatcher("has the action Open") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(R.string.repairs_open)
    }

    /**
     * Whether the row that [matcher] finds draws [colour], the plate of its
     * photo ([newPhoto]): the image of a row has no label, so only what it
     * draws tells. Drawn in software, since captureToImage sometimes gave a
     * row without what it draws on a canvas.
     */
    private fun draws(matcher: SemanticsMatcher, colour: Int): Boolean {
        val bounds = compose.onNode(matcher).fetchSemanticsNode().boundsInRoot
        lateinit var row: Bitmap
        scenario.onActivity { activity ->
            val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            row = Bitmap.createBitmap(bounds.width.roundToInt(), bounds.height.roundToInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(row)
            canvas.translate(-bounds.left, -bounds.top)
            content.draw(canvas)
        }
        val pixels = IntArray(row.width * row.height)
        row.getPixels(pixels, 0, row.width, 0, 0, row.width, row.height)
        return pixels.count { pixel ->
            abs(Color.red(pixel) - Color.red(colour)) <= COLOUR_TOLERANCE &&
                abs(Color.green(pixel) - Color.green(colour)) <= COLOUR_TOLERANCE &&
                abs(Color.blue(pixel) - Color.blue(colour)) <= COLOUR_TOLERANCE
        } >= PLATE_PIXELS
    }
}

/** The colours of two plates, far from every colour of the theme. */
private val ORANGE = Color.rgb(200, 120, 40)
private val GREEN = Color.rgb(40, 140, 80)

/** How far a pixel of a decoded, shrunk JPEG may be from its plate's colour, on each channel. */
private const val COLOUR_TOLERANCE = 24

/** How many pixels of a plate's colour show that a row draws its photo. */
private const val PLATE_PIXELS = 50
