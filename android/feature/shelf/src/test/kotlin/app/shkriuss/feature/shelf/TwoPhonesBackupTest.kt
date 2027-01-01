package app.shkriuss.feature.shelf

import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two phones that change the same places, items and photos in a random
 * order, lose a stream now and then, and restore each other's backups in
 * between: a restore loses nothing and takes nothing twice. What must be
 * there after each one is worked out here from the words of
 * docs/apps/shelf/spec.md, "Backup contents" and "Deleting and the wipe",
 * not from the code of Shelf.
 */
@RunWith(RobolectricTestRunner::class)
class TwoPhonesBackupTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private var phones = emptyList<ShelfPhone>()

    @After
    fun closeThePhones() = phones.forEach(ShelfPhone::close)

    @Test
    fun aRestoreGivesTheNewestEditOfEachRecordOfBothPhonesAndEveryPhotoThatOneOfThemHas() {
        repeat(ROUNDS) { seed ->
            closeThePhones()
            phones = List(2) { ShelfPhone(temporary.newFolder()) }
            val random = Random(seed)
            repeat(STEPS) {
                val phone = phones.random(random)
                phone.clock.advanceBy(random.nextLong(0, 4))
                if (random.nextInt(8) == 0) {
                    restore(from = phones.first { it != phone }, to = phone, "seed $seed, step $it")
                } else {
                    runBlocking { phone.change(random) }
                }
            }
        }
    }

    /** What a user does on this phone, by chance. */
    private suspend fun ShelfPhone.change(random: Random) {
        val item = database.items().live(random)
        val place = database.places().live(random)
        val photo = item?.let { photosOf(it).randomOrNull(random) }
        when (random.nextInt(11)) {
            0, 1 -> repository.addItem(repository.newItemId(), content("Item ${random.nextInt(100)}", placeId = place ?: NO_PLACE), photos(random))
            2 -> repository.addPlace("Place ${random.nextInt(100)}")
            3 -> place?.let { repository.renamePlace(it, "Place ${random.nextInt(100)}") }
            4 -> place?.let { repository.deletePlace(it) }
            5 -> item?.let { repository.changeItem(it, ItemEdit(note = "Note ${random.nextInt(100)}"), NoUndo) }
            6 -> item?.let { repository.changeItem(it, ItemEdit(photos = PhotoEdit(new = photos(random))), NoUndo) }
            7 -> photo?.let { repository.changeItem(checkNotNull(item), ItemEdit(photos = PhotoEdit(removed = setOf(it.id))), NoUndo) }
            8 -> item?.let { repository.deleteItem(it) }
            9 -> photo?.let { store.stream(it.id).delete() }
            else -> repository.sweep()
        }
    }

    private suspend fun RecordDao<out Record<*>>.live(random: Random): String? =
        changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE).map { it.record }.filterNot { it.isDeleted }.map { it.id }.randomOrNull(random)

    /** Up to two new photos with streams that nothing can open: a backup takes them byte for byte. */
    private fun ShelfPhone.photos(random: Random) = List(random.nextInt(3)) { blankPhoto(700L + random.nextInt(50)) }

    private fun restore(from: ShelfPhone, to: ShelfPhone, name: String) = runBlocking {
        // As before each backup. A phone that restores can still hold a deleted record that is not wiped.
        from.repository.sweep()
        val backup = ListingSink().also { from.content().list(it) }
        val expected = afterARestore(from.everything(), to.everything())
        val shown = expected.filterIsInstance<PhotoEntity>().filterNot { it.record.isDeleted }.map { it.record.id }.toSet()
        val streams = (from.streams() + to.streams()).filterKeys { it in shown }

        repeat(2) {
            to.content().restore(ListedBackup(backup.records, backup.files, temporary.newFolder()))
            assertEquals("$name, restored ${it + 1} times", expected, to.everything())
            assertEquals("$name, the photos", streams, to.streams())
        }
    }

    /** The bytes of every stream on this phone, by the `id` of its photo. */
    private fun ShelfPhone.streams(): Map<String, String> = store.folder.listFiles().orEmpty().associate { it.name to it.readBytes().toHex() }

    /**
     * Of each record the newest edit, and with the same time the stored
     * one. Then what is deleted is wiped, and each older photo of a deleted
     * item goes with it.
     */
    private fun afterARestore(backup: Set<Record<*>>, stored: Set<Record<*>>): Set<Record<*>> {
        val newest = (stored.toList() + backup).groupBy { it::class to it.record.id }.map { (_, both) -> both.maxBy { it.record.updatedAt } }
        val deletedItems = newest.filterIsInstance<ItemEntity>().filter { it.record.isDeleted }.associate { it.record.id to it.record.updatedAt }
        return newest.map { row ->
            when (row) {
                is PlaceEntity -> if (row.record.isDeleted) ShelfRules.wiped(row) else row
                is ItemEntity -> if (row.record.isDeleted) ShelfRules.wiped(row) else row
                is PhotoEntity -> {
                    val gone = deletedItems[row.itemId]?.takeIf { !row.record.isDeleted && it > row.record.updatedAt }
                    when {
                        gone != null -> ShelfRules.wiped(row).copy(record = row.record.goneAt(gone))
                        row.record.isDeleted -> ShelfRules.wiped(row)
                        else -> row
                    }
                }
                else -> row
            }
        }.toSet()
    }

    private fun RecordFields.goneAt(time: Long) = copy(updatedAt = time, deletedAt = time)

    private companion object {
        const val ROUNDS = 25
        const val STEPS = 60
    }
}
