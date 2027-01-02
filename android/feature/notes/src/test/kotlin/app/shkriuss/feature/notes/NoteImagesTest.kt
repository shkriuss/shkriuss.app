package app.shkriuss.feature.notes

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.app.Activity
import android.content.ClipData
import app.shkriuss.core.photos.PictureTries
import app.shkriuss.core.testing.blackPng
import app.shkriuss.core.testing.endsTheApp
import app.shkriuss.core.testing.testPreferences
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The images of files, decoded in memory from their encrypted streams
 * (docs/apps/notes/spec.md, "Showing an image, and saving a copy", point
 * 1), and the intents of the two screens of the file picker
 * ("Adding a file", point 1, and "Showing an image", point 2).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoteImagesTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val phone by lazy { Phone(folder) }
    private val crypto by lazy { cryptoIn(File(folder, "shk-keys")).crypto }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val adds by lazy { FileAdds(phone.repository, crypto.files, MutableStateFlow(true), Mutex(), {}, { "File" }, scope, Dispatchers.IO) }
    private val reader by lazy { FileReader(phone.repository, crypto.files, { false }, flowOf(true), Dispatchers.IO) }

    /** The images after a start of Notes: what it kept of the one before is there. */
    private fun images() = NoteImages(reader, PictureTries(testPreferences()), Dispatchers.IO)
    private val images by lazy { images() }

    @After
    fun close() {
        scope.cancel()
        phone.close()
    }

    @Test
    fun anImageIsDecodedScaledDownToTheSizeItShowsAt() {
        val file = add(TestPick(name = "ticket.png", type = "image/png", bytes = png(400, 200)))

        val shown = shown(file, 100)

        assertEquals(100, shown.width)
        assertEquals(50, shown.height)
    }

    @Test
    fun anImageFitsAPaneThatIsNotSquareAndIsNoLargerThanItShowsThere() {
        val file = add(TestPick(name = "ticket.png", type = "image/png", bytes = png(400, 200)))

        val tall = shown(file, 100, 300)
        val wide = shown(file, 300, 60)

        assertEquals("A portrait pane: as wide as the pane", 100 to 50, tall.width to tall.height)
        assertEquals("A landscape pane: as high as the pane", 120 to 60, wide.width to wide.height)
    }

    @Test
    fun theSmallImageOfARowIsTheSquareInTheMiddleOfTheImageScaledToCoverIt() {
        val file = add(TestPick(name = "ticket.png", type = "image/png", bytes = png(400, 200, middle = 200)))

        val shown = shown(file, 100, cover = true)

        assertEquals(100, shown.width)
        assertEquals(100, shown.height)
        // The middle of the image, not its red edges.
        for ((x, y) in listOf(0 to 0, 99 to 0, 0 to 99, 99 to 99, 50 to 50)) {
            assertEquals("Pixel $x, $y", android.graphics.Color.BLUE, shown.getPixel(x, y))
        }
    }

    @Test
    fun aVeryLongImageKeepsOnlyTheSquareARowShows() {
        val tall = add(TestPick(name = "receipt.png", type = "image/png", bytes = png(200, 8_000)))
        val thin = add(TestPick(name = "strip.png", type = "image/png", bytes = png(20, 2_000)))

        val shown = shown(tall, 100, cover = true)
        val small = shown(thin, 100, cover = true)

        assertEquals(100 to 100, shown.width to shown.height)
        assertEquals("Smaller than its place: not scaled, only cut", 20 to 20, small.width to small.height)
    }

    @Test
    fun anImageLessThanTwiceItsPlaceIsScaledDownToFitIt() {
        val file = add(TestPick(name = "ticket.png", type = "image/png", bytes = png(190, 100)))

        val shown = shown(file, 100)

        assertEquals(100, shown.width)
        assertEquals(53, shown.height)
    }

    @Test
    fun anImageSmallerThanItsPlaceKeepsItsSize() {
        val file = add(TestPick(name = "ticket.png", type = "image/png", bytes = png(40, 20)))

        val shown = shown(file, 100)

        assertEquals(40, shown.width)
    }

    @Test
    fun aFileThatIsNoImageOrWhoseBytesAreNotOneIsNotShown() {
        val pdf = add(TestPick(name = "plan.pdf", type = "application/pdf", bytes = png(40, 20)))
        val broken = add(TestPick(name = "scan.jpg", type = "image/jpeg", bytes = ByteArray(2_000) { it.toByte() }))

        assertEquals(NoteImage.CannotShow, imageOf(pdf))
        assertEquals(NoteImage.CannotShow, imageOf(broken))
    }

    @Test
    fun imagesAreDecodedOneAtATime() {
        val open = java.util.concurrent.atomic.AtomicInteger()
        val most = java.util.concurrent.atomic.AtomicInteger()
        val counting = NoteImages(
            FileReader(phone.repository, crypto.files, { false }, flowOf(true), Dispatchers.IO) { fileId ->
                most.accumulateAndGet(open.incrementAndGet(), ::maxOf)
                Thread.sleep(50)
                object : java.io.FilterInputStream(phone.store.open(fileId)) {
                    override fun close() {
                        open.decrementAndGet()
                        super.close()
                    }
                }
            },
            PictureTries(testPreferences()),
            Dispatchers.IO,
        )
        val files = List(4) { add(TestPick(name = "photo$it.png", type = "image/png", bytes = png(40, 20))) }

        val shown = runBlocking { files.map { file -> async(Dispatchers.IO) { counting.imageOf(file, 100) } }.awaitAll() }

        assertTrue(shown.all { it is NoteImage.Shown })
        assertEquals("One stream open at a time", 1, most.get())
    }

    /** Android reads this one without much memory. Another kind of picture of that size would need gigabytes. */
    @Test
    fun anImageOfMoreThan210MillionPixelsIsNotShown() {
        val most = add(TestPick(name = "most.png", type = "image/png", bytes = blackPng(21_000, 10_000)))
        val more = add(TestPick(name = "more.png", type = "image/png", bytes = blackPng(21_000, 10_001)))

        assertEquals(100, shown(most, 100).width)
        assertEquals(NoteImage.CannotShow, imageOf(more))
    }

    /** As with a raw picture that is made to fill the memory: Android ends Notes each time its note opens. */
    @Test
    fun anImageThatEndedNotesTwiceIsDecodedOnlyForTheUser() {
        val file = add(TestPick(name = "raw.dng", type = "image/x-adobe-dng", bytes = png(400, 200)))
        val other = add(TestPick(name = "ticket.png", type = "image/png", bytes = png(40, 20)))

        endsTheApp(file.id, times = 1)
        assertTrue("Once can be a swipe that closed Notes", imageOf(file) is NoteImage.Shown)
        endsTheApp(file.id, times = 1)
        assertTrue("It showed in between", imageOf(file) is NoteImage.Shown)
        endsTheApp(file.id, times = 2)
        repeat(2) { assertEquals(NoteImage.ClosedNotes, runBlocking { images().imageOf(file, 100) }) }
        assertEquals("Another image shows", 40, shown(other, 100).width)
        assertTrue("Its stream is as it was", phone.store.isWhole(file.id, file.size))

        assertTrue(runBlocking { images().imageOf(file, 300, anyway = true) } is NoteImage.Shown)
        assertEquals("It showed, so it shows by itself again", 100, shown(file, 100, cover = true).width)
    }

    @Test
    fun aFileThatAndroidRefusesDoesNotCountAsOneThatEndedNotes() {
        val broken = add(TestPick(name = "scan.jpg", type = "image/jpeg", bytes = ByteArray(2_000) { it.toByte() }))

        repeat(3) { assertEquals(NoteImage.CannotShow, imageOf(broken)) }
        assertEquals(emptyMap<String, Any>(), testPreferences().all)
    }

    @Test
    fun aFileWhoseStreamIsGoneIsNotShown() {
        val file = add(TestPick(name = "ticket.png", type = "image/png", bytes = png(40, 20)))
        phone.repository.store.remove(file.id)

        assertEquals(NoteImage.CannotShow, imageOf(file))
    }

    @Test
    fun addAFileAsksForAnyTypeAndSeveralFilesAndSaveACopyForTheNameAndTheType() {
        val add = NoteDocuments.addIntent()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, add.action)
        assertEquals("*/*", add.type)
        assertTrue(add.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertTrue(add.hasCategory(Intent.CATEGORY_OPENABLE))

        val copy = NoteDocuments.copyIntent("ticket.jpg", "image/jpeg")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, copy.action)
        assertEquals("image/jpeg", copy.type)
        assertEquals("ticket.jpg", copy.getStringExtra(Intent.EXTRA_TITLE))
    }

    @Test
    fun thePickedFilesComeInTheirOrderAndNoneWhenTheUserWentBack() {
        val one = Uri.parse("content://documents/one")
        val two = Uri.parse("content://documents/two")
        val several = Intent().apply { clipData = ClipData.newRawUri(null, one).also { it.addItem(ClipData.Item(two)) } }

        assertEquals(NoteDocuments.Picked(listOf(one, two), 0), NoteDocuments.pickedOf(Activity.RESULT_OK, several, context))
        assertEquals(NoteDocuments.Picked(listOf(one), 0), NoteDocuments.pickedOf(Activity.RESULT_OK, Intent().setData(one), context))
        assertEquals(NoteDocuments.Picked(emptyList(), 0), NoteDocuments.pickedOf(Activity.RESULT_CANCELED, Intent().setData(one), context))
        assertEquals(one, NoteDocuments.chosenOf(Activity.RESULT_OK, Intent().setData(one), context))
        assertNull(NoteDocuments.chosenOf(Activity.RESULT_CANCELED, null, context))
    }

    @Test
    fun anAppPosingAsThePickerCannotHandNotesItsOwnFiles() {
        val database = Uri.fromFile(context.getDatabasePath("notes.db"))
        val ownProvider = Uri.parse("content://${context.packageName}.own/notes.db")
        val ours = android.content.pm.ProviderInfo().apply {
            authority = "${context.packageName}.own"
            packageName = context.packageName
            name = "Own"
        }
        org.robolectric.Shadows.shadowOf(context.packageManager).addOrUpdateProvider(ours)
        // The same provider of Notes, named with a user before it, as Android also reads it.
        val ownProviderOfAUser = Uri.parse("content://0@${context.packageName}.own/notes.db")
        val document = Uri.parse("content://documents/one")
        // A document of another app in another profile, such as a work profile, named with its user.
        val documentOfAProfile = Uri.parse("content://10@documents/two")

        val picked = Intent().apply {
            clipData = ClipData.newRawUri(null, database).also {
                it.addItem(ClipData.Item(ownProvider))
                it.addItem(ClipData.Item(ownProviderOfAUser))
                it.addItem(ClipData.Item(document))
                it.addItem(ClipData.Item(documentOfAProfile))
            }
        }

        assertEquals(
            "Only the documents of another app are taken",
            listOf(document, documentOfAProfile),
            NoteDocuments.pickedOf(Activity.RESULT_OK, picked, context).documents,
        )
        assertNull("Notes' own provider named with a user is never written", NoteDocuments.chosenOf(Activity.RESULT_OK, Intent().setData(ownProviderOfAUser), context))
        assertNull("A file path is never written", NoteDocuments.chosenOf(Activity.RESULT_OK, Intent().setData(database), context))
        assertNull("Notes' own provider is never written", NoteDocuments.chosenOf(Activity.RESULT_OK, Intent().setData(ownProvider), context))
    }

    @Test
    fun anAnswerOfThousandsOfFilesTakesAFewLookUps() {
        fun answer(uris: List<Uri>) = Intent().apply {
            clipData = ClipData.newRawUri(null, uris.first()).also { clip -> uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
        }
        val oneProvider = List(5_000) { Uri.parse("content://$it@documents/f$it") }
        val manyProviders = List(5_000) { Uri.parse("content://p$it/f") }

        assertEquals(
            "Only the first 42 are looked at, one provider with any user before it, and the rest are counted",
            NoteDocuments.Picked(oneProvider.take(42), 4_958),
            NoteDocuments.pickedOf(Activity.RESULT_OK, answer(oneProvider), context),
        )
        assertEquals(
            "Every provider of the first 42 is looked up, so no document of them is left out",
            NoteDocuments.Picked(manyProviders.take(42), 4_958),
            NoteDocuments.pickedOf(Activity.RESULT_OK, answer(manyProviders), context),
        )
    }

    private fun imageOf(file: NoteFile): NoteImage = runBlocking { images.imageOf(file, 100) }

    private fun shown(file: NoteFile, width: Int, height: Int = width, cover: Boolean = false): Bitmap =
        (runBlocking { images.imageOf(file, width, height, cover) } as NoteImage.Shown).bitmap

    /** Adds [pick] to a new note, as Add a file does, and gives the file. */
    private fun add(pick: PickedFile): NoteFile {
        val note = phone.note("Trip")
        val before = runBlocking { phone.repository.shownFileCount(note) }
        adds.add(note, listOf(pick))
        eventually { runBlocking { phone.repository.shownFileCount(note) } > before }
        return runBlocking { phone.repository.filesOf(note).first().getOrThrow().last() }
    }

    /** A blue image of [width] by [height] pixels; with [middle], blue only in a band of that width in its middle, red at both sides. */
    private fun png(width: Int, height: Int, middle: Int? = null): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(if (middle == null) android.graphics.Color.BLUE else android.graphics.Color.RED)
        if (middle != null) {
            val left = (width - middle) / 2
            android.graphics.Canvas(bitmap).drawRect(
                left.toFloat(), 0f, (left + middle).toFloat(), height.toFloat(),
                android.graphics.Paint().apply { color = android.graphics.Color.BLUE },
            )
        }
        return ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            it.toByteArray()
        }
    }
}
