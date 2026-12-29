package app.shkriuss.feature.repairs

import android.database.SQLException
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.money.Money
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.ThingEntity
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What each action writes, refuses and leaves alone
 * (docs/apps/repairs/spec.md, "The entry form", rule 6, "Log it",
 * "Deleting and the wipe" and "When things go wrong"). The files of the
 * photos have [PhotoFilesTest].
 */
@RunWith(RobolectricTestRunner::class)
class RepairsRepositoryTest {
    private val repairs = TestRepairs()
    private val repository = repairs.repository
    private val full = content(
        thing = idNumber(900), title = "Oil change", kind = EntryKind.SERVICE, day = TODAY.minusDays(3), cost = gel(18_000), note = "5W-30\nfilter", next = NEXT_YEAR,
    )

    @After
    fun close() = repairs.close()

    private fun undo(undo: Undo) = runBlocking { repository.undo(undo) }

    private fun wipe(undo: Undo) = runBlocking { repository.wipe(undo) }

    private fun deleteEntry(id: String): Undo = runBlocking { checkNotNull(repository.deleteEntry(id)) }

    private fun deleteThing(id: String, vararg counted: String): Undo = runBlocking { checkNotNull(repository.deleteThing(id, counted.toSet())) }

    private fun isShown(id: String) = repairs.entry(id) != null

    // Things

    @Test
    fun aThingIsAddedAndGetsANewName() = runBlocking {
        val id = repairs.addThing("Car")
        assertEquals(ThingEntity(RecordFields(id, NOON, NOON, null), 1, "Car"), repairs.thingRow(id))
        assertEquals(listOf("changed"), repairs.doneSince())

        repairs.clock.advanceBy(5)
        assertEquals(Written.WRITTEN, repository.renameThing(id, "Old car"))
        assertEquals(ThingEntity(RecordFields(id, NOON, NOON + 5, null), 2, "Old car"), repairs.thingRow(id))
        assertEquals(listOf("changed"), repairs.doneSince())

        assertEquals("The same name", Written.NOTHING, repository.renameThing(id, "Old car"))
        assertEquals(2, repairs.thingRow(id).changeNumber)
        assertEquals(Written.GONE, repository.renameThing(idNumber(77), "Boat"))
        deleteThing(id)
        assertEquals(Written.GONE, repository.renameThing(id, "Boat"))
        assertEquals("Only the delete changed something", listOf("changed"), repairs.doneSince())
    }

    @Test
    fun theLast200ThingIsAddedAndNoOther() = runBlocking {
        repeat(200) { repairs.addThing("Thing $it") }
        assertNull(repository.addThing("One more"))
        assertEquals(200, repairs.database.things().shownCount())
        val some = repairs.database.things().shown().first().record.id
        val undo = deleteThing(some)
        assertNotNull("A deleted one does not count", repository.addThing("One more"))
        undo(undo)
        assertEquals("An Undo always brings back what its delete took", 201, repairs.database.things().shownCount())
    }

    // Entries

    @Test
    fun aNewEntryIsStoredWithAllThatItHolds() {
        val id = repairs.add(full)
        assertEquals(
            EntryEntity(
                RecordFields(id, NOON, NOON, null), 1, idNumber(900), kind = 1, title = "Oil change", day = full.day.toEpochDay().toInt(), costMinor = 18_000,
                currency = "GEL", note = "5W-30\nfilter", photoChanges = 0, nextDay = 21_176, nextMinute = 540,
            ),
            repairs.entryRow(id),
        )
        assertEquals(Entry(id, full, emptyList()), repairs.entry(id))
        assertEquals("With no photo, the file is not cut", listOf("changed"), repairs.doneSince())
        val plain = repairs.add()
        assertEquals(content(), repairs.entry(plain)?.content)
        repairs.entryRow(plain).run { assertEquals(listOf(null, "", null, null), listOf(costMinor, currency, nextDay, nextMinute)) }
    }

    @Test
    fun aSaveWritesOnlyWhatChangedSoWhatSyncBroughtMeanwhileStays() {
        val id = repairs.add(full)
        val row = repairs.entryRow(id)
        repairs.take(
            repairs.database.entries(),
            row.copy(record = row.record.after(10), title = "Oil and filter", costMinor = 9_900, currency = "EUR", nextDay = 21_000, note = "From the other phone"),
        )
        assertEquals(Written.WRITTEN, repairs.change(id, EntryChanges(kind = To(EntryKind.REPAIR))))
        assertEquals(
            full.copy(kind = EntryKind.REPAIR, title = "Oil and filter", cost = Money(9_900, "EUR"), next = nextOneOf(21_000, 540), note = "From the other phone"),
            repairs.entry(id)?.content,
        )
        assertTrue("Later than what sync brought", repairs.entryRow(id).record.updatedAt > row.record.updatedAt + 10)
    }

    @Test
    fun eachFieldChangesAlone() {
        val id = repairs.add(full)
        var now = full
        fun check(changes: EntryChanges, then: EntryContent) {
            assertEquals(Written.WRITTEN, repairs.change(id, changes))
            assertEquals(then, repairs.entry(id)?.content)
            now = then
        }
        check(EntryChanges(thingId = To(OTHER)), now.copy(thingId = OTHER))
        check(EntryChanges(title = To("Tyres")), now.copy(title = "Tyres"))
        check(EntryChanges(day = To(TODAY)), now.copy(day = TODAY))
        check(EntryChanges(cost = To(null)), now.copy(cost = null))
        check(EntryChanges(cost = To(Money(5, "JPY"))), now.copy(cost = Money(5, "JPY")))
        check(EntryChanges(note = To("")), now.copy(note = ""))
        check(EntryChanges(next = To(null)), now.copy(next = null))
        check(EntryChanges(next = To(NextOne(TODAY, 1_439))), now.copy(next = NextOne(TODAY, 1_439)))
    }

    @Test
    fun aSaveOfTheSameValuesWritesNothing() {
        val id = repairs.add(full)
        val row = repairs.entryRow(id)
        repairs.doneSince()
        assertEquals(Written.NOTHING, repairs.change(id, EntryChanges(title = To("Oil change"), cost = To(gel(18_000)), next = To(NEXT_YEAR))))
        assertEquals(row, repairs.entryRow(id))
        assertEquals(emptyList<String>(), repairs.doneSince())
    }

    @Test
    fun aSaveOfADeletedEntryWritesNothing() {
        val id = repairs.add(full)
        deleteEntry(id)
        val photo = repairs.newPhoto()
        repairs.doneSince()
        assertEquals(Written.GONE, repairs.change(id, EntryChanges(title = To("Tyres"), photos = PhotoChanges(new = listOf(photo)))))
        assertEquals("Oil change", repairs.entryRow(id).title)
        assertNull(runBlocking { repairs.database.photos().find(photo.id) })
        assertEquals(emptyList<String>(), repairs.doneSince())
        assertEquals(Written.GONE, repairs.change(idNumber(88), EntryChanges(title = To("Tyres"))))
    }

    @Test
    fun noValueOutsideItsLimitsIsWritten() {
        val id = repairs.add()
        listOf(
            EntryChanges(title = To(" Oil")),
            EntryChanges(note = To("a\n")),
            EntryChanges(cost = To(gel(0))),
            EntryChanges(thingId = To("car")),
            EntryChanges(next = To(NextOne(TODAY, 1_440))),
            EntryChanges(day = To(EntryDays.FIRST.minusDays(1))),
        ).forEach { assertThrows(IllegalArgumentException::class.java) { repairs.change(id, it) } }
        assertThrows(IllegalArgumentException::class.java) { repairs.add(content(title = "")) }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.addThing("") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.renameThing(repairs.addThing("Car"), "a\nb") } }
        assertEquals(content(), repairs.entry(id)?.content)
    }

    @Test
    fun theLast20000thEntryIsAddedAndNoOther() = runBlocking {
        val id = repairs.add()
        repairs.sql(
            "WITH RECURSIVE n(i) AS (SELECT 2 UNION ALL SELECT i + 1 FROM n WHERE i < 19999) " +
                "INSERT INTO entry (id, createdAt, updatedAt, changeNumber, thingId, kind, title, day, currency, note, photoChanges) " +
                "SELECT printf('10000000-0000-4000-8000-%012x', i), 1, 1, 1000000 + i, '', 0, 'a', 0, '', '', 0 FROM n",
        )
        assertFalse("19,999 are shown", repository.isFull())
        repairs.add()
        assertTrue(repository.isFull())
        val photo = repairs.newPhoto()
        val refused = repository.newEntryId()
        assertFalse(repository.addEntry(refused, content(next = null), listOf(photo), LoggedEntry(id, NEXT_YEAR)))
        assertNull(repairs.database.entries().find(refused))
        assertTrue("The photo stays with the form", photo.id in repairs.streams() && repository.files.hasNewFiles())
        val undo = deleteEntry(id)
        assertFalse(repository.isFull())
        repairs.add()
        undo(undo)
        assertEquals("An Undo always brings back", 20_001, repairs.database.entries().shownCount())
    }

    // Log it

    @Test
    fun loggingTakesTheNextOneOfTheOldEntryInOneTransaction() {
        val old = repairs.add(full)
        val before = repairs.entryRow(old)
        repairs.doneSince()
        val new = repairs.add(content(full.thingId), logged = LoggedEntry(old, NEXT_YEAR))
        assertEquals(full.copy(next = null), repairs.entry(old)?.content)
        assertTrue(repairs.entryRow(old).record.updatedAt > before.record.updatedAt)
        assertEquals(content(full.thingId), repairs.entry(new)?.content)
        assertEquals("One action", listOf("changed"), repairs.doneSince())
    }

    /** What the reminders follow. The rest of an entry moves nothing. */
    @Test
    fun eachWriteTellsWhichNextOnesItMoved() {
        val otherDay = NEXT_YEAR.copy(day = NEXT_YEAR.day.plusDays(1))
        fun moved() = repairs.moves.toList().also { repairs.moves.clear() }
        fun next(to: NextOne?) = EntryChanges(next = To(to))

        val car = repairs.addThing("Car")
        val plain = repairs.add(content(car))
        assertEquals("No next one", emptyList<Any>(), moved())
        val first = repairs.add(content(car, next = NEXT_YEAR))
        assertEquals(listOf(mapOf(first to NEXT_YEAR)), moved())
        val second = repairs.add(content(car, next = otherDay), logged = LoggedEntry(first, NEXT_YEAR))
        assertEquals("Log it", listOf(mapOf(second to otherDay, first to null)), moved())

        repairs.change(plain, next(NEXT_YEAR))
        assertEquals(listOf(mapOf(plain to NEXT_YEAR)), moved())
        repairs.change(plain, EntryChanges(title = To("Tyres"), next = To(NEXT_YEAR)))
        assertEquals("The same", emptyList<Any>(), moved())
        repairs.change(plain, next(NEXT_YEAR.copy(minute = 1)))
        assertEquals("Another time", listOf(mapOf(plain to NEXT_YEAR.copy(minute = 1))), moved())

        val undo = deleteThing(car, plain, first, second)
        assertEquals("The one without a next one is not named", listOf(mapOf(plain to null, second to null)), moved())
        undo(undo)
        assertEquals(listOf(mapOf(plain to NEXT_YEAR.copy(minute = 1), second to otherDay)), moved())
        repairs.change(plain, next(null))
        assertEquals(listOf(mapOf(plain to null)), moved())
        undo(deleteEntry(plain))
        wipe(deleteEntry(first))
        runBlocking { repository.sweep() }
        assertEquals("Nothing to follow", emptyList<Any>(), moved())
    }

    @Test
    fun loggingLeavesANextOneThatIsAnotherByThen() {
        val moved = repairs.add(full)
        repairs.change(moved, EntryChanges(next = To(NEXT_YEAR.copy(minute = 541))))
        repairs.add(logged = LoggedEntry(moved, NEXT_YEAR))
        assertEquals(NEXT_YEAR.copy(minute = 541), repairs.entry(moved)?.content?.next)

        val otherDay = repairs.add(full.copy(next = NEXT_YEAR.copy(day = TODAY)))
        repairs.add(logged = LoggedEntry(otherDay, NEXT_YEAR))
        assertEquals(TODAY, repairs.entry(otherDay)?.content?.next?.day)
    }

    @Test
    fun loggingFromAnEntryThatIsDeletedOrWipedOrNotHereOnlyAddsTheNewOne() {
        val old = repairs.add(full)
        val undo = deleteEntry(old)
        val deleted = repairs.entryRow(old)
        assertTrue(isShown(repairs.add(logged = LoggedEntry(old, NEXT_YEAR))))
        assertEquals(deleted, repairs.entryRow(old))
        wipe(undo)
        val wiped = repairs.entryRow(old)
        assertTrue(isShown(repairs.add(logged = LoggedEntry(old, NEXT_YEAR))))
        assertEquals(wiped, repairs.entryRow(old))
        assertTrue(isShown(repairs.add(logged = LoggedEntry(idNumber(99), NEXT_YEAR))))
    }

    @Test
    fun twoSavesFromOneNextOneTakeItOnce() {
        val old = repairs.add(full)
        repeat(2) { assertTrue(isShown(repairs.add(logged = LoggedEntry(old, NEXT_YEAR)))) }
        assertNull(repairs.entry(old)?.content?.next)
        assertEquals("Written once", 3L, repairs.entryRow(old).changeNumber)
    }

    @Test
    fun aRefusedSaveFromLogItWritesNeitherEntry() {
        val old = repairs.add(full)
        val before = repairs.entryRow(old)
        repairs.sql("CREATE TRIGGER full BEFORE UPDATE ON entry BEGIN SELECT RAISE(ABORT, 'full'); END")
        val id = repository.newEntryId()
        repairs.doneSince()
        assertThrows(SQLException::class.java) { runBlocking { repository.addEntry(id, content(), logged = LoggedEntry(old, NEXT_YEAR)) } }
        assertEquals(before, repairs.entryRow(old))
        assertFalse(isShown(id))
        assertEquals(emptyList<String>(), repairs.doneSince())
    }

    // Photos

    @Test
    fun photosAreStoredWithTheTimeOfTheirEntryInTheOrderTheyWereMade() {
        val made = List(3) { repairs.newPhoto(size = 1_000L + it) }
        repairs.doneSince()
        val id = repairs.add(photos = made)
        assertEquals(made.map { Photo(it.id, it.size) }, repairs.entry(id)?.photos)
        made.forEachIndexed { at, photo ->
            assertEquals(PhotoEntity(RecordFields(photo.id, NOON, NOON, null), 2L + at, id, at, photo.size, SOME_KEY), repairs.photoRow(photo.id))
        }
        assertEquals(1, repairs.entryRow(id).photoChanges)
        assertEquals("New photos are flushed to storage at once", listOf("changed", "cut"), repairs.doneSince())
        assertFalse(repository.files.hasNewFiles())
    }

    /** They all have one time, and their random `id`s say nothing about the order. */
    @Test
    fun photosOfOneSaveKeepTheirOrderWhateverTheirIdsAre() {
        val (first, second, third) = List(3) { repairs.newPhoto() }
        val picked = listOf(third, first, second)
        val id = repairs.add(photos = picked)
        assertEquals(picked.map { it.id }, repairs.entry(id)?.photos?.map { it.id })
        assertEquals(picked.map { it.id }, runBlocking { repository.currentThing(OTHER) }.photos[id]?.map { it.id })
    }

    @Test
    fun aSaveAddsAndRemovesPhotosAndTheEntryIsNeverOlder() {
        val (first, second) = List(2) { repairs.newPhoto() }
        val id = repairs.add(photos = listOf(first, second))
        // A photo that another phone wrote an hour later.
        repairs.photoRow(second.id).let { repairs.take(repairs.database.photos(), it.copy(record = it.record.after(3_600_000))) }
        repairs.clock.advanceBy(1_000)
        val third = repairs.newPhoto()
        assertEquals(Written.WRITTEN, repairs.change(id, EntryChanges(photos = PhotoChanges(new = listOf(third), removed = setOf(second.id)))))

        val entry = repairs.entryRow(id)
        assertEquals("Later than the photo that went", NOON + 3_600_001, entry.record.updatedAt)
        assertEquals(2, entry.photoChanges)
        assertEquals(listOf(first.id, third.id), repairs.entry(id)?.photos?.map { it.id })
        assertEquals(entry.record.updatedAt, repairs.photoRow(third.id).record.updatedAt)
        val gone = repairs.photoRow(second.id)
        assertEquals("Wiped at once, with the time of the entry", RepairsRules.wiped(gone), gone)
        assertEquals(listOf(entry.record.updatedAt, entry.record.updatedAt), listOf(gone.record.updatedAt, gone.record.deletedAt))
        assertEquals(setOf(first.id, third.id), repairs.streams())
    }

    /** The user may delete the originals once the Save is done, so its photos must survive a phone that dies then. */
    @Test
    fun eachSaveTellsSyncAndNewPhotosAreFlushedToStorage() {
        val (first, second) = List(2) { repairs.newPhoto() }
        val id = repairs.add(photos = listOf(first))
        repairs.doneSince()
        repairs.change(id, EntryChanges(title = To("Brakes")))
        assertEquals(listOf("changed"), repairs.doneSince())
        repairs.change(id, EntryChanges(photos = PhotoChanges(new = listOf(second))))
        assertEquals(listOf("changed", "cut"), repairs.doneSince())
        repairs.change(id, EntryChanges(photos = PhotoChanges(removed = setOf(first.id))))
        assertEquals("The Save, and the wipe after it", listOf("changed", "changed", "cut"), repairs.doneSince())
    }

    /** ADR 0046: with a time of its own, a photo could come back alone on another phone, or go alone. */
    @Test
    fun photosAlwaysGetTheTimeOfTheirEntryAlsoWhenOneOfThemIsLater() {
        val own = List(2) { repairs.newPhoto() }
        val id = repairs.add(photos = own)
        fun secondIsLater() = repairs.photoRow(own[1].id).let { repairs.take(repairs.database.photos(), it.copy(record = it.record.after(9_000))) }
        fun checkTimes() {
            val time = repairs.entryRow(id).record.updatedAt
            assertEquals(listOf(time, time), own.map { repairs.photoRow(it.id).record.updatedAt })
        }
        secondIsLater()
        val undo = deleteEntry(id)
        assertEquals(NOON + 9_001, repairs.entryRow(id).record.deletedAt)
        checkTimes()
        undo(undo)
        checkTimes()
        secondIsLater()
        repairs.change(id, EntryChanges(photos = PhotoChanges(removed = own.map { it.id }.toSet())))
        checkTimes()
    }

    /** No later time could be stored, backed up or synced. */
    @Test
    fun aPhotoWithTheLastTimeOfAllCanBeDeletedAndComesBack() {
        val photo = repairs.newPhoto()
        val id = repairs.add(photos = listOf(photo))
        repairs.photoRow(photo.id).let { repairs.take(repairs.database.photos(), it.copy(record = it.record.after(RecordTimes.LAST_MILLIS - NOON))) }
        val undo = deleteEntry(id)
        assertEquals(RecordTimes.LAST_MILLIS, repairs.entryRow(id).record.deletedAt)
        assertEquals(RecordTimes.LAST_MILLIS, repairs.photoRow(photo.id).record.deletedAt)
        undo(undo)
        assertEquals(1, repairs.entry(id)?.photos?.size)
        assertEquals(RecordTimes.LAST_MILLIS, repairs.entryRow(id).record.updatedAt)
    }

    @Test
    fun aPhotoThatSyncAddedMeanwhileStays() {
        val own = repairs.newPhoto()
        val id = repairs.add(photos = listOf(own))
        val fromSync = PhotoEntity(RecordFields(idNumber(500), NOON + 1, NOON + 1, null), 0, id, 0, 1_000, SOME_KEY)
        repairs.take(repairs.database.photos(), fromSync)
        repairs.change(id, EntryChanges(photos = PhotoChanges(removed = setOf(own.id))))
        assertEquals(listOf(idNumber(500)), repairs.entry(id)?.photos?.map { it.id })
    }

    @Test
    fun removingAPhotoThatIsGoneAlreadyIsNoChange() {
        val photo = repairs.newPhoto()
        val id = repairs.add(photos = listOf(photo))
        val changes = EntryChanges(photos = PhotoChanges(removed = setOf(photo.id)))
        assertEquals(Written.WRITTEN, repairs.change(id, changes))
        assertEquals(Written.NOTHING, repairs.change(id, changes))
        assertEquals(2, repairs.entryRow(id).photoChanges)
    }

    @Test
    fun aRefusedPhotoLeavesTheWholeEntryUnwritten() {
        val photo = repairs.newPhoto()
        val id = repository.newEntryId()
        repairs.refuseWrites("photo")
        assertThrows(SQLException::class.java) { runBlocking { repository.addEntry(id, content(), listOf(photo)) } }
        assertFalse(isShown(id))
        repairs.acceptWrites("photo")
        assertTrue("The form tries it again, under a new id", photo.id in repairs.streams())
        assertEquals(1, repairs.entry(repairs.add(photos = listOf(photo)))?.photos?.size)
    }

    @Test
    fun aRefusedWipeOfARemovedPhotoWaitsForTheNextStart() {
        val photo = repairs.newPhoto()
        val id = repairs.add(photos = listOf(photo))
        repairs.sql("CREATE TRIGGER no_wipe BEFORE UPDATE ON photo WHEN new.size = 0 BEGIN SELECT RAISE(ABORT, 'full'); END")
        assertEquals("The Save itself is written", Written.WRITTEN, repairs.change(id, EntryChanges(photos = PhotoChanges(removed = setOf(photo.id)))))
        assertEquals(emptyList<Photo>(), repairs.entry(id)?.photos)
        assertTrue(photo.id in repairs.streams())
        repairs.sql("DROP TRIGGER no_wipe")
        assertTrue(runBlocking { repository.sweep() })
        assertEquals(emptySet<String>(), repairs.streams())
        assertEquals(0L, repairs.photoRow(photo.id).size)
    }

    @Test
    fun theLastNumberOfPhotoChangesStartsAgain() {
        val id = repairs.add()
        val row = repairs.entryRow(id)
        repairs.take(repairs.database.entries(), row.copy(record = row.record.after(1), photoChanges = Int.MAX_VALUE))
        repairs.change(id, EntryChanges(photos = PhotoChanges(new = listOf(repairs.newPhoto()))))
        assertEquals(0, repairs.entryRow(id).photoChanges)
    }

    // Deleting

    @Test
    fun aDeletedEntryTakesItsPhotosAndUndoBringsAllBack() {
        val photo = repairs.newPhoto()
        val id = repairs.add(full, listOf(photo))
        repairs.photoRow(photo.id).let { repairs.take(repairs.database.photos(), it.copy(record = it.record.after(9))) }
        repairs.doneSince()
        val undo = deleteEntry(id)
        assertFalse(undo.isOfThing)
        assertEquals(setOf(id, photo.id), undo.ids)
        val gone = repairs.entryRow(id).record
        assertEquals("Not before its photo", NOON + 10, gone.deletedAt)
        assertEquals(gone.deletedAt, repairs.photoRow(photo.id).record.deletedAt)
        assertEquals(PhotoCount(0, 0), totals())
        assertNull(runBlocking { repository.deleteEntry(id) })

        undo(undo)
        assertEquals(full, repairs.entry(id)?.content)
        assertEquals(listOf(photo.id), repairs.entry(id)?.photos?.map { it.id })
        assertEquals(repairs.entryRow(id).record.updatedAt, repairs.photoRow(photo.id).record.updatedAt)
        assertEquals(listOf("changed", "changed"), repairs.doneSince())
        val back = repairs.entryRow(id)
        undo(undo)
        assertEquals("A second press does nothing", back, repairs.entryRow(id))
        assertEquals(emptyList<String>(), repairs.doneSince())
    }

    private data class PhotoCount(val count: Int, val bytes: Long)

    private fun totals() = runBlocking { repairs.database.photos().shownTotals().let { PhotoCount(it.count, it.bytes) } }

    @Test
    fun theWipeTakesTheContentTheStreamsAndTheWriteAheadFile() {
        val photo = repairs.newPhoto()
        val id = repairs.add(full, listOf(photo))
        val undo = deleteEntry(id)
        assertEquals("The stream stays while the Undo is open", setOf(photo.id), repairs.streams())
        val deleted = repairs.entryRow(id)
        repairs.doneSince()
        var isOver = 0
        runBlocking { repository.wipe(undo) { isOver++ } }
        assertEquals("From then on no Undo can bring it back", 1, isOver)
        val wiped = repairs.entryRow(id)
        assertEquals("The record fields stay, and the change number is new", RepairsRules.wiped(deleted).copy(changeNumber = wiped.changeNumber), wiped)
        assertTrue(wiped.changeNumber > deleted.changeNumber)
        assertEquals(id, repairs.photoRow(photo.id).entryId)
        assertEquals(0, repairs.photoRow(photo.id).wrappedKey.size)
        assertEquals(emptySet<String>(), repairs.streams())
        assertEquals(listOf("changed", "cut"), repairs.doneSince())
        undo(undo)
        assertFalse("Nothing comes back after the wipe", isShown(id))
    }

    @Test
    fun deletingAThingTakesTheEntriesThatItCounted() {
        val car = repairs.addThing("Car")
        val photo = repairs.newPhoto()
        val inside = repairs.add(full.copy(thingId = car), listOf(photo))
        val late = repairs.add(content(car, "Tyres"))
        val moved = repairs.add(content(car, "Brakes"))
        val other = repairs.add(content(title = "Tap"))
        repairs.change(moved, EntryChanges(thingId = To(OTHER)))
        repairs.doneSince()

        val undo = deleteThing(car, inside, moved, other)
        assertTrue(undo.isOfThing)
        assertEquals(setOf(car, inside, photo.id), undo.ids)
        assertFalse("It goes with its thing", isShown(inside))
        assertTrue("It came after the question", isShown(late))
        assertEquals("It still names the thing", car, repairs.entryRow(late).thingId)
        assertTrue("It left the thing meanwhile", isShown(moved))
        assertTrue(isShown(other))
        assertNull("It is deleted already", runBlocking { repository.deleteThing(car, setOf(late)) })
        assertTrue(isShown(late))

        undo(undo)
        assertEquals("Car", runBlocking { repository.currentThing(car).thing?.name })
        assertEquals(setOf(inside, late), runBlocking { repository.currentThing(car).entries.map { it.id }.toSet() })
        assertEquals(listOf(photo.id), repairs.entry(inside)?.photos?.map { it.id })
        assertEquals(listOf("changed", "changed"), repairs.doneSince())
    }

    @Test
    fun undoOfAThingBringsBackEachOfItsEntriesWithItsPhotos() {
        val car = repairs.addThing("Car")
        val photos = List(3) { repairs.newPhoto() }
        val inside = photos.map { repairs.add(content(car), listOf(it)) }
        val undo = deleteThing(car, *inside.toTypedArray())
        assertEquals(emptyList<String>(), inside.filter(::isShown))
        undo(undo)
        assertEquals(photos.map { listOf(it.id) }, inside.map { id -> repairs.entry(id)?.photos?.map { it.id } })
    }

    @Test
    fun theWipeOfAThingTakesItsNameAndItsEntries() {
        val car = repairs.addThing("Car")
        val photo = repairs.newPhoto()
        val inside = repairs.add(full.copy(thingId = car), listOf(photo))
        wipe(deleteThing(car, inside))
        assertEquals("", repairs.thingRow(car).name)
        repairs.entryRow(inside).let { assertEquals(RepairsRules.wiped(it), it) }
        assertEquals(emptySet<String>(), repairs.streams())
    }

    @Test
    fun undoAndWipeLeaveAloneWhatChangedSinceTheDelete() {
        val car = repairs.addThing("Car")
        val (stays, goes) = List(2) { repairs.add(content(car, "Entry $it")) }
        val undo = deleteThing(car, stays, goes)
        // Another phone changed one of the two later than the delete, and so it is shown again.
        val row = repairs.entryRow(stays)
        repairs.take(repairs.database.entries(), row.copy(record = row.record.after(5).copy(deletedAt = null), title = "Newer"))
        wipe(undo)
        assertEquals("Newer", repairs.entry(stays)?.content?.title)
        assertEquals("", repairs.entryRow(goes).title)
        assertEquals("", repairs.thingRow(car).name)

        val again = repairs.add(content(title = "Tap"))
        val second = deleteEntry(again)
        repairs.entryRow(again).let { repairs.take(repairs.database.entries(), it.copy(record = it.record.after(5, deleted = true))) }
        val theirs = repairs.entryRow(again)
        undo(second)
        assertEquals("Deleted on another phone after this delete", theirs, repairs.entryRow(again))
    }

    /** Another phone, which did not see the delete, changed the row later: it is shown again here. */
    private fun RecordFields.backLater() = after(5).copy(deletedAt = null)

    /** The first snackbar goes when the second one comes, and its wipe must leave the second Undo whole. */
    @Test
    fun anOldDeleteNeitherWipesNorBringsBackWhatANewerOneDeleted() {
        val car = repairs.addThing("Car")
        val photo = repairs.newPhoto()
        val id = repairs.add(content(car), listOf(photo))
        val first = deleteThing(car, id)
        repairs.thingRow(car).let { repairs.take(repairs.database.things(), it.copy(record = it.record.backLater())) }
        repairs.entryRow(id).let { repairs.take(repairs.database.entries(), it.copy(record = it.record.backLater())) }
        repairs.photoRow(photo.id).let { repairs.take(repairs.database.photos(), it.copy(record = it.record.backLater())) }
        val second = deleteThing(car, id)
        undo(first)
        assertNull(runBlocking { repository.thing(car).first() }.getOrThrow())
        assertFalse(isShown(id))
        wipe(first)
        undo(second)
        assertEquals("Car", runBlocking { repository.currentThing(car) }.thing?.name)
        assertEquals(listOf(Photo(photo.id, photo.size)), repairs.entry(id)?.photos)
        assertEquals(setOf(photo.id), repairs.streams())
    }

    @Test
    fun undoLeavesAPhotoThatWasDeletedLaterElsewhere() {
        val photo = repairs.newPhoto()
        val id = repairs.add(photos = listOf(photo))
        val undo = deleteEntry(id)
        repairs.entryRow(id).let { repairs.take(repairs.database.entries(), it.copy(record = it.record.backLater())) }
        repairs.photoRow(photo.id).let { repairs.take(repairs.database.photos(), it.copy(record = it.record.after(9, deleted = true))) }
        val theirs = repairs.photoRow(photo.id)
        undo(undo)
        assertEquals(theirs, repairs.photoRow(photo.id))
        assertEquals(emptyList<Photo>(), repairs.entry(id)?.photos)
    }

    @Test
    fun undoGivesThePhotosBackToAnEntryThatSyncBroughtBack() {
        val photo = repairs.newPhoto()
        val id = repairs.add(photos = listOf(photo))
        val undo = deleteEntry(id)
        val row = repairs.entryRow(id)
        repairs.take(repairs.database.entries(), row.copy(record = row.record.after(5).copy(deletedAt = null), title = "Newer"))
        undo(undo)
        assertEquals("Newer", repairs.entry(id)?.content?.title)
        assertEquals(listOf(photo.id), repairs.entry(id)?.photos?.map { it.id })
        assertEquals("The entry is not older than the photo", repairs.entryRow(id).record.updatedAt, repairs.photoRow(photo.id).record.updatedAt)
    }

    @Test
    fun aPhotoThatCameToAWipedEntryAndIsOlderGoesWithIt() {
        val id = repairs.add()
        val undo = deleteEntry(id)
        val deletedAt = checkNotNull(repairs.entryRow(id).record.deletedAt)
        fun photoOf(number: Long, at: Long) = PhotoEntity(RecordFields(idNumber(number), at, at, null), 0, id, 0, 1_000, SOME_KEY)
        repairs.take(repairs.database.photos(), photoOf(501, deletedAt - 1))
        repairs.take(repairs.database.photos(), photoOf(502, deletedAt + 1))
        listOf(501L, 502L).forEach { repairs.writeStream(idNumber(it), 1_000) }
        wipe(undo)
        repairs.photoRow(idNumber(501)).let {
            assertEquals(RepairsRules.wiped(it), it)
            assertEquals("With the time of its entry", deletedAt, it.record.deletedAt)
        }
        assertNull("A newer one stays, and shows nowhere", repairs.photoRow(idNumber(502)).record.deletedAt)
        assertEquals(setOf(idNumber(502)), repairs.streams())
    }

    @Test
    fun aRefusedDeleteUndoOrWipeChangesNothing() {
        val car = repairs.addThing("Car")
        val inside = repairs.add(content(car))
        repairs.refuseWrites("thing")
        assertThrows(SQLException::class.java) { deleteThing(car, inside) }
        assertTrue(isShown(inside))
        repairs.acceptWrites("thing")
        val undo = deleteThing(car, inside)
        repairs.refuseWrites("thing")
        repairs.doneSince()
        assertThrows(SQLException::class.java) { undo(undo) }
        assertThrows(SQLException::class.java) { wipe(undo) }
        assertEquals("Oil change", repairs.entryRow(inside).title)
        assertEquals("Car", repairs.thingRow(car).name)
        assertFalse(isShown(inside))
        assertEquals(emptyList<String>(), repairs.doneSince())
        repairs.acceptWrites("thing")
        undo(undo)
        assertTrue("The same Undo works later", isShown(inside))
    }

    @Test
    fun theSweepWipesWhatAStopLeftButNotAnOpenUndo() {
        val car = repairs.addThing("Car")
        val (photo, kept) = List(2) { repairs.newPhoto() }
        val inside = repairs.add(content(car), listOf(photo))
        val open = repairs.add(content(title = "Tap"), listOf(kept))
        val shown = repairs.add(content(title = "Shown"))
        val boat = repairs.addThing("Boat")
        deleteThing(car, inside)
        val undo = deleteEntry(open)
        val undoOfThing = deleteThing(boat)
        repairs.doneSince()
        assertTrue(runBlocking { repository.sweep(undo.ids + undoOfThing.ids) })
        assertEquals(listOf("", ""), listOf(repairs.thingRow(car).name, repairs.entryRow(inside).title))
        assertEquals(setOf(kept.id), repairs.streams())
        assertEquals("Shown", repairs.entry(shown)?.content?.title)
        assertEquals(listOf("changed", "cut"), repairs.doneSince())
        undo(undo)
        undo(undoOfThing)
        assertEquals(1, repairs.entry(open)?.photos?.size)
        assertEquals("Boat", repairs.thingRow(boat).name)
        assertTrue(runBlocking { repository.sweep() })
        assertEquals("Nothing to wipe pokes nobody", listOf("changed", "changed", "cut"), repairs.doneSince())
    }

    /** Another phone added it to the entry before it knew of the delete. */
    @Test
    fun theSweepLeavesALatePhotoOfAnEntryWhoseUndoIsOpen() {
        val own = repairs.newPhoto()
        val id = repairs.add(photos = listOf(own))
        repairs.clock.advanceBy(1_000)
        val undo = deleteEntry(id)
        val late = PhotoEntity(RecordFields(idNumber(700), NOON + 1, NOON + 1, null), 0, id, 0, 5, SOME_KEY)
        repairs.take(repairs.database.photos(), late)
        repairs.writeStream(late.record.id, 5)
        runBlocking { repository.sweep(undo.ids) }
        undo(undo)
        assertEquals(listOf(own.id, late.record.id), repairs.entry(id)?.photos?.map { it.id })
        assertEquals(setOf(own.id, late.record.id), repairs.streams())
    }

    @Test
    fun theSweepTakesThePhotosThatAWipedEntryLeft() {
        val id = repairs.add()
        val row = repairs.entryRow(id)
        val gone = RepairsRules.wiped(row.copy(record = row.record.after(100, deleted = true)))
        repairs.take(repairs.database.entries(), gone)
        val at = gone.record.updatedAt
        listOf(601L to at - 1, 602L to at, 603L to at + 1).forEach { (number, time) ->
            repairs.take(repairs.database.photos(), PhotoEntity(RecordFields(idNumber(number), time, time, null), 0, id, 0, 10, SOME_KEY))
        }
        runBlocking { repository.sweep() }
        assertEquals(listOf(at, null, null), listOf(601L, 602L, 603L).map { repairs.photoRow(idNumber(it)).record.deletedAt })
    }

    @Test
    fun aSweepThatTheDatabaseRefusesStillCutsTheWriteAheadFile() {
        deleteEntry(repairs.add())
        repairs.refuseWrites("entry")
        repairs.doneSince()
        assertThrows(SQLException::class.java) { runBlocking { repository.sweep() } }
        assertEquals(listOf("cut"), repairs.doneSince())
        repairs.acceptWrites("entry")
        repairs.canCut = false
        assertFalse("The file could not be cut", runBlocking { repository.sweep() })
    }

    // Reads

    @Test
    fun anEntryOfNoShownThingIsInOther() = runBlocking {
        val car = repairs.addThing("Car")
        val boat = repairs.addThing("Boat")
        val inCar = repairs.add(content(car))
        val none = repairs.add(content(OTHER, "Tap"))
        val notHere = repairs.add(content(idNumber(900), "Pump"))
        val inBoat = repairs.add(content(boat, "Sail"))
        deleteThing(boat)
        fun ids(thing: StoredThing) = thing.entries.map { it.id }.toSet()
        assertEquals(setOf(inCar), ids(repository.currentThing(car)))
        assertEquals(setOf(none, notHere, inBoat), ids(repository.currentThing(OTHER)))
        assertNull(repository.thing(boat).first().getOrThrow())
        assertNull(repository.thing(idNumber(900)).first().getOrThrow())
        assertEquals(listOf(true, true, false, false), listOf(car, OTHER, boat, idNumber(900)).map { repository.isThing(it) })
        repairs.take(repairs.database.things(), ThingEntity(RecordFields(idNumber(900), NOON, NOON, null), 0, "Well"))
        assertEquals("It goes to its thing when that comes", setOf(notHere), ids(repository.currentThing(idNumber(900))))
    }

    @Test
    fun theEntriesOfAThingComeLatestFirst() = runBlocking {
        val old = repairs.add(content(day = TODAY.minusDays(9)))
        val first = repairs.add()
        repairs.clock.advanceBy(1)
        val (second, third) = List(2) { repairs.add() }
        assertEquals("A tie goes by id", listOf(second, third, first, old), repository.currentThing(OTHER).entries.map { it.id })
    }

    @Test
    fun thePhotosOfAThingAreThoseOfItsShownEntries() = runBlocking {
        val car = repairs.addThing("Car")
        val photos = List(3) { repairs.newPhoto() }
        val inside = repairs.add(content(car), photos.take(2))
        val gone = repairs.add(content(car), photos.drop(2))
        deleteEntry(gone)
        assertEquals(mapOf(inside to photos.take(2).map { it.id }), repository.currentThing(car).photos.mapValues { (_, own) -> own.map { it.id } })
        assertEquals(PhotoCount(2, 6_000), totals())
        assertEquals("Without one that was removed in the form", 3_000L, repository.photoBytes(setOf(photos[0].id)))
        assertEquals("One that is gone already counts for nothing", 6_000L, repository.photoBytes(setOf(photos[2].id, idNumber(77))))
    }

    @Test
    fun theCurrencyOfANewCostIsThatOfTheEntryMadeLast() = runBlocking {
        assertNull(repository.lastCurrency())
        repairs.add(content(cost = Money(1, "USD"), day = TODAY))
        repairs.clock.advanceBy(1)
        val last = repairs.add(content(cost = gel(1), day = TODAY.minusYears(1)))
        repairs.clock.advanceBy(1)
        repairs.add(content(title = "No cost"))
        assertEquals("Made last, not dated last", "GEL", repository.lastCurrency())
        assertEquals(setOf("GEL", "USD"), repository.currenciesInUse())
        deleteEntry(last)
        assertEquals("USD", repository.lastCurrency())
        assertEquals(setOf("USD"), repository.currenciesInUse())
    }

    @Test
    fun aReadThatFailsSaysSoAndIsTriedAgain() = runBlocking {
        repairs.add()
        repairs.database.refuseReadsOfShown("entry")
        val reads = async(Dispatchers.IO) { repository.things().first { it.isSuccess } }
        assertTrue(repository.things().first().isFailure)
        repairs.database.acceptReadsOfShown("entry")
        repairs.database.writeTo("entry")
        assertEquals(1, withTimeout(5_000) { reads.await() }.getOrThrow().counts[OTHER])
    }

    @Test
    fun whetherAnIdIsStoredWaitsForTheSaveThatMayStoreIt() = runBlocking {
        val id = repository.newEntryId()
        val answer = async(start = CoroutineStart.UNDISPATCHED) { repository.isStored(id) }
        launch { repository.addEntry(id, content()) }
        assertTrue(withTimeout(5_000) { answer.await() })
        deleteEntry(id)
        assertTrue("Deleted is stored too", repository.isStored(id))
        assertFalse(repository.isStored(idNumber(77)))

        val photo = repairs.newPhoto()
        val ofPhoto = async(start = CoroutineStart.UNDISPATCHED) { repository.isStored(photo.id) }
        launch { repository.files.drop(listOf(photo)) }
        assertFalse(withTimeout(5_000) { ofPhoto.await() })

        val saved = repairs.newPhoto()
        val entry = repairs.add()
        val ofSaved = async(start = CoroutineStart.UNDISPATCHED) { repository.isStored(saved.id) }
        launch { repository.changeEntry(entry, EntryChanges(photos = PhotoChanges(new = listOf(saved))), FreeTurns) }
        assertTrue(withTimeout(5_000) { ofSaved.await() })
    }
}
