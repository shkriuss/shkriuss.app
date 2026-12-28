package app.shkriuss.core.photos

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.design.ShkTheme
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.FileWritten
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.photos.files.NewFileWriter
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.photos.files.TestRecords
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

/**
 * The words of the photo view, which the app gives, and what TalkBack
 * makes of them. The tests of Meals show the view with its form, and how it
 * looks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotoViewTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    private val plainActivity = object : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }

    private val temporary = TemporaryFolder()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(plainActivity).around(temporary).around(compose)

    private val folder by lazy { temporary.newFolder() }
    private val crypto by lazy { SoftwareKeysApp(File(folder, "shk-keys"), AppName.of("test")).crypto }
    private val records by lazy { TestRecords(StreamStore(File(folder, "photos"))) }
    private val usable = MutableStateFlow(true)

    private fun stored(): NewFile = runBlocking {
        val written = NewFileWriter(records, crypto.files, usable, Mutex()).write { it.write(jpeg()) }
        (written as FileWritten.Kept).file.also(records::save)
    }

    /** Opens the stream of the photo. */
    private var openStream: (File) -> InputStream = ::FileInputStream

    /** How many times the view said that the photo does not show. */
    private var notShown = 0

    private fun show(photo: NewFile, canCopy: Boolean = true) {
        val images = PhotoImages(StreamReader(records, crypto, usable, Dispatchers.IO) { openStream(it) }, Dispatchers.IO)
        compose.setContent {
            ShkTheme {
                PhotoView(
                    photo = ViewedPhoto(photo.id, photo.size, FileState.READY),
                    words = WORDS,
                    images = images,
                    fileKeysUsable = usable,
                    failed = false,
                    canCopy = canCopy,
                    snackbar = null,
                    onSaveCopy = {},
                    onNotShown = { notShown++ },
                    onBack = {},
                )
            }
        }
    }

    /** The photo itself: the title has its name too, but cannot be zoomed. */
    private val image = readsAs("Photo 2 of 3") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)

    @Test
    fun talkBackReadsThePhotoByItsNameAndZoomsIt() {
        show(stored())
        compose.waitFor(image)

        val zooms = compose.onNode(image).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label }
        assertEquals(listOf("Zoom in", "Zoom out"), zooms)
        // The title says which photo shows, once the one before it is removed.
        compose.onNode(hasText("Photo 2 of 3")).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    /** The view may still be there while the app is locked or away: it must not load the keys again then. */
    @Test
    fun aPhotoIsReadOnlyOnceTheAppMayUseItsKeys() {
        val photo = stored()
        val reads = AtomicInteger()
        openStream = { file ->
            reads.incrementAndGet()
            FileInputStream(file)
        }
        usable.value = false
        show(photo)
        compose.waitForText("Opening the photo")
        assertEquals(0, reads.get())

        usable.value = true

        compose.waitFor(image)
        assertEquals(0, notShown)
    }

    @Test
    fun aPhotoThatCouldNotBeReadIsTriedAgain() {
        openStream = { throw IOException("The storage failed") }
        show(stored())
        compose.waitForText("Could not open this photo.")
        assertEquals(1, notShown)

        openStream = ::FileInputStream
        compose.tap("Try again")

        compose.waitFor(image)
        assertEquals(1, notShown)
    }

    @Test
    fun damageThatOnlyTheReadFindsIsSaidAndTheFormHearsOfIt() {
        val photo = stored()
        records.store.stream(photo.id).run { writeBytes(readBytes().also { it[it.size - 5] = (it[it.size - 5] + 1).toByte() }) }

        show(photo)

        compose.waitForText("DAMAGED")
        assertEquals(1, notShown)
    }

    @Test
    fun whileACopyIsSavedNoOtherCanStart() {
        show(stored(), canCopy = false)
        compose.tap("More options")

        compose.waitForText("Save a copy")
        compose.onNode(hasText("Save a copy") and hasClickAction()).assertIsNotEnabled()
    }

    /** A state without words would leave the view at "Opening the photo" for ever. */
    @Test
    fun everyStateThatShowsNoPhotoNeedsItsWords() {
        val without = WORDS.cannotOpen - FileState.DAMAGED

        assertThrows(IllegalArgumentException::class.java) { WORDS.copy(cannotOpen = without) }
    }

    private companion object {
        val WORDS = PhotoViewWords(
            name = "Photo 2 of 3",
            saveCopy = "Save a copy",
            opening = "Opening the photo",
            notOpened = "Could not open this photo.",
            tryAgain = "Try again",
            databaseFailed = "Could not open your things.",
            zoomIn = "Zoom in",
            zoomOut = "Zoom out",
            cannotOpen = (FileState.entries - FileState.READY).associateWith { it.name },
        )
    }
}
