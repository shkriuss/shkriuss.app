package app.shkriuss.feature.meals

import android.database.SQLException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.UndoTurns
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoEntity
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The writes and reads of [MealsRepository] on a real database in memory
 * and a real folder of streams: adding and saving a meal with its photos,
 * **Delete**, **Undo**, the wipe when an Undo ends, and the sweep at start
 * (docs/apps/meals/spec.md, "The meal form", "Deleting and the wipe",
 * "When things go wrong"). The photos are written here with a stand-in
 * key; the adds with real keys are in `PhotoFilesTest`.
 */
@RunWith(RobolectricTestRunner::class)
class MealsRepositoryTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phone by lazy { Phone(temporary.newFolder()) }
    private val repository get() = phone.repository
    private val mealWriter get() = RecordWriter(phone.database, phone.database.meals(), phone.clock, phone.ids)
    private val photoWriter get() = RecordWriter(phone.database, phone.database.photos(), phone.clock, phone.ids)

    @After
    fun close() = phone.close()

    private fun stored(id: String): MealEntity? = runBlocking { phone.database.meals().find(id) }

    private fun storedPhoto(id: String): PhotoEntity? = runBlocking { phone.database.photos().find(id) }

    /** A photo of the meal [mealId] as a restore or sync brings it, at [time], with a stream on the phone. */
    private fun broughtPhoto(mealId: String, time: Long, number: Long = 0xb0): String = runBlocking {
        val id = "00000000-0000-4000-8000-%012x".format(number)
        photoWriter.takeFromBackup(PhotoEntity(RecordFields(id, time, time, null), 0, mealId, 0, 2_400, Phone.WRAPPED_KEY))
        phone.store.folder.mkdirs()
        phone.store.stream(id).writeBytes(ByteArray(StreamLength.of(2_400).toInt()))
        id
    }

    @Test
    fun aNewMealIsWrittenWithItsPhotosInTheOrderTheyWereMadeAndWithItsVeryTime() = runBlocking {
        val first = phone.newPhoto(2_400)
        val second = phone.newPhoto(3_100)
        assertTrue(repository.hasNewFiles())
        // The clock moves between two reads, as a real clock goes.
        phone.clock.stepEachRead = 7

        val id = phone.meal("Khachapuri", photos = listOf(first, second))

        phone.clock.stepEachRead = 0
        val meal = checkNotNull(stored(id))
        assertEquals("Khachapuri", meal.name)
        assertEquals(MealKind.LUNCH.code, meal.kind)
        assertEquals(MealDays.of(DEC_16), meal.day)
        assertEquals(FIVE_PAST_ONE, meal.minuteOfDay)
        assertEquals(1, meal.photoChanges)
        for ((position, new) in listOf(first, second).withIndex()) {
            val photo = checkNotNull(storedPhoto(new.id))
            assertEquals(id, photo.mealId)
            assertEquals(position, photo.position)
            assertEquals(new.size, photo.size)
            assertArrayEquals(Phone.WRAPPED_KEY, photo.wrappedKey)
            assertEquals("The photo takes its meal's time", meal.record.updatedAt, photo.record.updatedAt)
            assertEquals(meal.record.createdAt, photo.record.createdAt)
            assertTrue("The meal is written first", meal.changeNumber < photo.changeNumber)
        }
        assertFalse("Their reservations end with the Save", repository.hasNewFiles())
    }

    @Test
    fun aMealWithNoPhotoHasNoPhotoChange() {
        val id = phone.meal("Tea")

        assertEquals(0, stored(id)?.photoChanges)
    }

    @Test
    fun aSaveWritesOnlyWhatChanged() = runBlocking {
        val id = phone.meal("Khachapuri")
        phone.clock.advanceBy(60_000)

        assertEquals(Saved.WRITTEN, repository.saveMeal(id, MealChanges(name = "Khinkali", dayTime = DayTime(DEC_16, 12 * 60))))

        val meal = checkNotNull(stored(id))
        assertEquals("Khinkali", meal.name)
        assertEquals(12 * 60, meal.minuteOfDay)
        assertEquals("The kind stays as it was", MealKind.LUNCH.code, meal.kind)
        assertEquals(phone.clock.nowMillis, meal.record.updatedAt)
    }

    @Test
    fun aSaveWithNoChangeWritesNothing() = runBlocking {
        val id = phone.meal("Khachapuri")
        val before = stored(id)

        assertEquals(Saved.NOTHING, repository.saveMeal(id, MealChanges(name = "Khachapuri")))
        assertEquals(Saved.NOTHING, repository.saveMeal(id, MealChanges()))

        assertEquals(before, stored(id))
    }

    @Test
    fun aSaveOfADeletedMealWritesNothing() = runBlocking {
        val id = phone.meal()
        checkNotNull(repository.deleteMeal(id))
        val deleted = stored(id)
        val new = phone.newPhoto()

        assertEquals(Saved.GONE, repository.saveMeal(id, MealChanges(name = "Soup", newPhotos = listOf(new))))
        assertEquals(Saved.GONE, repository.saveMeal("00000000-0000-4000-8000-0000000000ee", MealChanges(name = "Soup")))

        assertEquals(deleted, stored(id))
        assertNull(storedPhoto(new.id))
        assertTrue("The form drops its new photos itself", repository.hasNewFiles())
    }

    /**
     * A commit alone is not flushed: a power loss could take the records,
     * and the next start would remove the streams.
     */
    @Test
    fun aSaveWithNewPhotosIsFlushedToStorageBeforeItEnds() = runBlocking {
        val photosWhenFlushed = mutableListOf<Int>()
        val flushing = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = {
            photosWhenFlushed += phone.database.photos().every().size
            true
        })

        val id = flushing.addMeal(NewMeal(MealKind.LUNCH, "Soup", DayTime(DEC_16, FIVE_PAST_ONE), "", listOf(phone.newPhoto(repository = flushing), phone.newPhoto(repository = flushing))))
        assertEquals("a new meal", listOf(2), photosWhenFlushed)
        flushing.saveMeal(id, MealChanges(newPhotos = listOf(phone.newPhoto(repository = flushing))))
        assertEquals("an edited meal", listOf(2, 3), photosWhenFlushed)
        assertFalse("Nothing holds up the move of the file keys any more", flushing.hasNewFiles())

        flushing.saveMeal(id, MealChanges(name = "Bean soup"))
        flushing.addMeal(NewMeal(MealKind.LUNCH, "Tea", DayTime(DEC_16, FIVE_PAST_ONE), "", emptyList()))
        assertEquals("a Save without new photos does not wait for it", listOf(2, 3), photosWhenFlushed)
    }

    /** A flush that cannot finish must not make a Save that is written look failed. */
    @Test
    fun aSaveIsWrittenAlsoWhenItCannotBeFlushedNow() = runBlocking {
        val failing = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = { throw SQLException("The disk is full") })

        val id = failing.addMeal(NewMeal(MealKind.LUNCH, "Soup", DayTime(DEC_16, FIVE_PAST_ONE), "", listOf(phone.newPhoto(repository = failing))))
        assertEquals(Saved.WRITTEN, failing.saveMeal(id, MealChanges(newPhotos = listOf(phone.newPhoto(repository = failing)))))

        assertEquals(2, phone.database.photos().every().size)
    }

    @Test
    fun aWrittenSaveIsWrittenAlsoWhenTheReadBeforeItsStreamsGoFails() = runBlocking {
        val removed = phone.newPhoto()
        val id = phone.meal(photos = listOf(removed))
        var pokes = 0
        val failing = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = { true }, changed = {
            // The second poke is the wipe's, after its transaction: then the read before the streams go fails.
            if (++pokes == 2) phone.database.refuseReadsOf("photo")
        })

        assertEquals(Saved.WRITTEN, failing.saveMeal(id, MealChanges(name = "Soup", removedPhotoIds = setOf(removed.id))))

        assertEquals("Soup", stored(id)?.name)
        assertEquals(2, pokes)
        assertTrue("The sweep of the next start removes it", phone.store.has(removed.id))
    }

    @Test
    fun photosRemovedAtSaveAreDeletedWithTheMealsTimeThenWipedWithTheirStreams() = runBlocking {
        val kept = phone.newPhoto()
        val removed = phone.newPhoto()
        val id = phone.meal(photos = listOf(kept, removed))
        phone.clock.advanceBy(60_000)
        val added = phone.newPhoto(5_000)

        assertEquals(Saved.WRITTEN, repository.saveMeal(id, MealChanges(newPhotos = listOf(added), removedPhotoIds = setOf(removed.id))))

        val meal = checkNotNull(stored(id))
        assertEquals("One Save is one photo change", 2, meal.photoChanges)
        val gone = checkNotNull(storedPhoto(removed.id))
        assertEquals(meal.record.updatedAt, gone.record.deletedAt)
        assertTrue(MealRules.isWiped(gone))
        assertFalse(phone.store.has(removed.id))
        val new = checkNotNull(storedPhoto(added.id))
        assertEquals(meal.record.updatedAt, new.record.updatedAt)
        assertEquals(0, new.position)
        assertNull(storedPhoto(kept.id)?.record?.deletedAt)
        assertTrue(phone.store.has(kept.id))
        assertEquals(listOf(kept.id, added.id), repository.photosOf(id).first().getOrThrow().map { it.id })
    }

    /** In a turn between the two, the move of the file keys would give the photo a new change number, and nothing would wipe it before the next start. */
    @Test
    fun aSaveAndTheWipeOfThePhotosItRemovesAreOneTurn() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        val afterEachTurn = mutableListOf<Boolean>()
        val turns = object : UndoTurns {
            override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T =
                action(emptySet()).also { afterEachTurn += MealRules.isWiped(checkNotNull(storedPhoto(photo.id))) }
        }

        assertEquals(Saved.WRITTEN, repository.saveMeal(id, MealChanges(removedPhotoIds = setOf(photo.id)), turns))

        assertEquals(listOf(true), afterEachTurn)
    }

    @Test
    fun aSaveRemovesOnlyThePhotosOfItsOwnMeal() = runBlocking {
        val other = phone.newPhoto()
        val otherMeal = phone.meal("Tea", photos = listOf(other))
        val id = phone.meal("Soup")

        assertEquals(Saved.NOTHING, repository.saveMeal(id, MealChanges(removedPhotoIds = setOf(other.id))))

        assertNull(storedPhoto(other.id)?.record?.deletedAt)
        assertEquals(1, stored(otherMeal)?.photoChanges)
    }

    @Test
    fun aMealIsSavedLaterThanAPhotoItRemovesThoughThePhotoIsFromTheFuture() = runBlocking {
        val id = phone.meal()
        // A restore or sync can bring a photo whose time is later than this phone's clock.
        val later = phone.clock.nowMillis + 10_000
        val photo = broughtPhoto(id, later)

        repository.saveMeal(id, MealChanges(removedPhotoIds = setOf(photo)))

        val meal = checkNotNull(stored(id))
        assertEquals(later + 1, meal.record.updatedAt)
        assertEquals(later + 1, storedPhoto(photo)?.record?.deletedAt)
    }

    @Test
    fun deletingAMealDeletesItAndItsPhotosAtOneTimeAndUndoBringsThemBack() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        // A restore or sync can bring a photo whose time is later than its meal's.
        val later = phone.clock.nowMillis + 10_000
        val brought = broughtPhoto(id, later)
        phone.clock.stepEachRead = 2

        val undo = checkNotNull(repository.deleteMeal(id))

        phone.clock.stepEachRead = 0
        val meal = checkNotNull(stored(id))
        assertEquals("Later than each photo's last time", later + 1, meal.record.deletedAt)
        for (photoId in listOf(photo.id, brought)) {
            val deleted = checkNotNull(storedPhoto(photoId))
            assertEquals("One time for the meal and its photos", meal.record.deletedAt, deleted.record.deletedAt)
            assertTrue("The meal is written first", meal.changeNumber < deleted.changeNumber)
            assertTrue("The stream stays until the Undo ends", phone.store.has(photoId))
        }
        assertEquals(setOf(id, photo.id, brought), undo.ids)
        assertEquals("Its content stays until the Undo ends", "Khachapuri", meal.name)

        phone.clock.advanceBy(60_000)
        assertTrue(repository.undo(undo))

        val back = checkNotNull(stored(id))
        assertNull(back.record.deletedAt)
        for (photoId in listOf(photo.id, brought)) {
            val photoBack = checkNotNull(storedPhoto(photoId))
            assertNull(photoBack.record.deletedAt)
            assertEquals("The photo takes its meal's time", back.record.updatedAt, photoBack.record.updatedAt)
            assertTrue(back.changeNumber < photoBack.changeNumber)
        }
    }

    @Test
    fun deletingAMealWhosePhotoHoldsTheLastTimeARecordCanDeletesBothAtThatTime() = runBlocking {
        val id = phone.meal()
        val photo = broughtPhoto(id, RecordTimes.LAST_MILLIS)

        val undo = checkNotNull(repository.deleteMeal(id))

        assertEquals(RecordTimes.LAST_MILLIS, stored(id)?.record?.deletedAt)
        assertEquals(RecordTimes.LAST_MILLIS, storedPhoto(photo)?.record?.deletedAt)
        assertTrue(repository.undo(undo))
        assertNull(stored(id)?.record?.deletedAt)
        assertNull(storedPhoto(photo)?.record?.deletedAt)
    }

    @Test
    fun deletingADeletedMealDoesNothing() = runBlocking {
        val id = phone.meal()
        checkNotNull(repository.deleteMeal(id))

        assertNull(repository.deleteMeal(id))
        assertNull(repository.deleteMeal("00000000-0000-4000-8000-0000000000ee"))
    }

    @Test
    fun undoActsOnlyOnRecordsThatDidNotChangeSince() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        val undo = checkNotNull(repository.deleteMeal(id))
        // A restore brings the meal back meanwhile, and it is deleted again: its change number moves.
        mealWriter.restore(id)
        mealWriter.markDeleted(id)

        assertFalse(repository.undo(undo))

        assertNotNull("The meal stays as it is", stored(id)?.record?.deletedAt)
        assertNotNull("A photo comes back only while its meal is shown", storedPhoto(photo.id)?.record?.deletedAt)
    }

    @Test
    fun aPhotoThatComesBackToAMealThatStayedRaisesItsPhotoChanges() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        val undo = checkNotNull(repository.deleteMeal(id))
        // Sync brings the meal back meanwhile, with a later edit; its photo stays deleted.
        mealWriter.restore(id)
        phone.clock.advanceBy(60_000)

        assertTrue(repository.undo(undo))

        assertNull(storedPhoto(photo.id)?.record?.deletedAt)
        assertEquals(2, stored(id)?.photoChanges)
        assertEquals(stored(id)?.record?.updatedAt, storedPhoto(photo.id)?.record?.updatedAt)
    }

    @Test
    fun whenAnUndoEndsTheRecordsThatAreStillDeletedAreWipedAndTheirStreamsRemoved() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        val undo = checkNotNull(repository.deleteMeal(id))
        var wipedInside = false

        repository.wipe(undo) { wipedInside = true }

        assertTrue(wipedInside)
        assertTrue(MealRules.isWiped(checkNotNull(stored(id))))
        assertTrue(MealRules.isWiped(checkNotNull(storedPhoto(photo.id))))
        assertFalse(phone.store.has(photo.id))
        assertFalse("Undo cannot bring a wiped meal back", repository.undo(undo))
    }

    @Test
    fun aRecordThatAnUndoBroughtBackIsNotWiped() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        val undo = checkNotNull(repository.deleteMeal(id))
        assertTrue(repository.undo(undo))

        repository.wipe(undo)

        assertEquals("Khachapuri", stored(id)?.name)
        assertNull(stored(id)?.record?.deletedAt)
        assertEquals(2_400L, storedPhoto(photo.id)?.size)
        assertTrue(phone.store.has(photo.id))
    }

    @Test
    fun aPhotoThatSyncBroughtToTheDeletedMealGoesWithTheMealsTimeWhenItsUndoEnds() = runBlocking {
        val id = phone.meal()
        val undo = checkNotNull(repository.deleteMeal(id))
        val deletedAt = checkNotNull(stored(id)?.record?.deletedAt)
        // ADR 0046: sync brings a photo of the meal, made on another phone before the delete reached it.
        val brought = broughtPhoto(id, deletedAt - 5_000)
        val later = broughtPhoto(id, deletedAt, number = 0xb1)

        repository.wipe(undo)

        val photo = checkNotNull(storedPhoto(brought))
        assertEquals("The meal's time, not now", deletedAt, photo.record.deletedAt)
        assertTrue(MealRules.isWiped(photo))
        assertFalse(phone.store.has(brought))
        assertNull("A photo with the meal's time or a later one stays", storedPhoto(later)?.record?.deletedAt)
        assertTrue(phone.store.has(later))
    }

    @Test
    fun theSweepWipesDeletesThePhotosOfWipedMealsWithTheirTimeAndRemovesTheStreamsNoPhotoNeeds() = runBlocking {
        val kept = phone.newPhoto()
        val shown = phone.meal("Kept", photos = listOf(kept))
        val ofGone = phone.newPhoto()
        val gone = phone.meal("Gone", photos = listOf(ofGone))
        // Meals stopped between the delete of the meal and the wipe: the photos of a meal that a restore
        // deleted stay shown, and the meal keeps its content.
        mealWriter.markDeleted(gone)
        val stray = phone.store.stream("00000000-0000-4000-8000-0000000000ff").apply { writeBytes(ByteArray(3)) }
        val part = phone.store.part("00000000-0000-4000-8000-0000000000fe").apply { writeBytes(ByteArray(3)) }

        assertTrue(repository.sweep(NoUndo))

        val meal = checkNotNull(stored(gone))
        assertTrue(MealRules.isWiped(meal))
        val photo = checkNotNull(storedPhoto(ofGone.id))
        assertEquals("The meal's time, not now", meal.record.updatedAt, photo.record.deletedAt)
        assertTrue(MealRules.isWiped(photo))
        assertFalse(phone.store.has(ofGone.id))
        assertFalse(stray.exists())
        assertFalse(part.exists())
        assertTrue(phone.store.has(kept.id))
        assertEquals("Kept", stored(shown)?.name)
        assertTrue("A second sweep finds nothing to do", repository.sweep(NoUndo))
    }

    @Test
    fun theSweepLeavesAloneTheRecordsOfTheUndoThatIsOpen() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        val undo = checkNotNull(repository.deleteMeal(id))
        val open = object : UndoTurns {
            override suspend fun <T> inTurn(action: suspend (openUndo: Set<String>) -> T): T = action(undo.ids)
        }

        repository.sweep(open)

        assertEquals("Khachapuri", stored(id)?.name)
        assertEquals(2_400L, storedPhoto(photo.id)?.size)
        assertTrue(phone.store.has(photo.id))
        assertTrue(repository.undo(undo))
    }

    @Test
    fun theSweepKeepsTheStreamsOfNewPhotosAndOfAPhotoBeingMade() = runBlocking {
        val new = phone.newPhoto()
        val making = repository.reserveFileId()
        val part = phone.store.part(making).apply { writeBytes(ByteArray(3)) }

        repository.sweep(NoUndo)

        assertTrue(phone.store.has(new.id))
        assertTrue(part.exists())
        repository.releaseFileId(making)
        repository.dropNewPhotos(listOf(new))
        repository.sweep(NoUndo)
        assertFalse(part.exists())
    }

    @Test
    fun droppedNewPhotosLoseTheirStreamsAndTheirReservations() = runBlocking {
        val first = phone.newPhoto()
        val second = phone.newPhoto()

        repository.dropNewPhotos(listOf(first, second))

        assertFalse(phone.store.has(first.id))
        assertFalse(phone.store.has(second.id))
        assertFalse(repository.hasNewFiles())
        assertNull(repository.wrappedKeyOf(first.id))
    }

    @Test
    fun theKeyOfAPhotoIsReadFromItsRecordOrFromTheNewPhotosOfTheForm() = runBlocking {
        val saved = phone.newPhoto()
        val id = phone.meal(photos = listOf(saved))
        val new = phone.newPhoto()

        assertArrayEquals(Phone.WRAPPED_KEY, repository.wrappedKeyOf(saved.id))
        assertArrayEquals(Phone.WRAPPED_KEY, repository.wrappedKeyOf(new.id))
        checkNotNull(repository.deleteMeal(id))
        assertNull("A deleted photo is not opened", repository.wrappedKeyOf(saved.id))
    }

    @Test
    fun aDayShowsItsShownMealsInTheOrderOfTheDayEachWithItsPhotosInPhotoOrder() = runBlocking {
        val dinner = phone.meal("Dinner", minute = 19 * 60)
        val breakfast = phone.meal("Breakfast", minute = 8 * 60)
        val photos = listOf(phone.newPhoto(), phone.newPhoto())
        val tea = phone.meal("Tea", minute = 8 * 60, photos = photos)
        val gone = phone.meal("Gone", minute = 10 * 60).also { checkNotNull(repository.deleteMeal(it)) }
        phone.meal("Yesterday", day = DEC_16.minusDays(1))

        val rows = repository.day(DEC_16).first().getOrThrow()

        assertEquals("Same time: the one made first comes first", listOf(breakfast, tea, dinner), rows.map { it.meal.id })
        assertEquals(photos.map { it.id }, rows[1].photos.map { it.id })
        assertTrue(rows.none { it.meal.id == gone })
        assertEquals(MealKind.DINNER, rows[2].meal.kind)
        assertEquals(DEC_16, rows[2].meal.day)
    }

    @Test
    fun historyCountsTheShownMealsAndPhotosOfEachDayNewestFirst() = runBlocking {
        val photo = phone.newPhoto()
        phone.meal("Soup", day = DEC_16.minusDays(2), photos = listOf(photo))
        phone.meal("Tea", day = DEC_16.minusDays(2))
        phone.meal("Khachapuri")
        phone.meal("Gone", day = DEC_16.minusDays(1), photos = listOf(phone.newPhoto())).also { checkNotNull(repository.deleteMeal(it)) }

        val days = repository.history().first().getOrThrow()

        assertEquals(listOf(DaySummary(DEC_16, 1, 0), DaySummary(DEC_16.minusDays(2), 2, 1)), days)
        assertEquals(photo.id, repository.firstPhotoOn(DEC_16.minusDays(2))?.id)
        assertNull(repository.firstPhotoOn(DEC_16))
        assertNull(repository.firstPhotoOn(DEC_16.minusDays(1)))
    }

    @Test
    fun theFirstPhotoOfADayIsTheFirstOfItsFirstMealThatHasOne() = runBlocking {
        phone.meal("Breakfast", minute = 8 * 60)
        val first = phone.newPhoto()
        phone.meal("Lunch", minute = 13 * 60, photos = listOf(first, phone.newPhoto()))
        phone.meal("Dinner", minute = 19 * 60, photos = listOf(phone.newPhoto()))

        assertEquals(first.id, repository.firstPhotoOn(DEC_16)?.id)
    }

    @Test
    fun theReadsLeaveDeletedRecordsOut() = runBlocking {
        val photo = phone.newPhoto(2_400)
        val shown = phone.meal("Shown", photos = listOf(photo))
        val gone = phone.meal("Gone", photos = listOf(phone.newPhoto(9_000))).also { checkNotNull(repository.deleteMeal(it)) }

        assertNull(repository.findMeal(gone))
        assertNull(repository.meal(gone).first().getOrThrow())
        assertEquals("Shown", repository.meal(shown).first().getOrThrow()?.name)
        assertEquals(1, repository.shownMealCount())
        assertEquals(listOf(photo.id), repository.shownPhotosOf(shown).map { it.id })
        assertEquals(emptyList<Photo>(), repository.shownPhotosOf(gone))
        assertEquals(1, repository.totals().first().getOrThrow().count)
        assertEquals(2_400L, repository.totals().first().getOrThrow().bytes)
        assertEquals(2_400L, repository.shownBytes())
    }

    @Test
    fun aPhotoWhoseMealHasNotComeIsNotCounted() = runBlocking {
        // Sync can bring a photo before its meal.
        broughtPhoto("00000000-0000-4000-8000-0000000000aa", phone.clock.nowMillis)

        assertEquals(0, repository.totals().first().getOrThrow().count)
        assertEquals(0L, repository.shownBytes())
    }

    @Test
    fun aWriteTheDatabaseRefusesChangesNothing() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal("Khachapuri", photos = listOf(photo))
        val new = phone.newPhoto()
        phone.database.refuseWritesTo("photo")

        assertThrows(SQLException::class.java) { runBlocking { repository.addMeal(NewMeal(MealKind.SNACK, "Nuts", DayTime(DEC_16, 600), "", listOf(new))) } }
        assertThrows(SQLException::class.java) { runBlocking { repository.saveMeal(id, MealChanges(name = "Soup", newPhotos = listOf(new))) } }
        assertThrows(SQLException::class.java) { runBlocking { repository.deleteMeal(id) } }

        phone.database.acceptWritesTo("photo")
        assertEquals("The meal rolled back with its photos", 1, repository.shownMealCount())
        assertEquals("Khachapuri", stored(id)?.name)
        assertNull(stored(id)?.record?.deletedAt)
        assertNull(storedPhoto(photo.id)?.record?.deletedAt)
        assertTrue("The new photo waits for the next Save", repository.hasNewFiles())
        assertArrayEquals(Phone.WRAPPED_KEY, repository.wrappedKeyOf(new.id))
    }

    @Test
    fun undoIsOneTransactionSoARefusedWriteLeavesNothingHalfDone() = runBlocking {
        val photo = phone.newPhoto()
        val id = phone.meal(photos = listOf(photo))
        val undo = checkNotNull(repository.deleteMeal(id))
        val deleted = stored(id) to storedPhoto(photo.id)
        phone.database.refuseWritesTo("photo")

        assertThrows(SQLException::class.java) { runBlocking { repository.undo(undo) } }

        assertEquals("The meal did not come back alone", deleted, stored(id) to storedPhoto(photo.id))
        phone.database.acceptWritesTo("photo")
        assertTrue("The Undo still counts", repository.undo(undo))
    }

    @Test
    fun everyWriteThatWritesPokesOnceItIsWritten() = runBlocking {
        var pokes = 0
        val poking = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = { true }, changed = { pokes++ })

        val id = poking.addMeal(NewMeal(MealKind.LUNCH, "Soup", DayTime(DEC_16, 600), ""))
        assertEquals(1, pokes)
        poking.saveMeal(id, MealChanges(name = "Soup"))
        assertEquals("Nothing changed", 1, pokes)
        poking.saveMeal(id, MealChanges(name = "Khinkali"))
        assertEquals(2, pokes)
        val undo = checkNotNull(poking.deleteMeal(id))
        assertEquals(3, pokes)
        assertTrue(poking.undo(undo))
        assertEquals(4, pokes)
        val again = checkNotNull(poking.deleteMeal(id))
        poking.wipe(again)
        assertEquals(6, pokes)
        assertTrue(poking.sweep(NoUndo))
        assertEquals("The sweep found nothing to write", 6, pokes)
    }

    @Test
    fun aCheckpointThatCannotFinishIsTriedAgainShortlyWithoutKeepingTheCallerWaiting() = runBlocking {
        val results = ArrayDeque(listOf(false, false, true))
        val pauses = mutableListOf<Long>()
        val retrying = MealsRepository(
            phone.database,
            phone.clock,
            phone.ids,
            phone.store,
            CoroutineScope(Dispatchers.Unconfined),
            checkpoint = { results.removeFirst() },
            wait = { pauses += it },
        )

        assertFalse("The first try did not finish", retrying.sweep(NoUndo))

        assertEquals(listOf(1_000L, 5_000L), pauses)
        assertTrue("It finished at the third try", results.isEmpty())
    }

    @Test
    fun aSweepTheDatabaseRefusesStillCheckpoints() = runBlocking {
        var checkpoints = 0
        val sweeping = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = { checkpoints++; true })
        val gone = phone.meal("Gone")
        mealWriter.markDeleted(gone)
        phone.database.refuseWritesTo("meal")

        assertThrows(SQLException::class.java) { runBlocking { sweeping.sweep(NoUndo) } }

        phone.database.acceptWritesTo("meal")
        assertEquals("It checkpoints at every start", 1, checkpoints)
        assertEquals("Gone", stored(gone)?.name)
    }

    /** The write-ahead file holds what was wiped until it is checkpointed. */
    @Test
    fun aWipeIsCheckpointedAlsoIfTheReadBeforeItsStreamsGoFails() = runBlocking {
        var checkpoints = 0
        val failing = MealsRepository(phone.database, phone.clock, phone.ids, phone.store, checkpoint = { checkpoints++; true }, changed = {
            // The poke comes after the wipe: then the read of the photos to keep fails.
            phone.database.refuseReadsOf("photo")
        })
        val gone = phone.meal("Gone")
        mealWriter.markDeleted(gone)

        assertThrows(SQLException::class.java) { runBlocking { failing.sweep(NoUndo) } }

        assertEquals("It was wiped", "", stored(gone)?.name)
        assertEquals("At every start, before a backup and after a restore", 1, checkpoints)
        assertThrows(SQLException::class.java) { runBlocking { failing.tidyAfterSync() } }
        assertEquals("After a page of sync", 2, checkpoints)
    }

    /** The move of the file keys reads them so, a page at a time, and leaves out those of an open Undo itself. */
    @Test
    fun theKeysOfTheMoveComeInTheOrderOfTheirPhotosWithoutThoseOfWipedOnes() = runBlocking {
        val shown = phone.newPhoto()
        phone.meal(photos = listOf(shown))
        val ofUndo = phone.newPhoto()
        checkNotNull(repository.deleteMeal(phone.meal(photos = listOf(ofUndo))))
        val wiped = phone.newPhoto()
        repository.wipe(checkNotNull(repository.deleteMeal(phone.meal(photos = listOf(wiped)))))
        val inOrder = listOf(shown.id, ofUndo.id).sorted()

        val found = repository.fileKeysAfter("", limit = 10)

        assertEquals(inOrder, found.map { it.id })
        found.forEach { assertArrayEquals(Phone.WRAPPED_KEY, it.wrappedKey) }
        assertEquals(inOrder.take(1), repository.fileKeysAfter("", limit = 1).map { it.id })
        assertEquals(inOrder.drop(1), repository.fileKeysAfter(inOrder.first(), limit = 10).map { it.id })
    }

    @Test
    fun aKeySealedAgainKeepsTheTimeOfItsPhoto() = runBlocking {
        val photo = phone.newPhoto()
        phone.meal(photos = listOf(photo))
        val before = checkNotNull(storedPhoto(photo.id))
        phone.clock.advanceBy(60_000)
        val sealed = Phone.WRAPPED_KEY.copyOf().also { it[10] = 99 }

        assertTrue(repository.sealAgain(photo.id, { true }, { true }) { _, _ -> sealed })

        val after = checkNotNull(storedPhoto(photo.id))
        assertArrayEquals(sealed, after.wrappedKey)
        assertEquals(before.record.updatedAt, after.record.updatedAt)
        assertTrue(repository.sealAgain(photo.id, { true }, { false }) { _, _ -> error("A key that needs no new seal is left as it is") })
        assertEquals(after, storedPhoto(photo.id))
    }

    @Test
    fun noKeyIsLookedAtOnceTheMoveMayNotGoOn() = runBlocking {
        val photo = phone.newPhoto()
        phone.meal(photos = listOf(photo))
        val before = storedPhoto(photo.id)

        assertFalse(repository.sealAgain(photo.id, { false }, { error("No key is looked at") }) { _, _ -> error("No key is opened") })

        assertEquals(before, storedPhoto(photo.id))
    }

    @Test
    fun aMealOfAnyDayCanBeWritten() = runBlocking {
        val first = phone.meal("First", day = LocalDate.of(1970, 1, 1), minute = 0)
        val last = phone.meal("Last", day = LocalDate.of(9999, 12, 31), minute = 1_439)

        assertEquals(0, stored(first)?.day)
        assertEquals(MealDays.RANGE.last, stored(last)?.day)
    }
}
