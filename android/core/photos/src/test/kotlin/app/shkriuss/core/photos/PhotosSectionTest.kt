package app.shkriuss.core.photos

import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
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
import app.shkriuss.core.photos.files.TestRecords
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.tapAsTalkBack
import java.io.File
import java.io.FileInputStream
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
 * What the section **Photos** of a form shows and says to TalkBack, and
 * when it reads a photo. The tests of Meals show it in its form, and how it
 * looks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosSectionTest {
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
    private val records by lazy { TestRecords() }
    private val usable = MutableStateFlow(true)

    /** What was pressed, in order. */
    private val pressed = mutableListOf<String>()

    /** How often a stream was opened. */
    private val reads = AtomicInteger()

    /** How often a square said that its photo does not show. */
    private var notShown = 0

    private var photos by mutableStateOf(FormPhotos())
    private var canAdd by mutableStateOf(true)

    private fun stored(): NewFile = runBlocking {
        val written = NewFileWriter(records, crypto.files, MutableStateFlow(true), Mutex()).write { it.write(jpeg()) }
        (written as FileWritten.Kept).file.also(records::save)
    }

    private fun show(first: FormPhotos) {
        photos = first
        val reader = StreamReader(records, crypto, usable, Dispatchers.IO) { file ->
            reads.incrementAndGet()
            FileInputStream(file)
        }
        val images = PhotoImages(reader, Dispatchers.IO)
        compose.setContent {
            ShkTheme {
                Column {
                    PhotosSection(
                        photos = photos,
                        canAdd = canAdd,
                        words = words(),
                        images = images,
                        fileKeysUsable = usable,
                        actions = PhotoActions({ pressed += "take" }, { pressed += "choose" }, {}),
                        onOpen = { pressed += "open $it" },
                        onRemove = { pressed += "remove $it" },
                        onNotShown = { notShown++ },
                    )
                }
            }
        }
    }

    @Test
    fun eachPhotoIsOneItemWithItsPlaceItsStateAndItsButtons() {
        val good = stored()
        val photos = listOf(
            FormPhoto(good.id, good.size, isNew = false, FileState.READY),
            FormPhoto("away", 5, isNew = true, FileState.NOT_ON_PHONE),
        )
        show(FormPhotos(opening = 1, photos = photos, freePlaces = 2))

        assertEquals("Open", compose.onNode(readsAs("1 of 2")).fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        compose.onNode(readsAs("1 of 2")).tapAsTalkBack()
        compose.onNode(readsAs("2 of 2: NOT_ON_PHONE")).tapAsTalkBack()
        compose.onNode(readsAs("Remove 2")).tapAsTalkBack()
        compose.onNode(readsAs("Remove 1")).tapAsTalkBack()

        assertEquals(listOf("open ${good.id}", "open away", "remove away", "remove ${good.id}"), pressed)
        // The words under the square are read with it, not a second time.
        compose.onNode(hasText("NOT_ON_PHONE")).assertDoesNotExist()
    }

    @Test
    fun theButtonsShowWhileThereIsPlaceAndAreOffWhileNoPhotoMayBeAdded() {
        show(FormPhotos(opening = 1, freePlaces = 1))
        compose.tap("Take a photo")
        compose.tap("Choose photos")
        assertEquals(listOf("take", "choose"), pressed)

        canAdd = false
        listOf("Take a photo", "Choose photos").forEach { compose.onNode(hasText(it) and hasClickAction()).assertIsNotEnabled() }

        canAdd = true
        compose.onNode(hasText("Take a photo") and hasClickAction()).assertIsEnabled()
        photos = photos.copy(freePlaces = 0)
        listOf("Take a photo", "Choose photos").forEach { compose.onNode(hasText(it)).assertDoesNotExist() }
    }

    @Test
    fun talkBackSaysThatAPhotoIsBeingMadeAndThatNewOnesWereLost() {
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        show(FormPhotos(opening = 1, freePlaces = 3))
        compose.onNode(hasText("Adding")).assertDoesNotExist()
        compose.onNode(hasText("Lost")).assertDoesNotExist()

        photos = photos.copy(isMaking = true, isAdding = true)
        compose.onNode(hasText("Adding")).assert(polite)
        compose.onNode(readsAs("Adding")).assertExists("The square of the photo that is being made")

        photos = photos.copy(isMaking = false, areLost = true)
        compose.onNode(hasText("Lost")).assertTextEquals("Lost").assert(polite)
        compose.onNode(hasText("Adding")).assertDoesNotExist()
    }

    /** The form may still be there while the app is locked or away: it must not load the keys again then. */
    @Test
    fun aPhotoIsReadOnlyOnceTheAppMayUseItsKeysAndOnlyIfItCanBeOpened() {
        val photo = stored()
        usable.value = false
        show(
            FormPhotos(
                opening = 1,
                photos = listOf(FormPhoto(photo.id, photo.size, false, FileState.READY), FormPhoto("away", 5, false, FileState.NOT_ON_PHONE), FormPhoto("unread", 5, true, null)),
            ),
        )
        compose.waitForIdle()
        assertEquals(0, reads.get())

        usable.value = true

        compose.waitUntil(10_000) { reads.get() > 0 }
        compose.waitForIdle()
        assertEquals("Only the one that can be opened", 1, reads.get())
        assertEquals(0, notShown)
    }

    @Test
    fun aPhotoThatMeetsDamageAsItIsReadTellsTheForm() {
        val photo = stored()
        records.store.stream(photo.id).run { writeBytes(readBytes().also { it[it.size - 5] = (it[it.size - 5] + 1).toByte() }) }

        show(FormPhotos(opening = 1, photos = listOf(FormPhoto(photo.id, photo.size, false, FileState.READY))))
        compose.waitUntil(10_000) { notShown > 0 }

        photos = photos.copy(photos = photos.photos.map { it.copy(state = FileState.DAMAGED) })
        compose.onNode(readsAs("1 of 1: DAMAGED")).assertExists()
        assertEquals(1, notShown)
    }

    /** A state without words would show an empty square that says nothing. */
    @Test
    fun everyStateThatShowsNoPhotoNeedsItsWords() {
        assertThrows(IllegalArgumentException::class.java) { words(FileState.entries - FileState.READY - FileState.DAMAGED) }
    }

    private fun words(states: List<FileState> = FileState.entries - FileState.READY) = PhotosSectionWords(
        heading = "Photos",
        takePhoto = "Take a photo",
        choosePhotos = "Choose photos",
        adding = "Adding",
        lost = "Lost",
        open = "Open",
        cannotOpen = states.associateWith { it.name },
        name = { index, count -> "${index + 1} of $count" },
        remove = { index -> "Remove ${index + 1}" },
        nameAndWhy = { name, why -> "$name: $why" },
    )
}
