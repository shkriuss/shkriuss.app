package app.shkriuss.feature.photos

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** **Move to trash** (docs/apps/photos/spec.md, "The trash"). */
@RunWith(RobolectricTestRunner::class)
class ActionsViewModelTest {
    private val models = TestModels()
    private val photos = models.photos
    private val actions = models.actions()
    private val message get() = models.snackbars.current

    @After
    fun close() = models.close()

    @Test
    fun moveToTrashOffersUndo() {
        val ids = setOf(photos.photo(), photos.photo())
        actions.moveToTrash(ids)
        assertEquals(2, (message.await { it != null } as PhotosMessage.Trashed).undo.count)
        assertEquals(emptyList<String>(), photos.timeline())
        models.snackbars.undo()
        eventually { photos.timeline().toSet() == ids }
    }

    @Test
    fun aMoveToTrashThatIsRefusedSaysSo() {
        val id = photos.photo()
        photos.database.refuseWrites("photo")
        actions.moveToTrash(setOf(id))
        assertEquals(PhotosMessage.NotChanged, message.await { it != null })
        assertEquals(listOf(id), photos.timeline())
    }

    /** Two presses in one moment, or a photo that goes away under the finger. */
    @Test
    fun aMoveToTrashOfWhatIsThereNoMoreSaysNothing() {
        val id = photos.photo()
        photos.trash(id)
        actions.moveToTrash(setOf(id))
        stays { message.value == null }
    }

    /** With no screen, nobody can press Undo: it is over at once. */
    @Test
    fun ifPhotosLeavesTheScreenBeforeTheWriteThereIsNoUndo() {
        val id = photos.photo()
        models.whileTheDatabaseWaits {
            actions.moveToTrash(setOf(id))
            models.snackbars.endUndo()
        }
        eventually { photos.inTrash() == listOf(id) }
        stays { message.value == null }
    }
}
