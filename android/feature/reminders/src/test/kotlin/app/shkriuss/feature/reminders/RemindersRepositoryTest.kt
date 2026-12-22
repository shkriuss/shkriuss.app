package app.shkriuss.feature.reminders

import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The repository on a real database in memory and a real preferences
 * file: every write is stamped and only marks deletes, every read leaves
 * deleted reminders out, and the phone-only entries follow each write as
 * the spec's table of changes says (docs/apps/reminders/spec.md, "The
 * rule").
 */
@RunWith(RobolectricTestRunner::class)
class RemindersRepositoryTest {
    private val database: RemindersDatabase = memoryDatabase()
    private val clock = clockAt(monday(9, 30, 15))
    private val book = emptyBook()
    private val changes = mutableListOf<ReminderChange>()
    private val repository = RemindersRepository(
        database,
        clock,
        TestIdSource(),
        RemindersTime(clock) { UTC },
        book,
        work = Dispatchers.Unconfined,
        onChange = { changes += it },
    )

    @After
    fun closeTheDatabase() = database.close()

    private fun live() = runBlocking { repository.reminders().first().getOrThrow() }

    private fun add(title: String = "Pills", schedule: Schedule = pills()) = runBlocking { checkNotNull(repository.add(title, schedule)) }

    /** Writes as sync does, past the repository. */
    private val syncWriter = RecordWriter(database, database.reminders(), clock, TestIdSource())

    /** The stored rows of [ids], in their order, as a restore hands on the reminders it wrote. */
    private fun rows(vararg ids: String): List<ReminderEntity> = runBlocking { ids.map { checkNotNull(database.reminders().find(it)) } }

    @Test
    fun aReminderIsStoredWithItsTitleAndSchedule() = runBlocking {
        val gym = repository.add("Gym", gym())!!

        assertEquals(Reminder(TestIdSource.idNumber(1), "Gym", gym(), clock.nowMillis), gym)
        val row = database.reminders().find(gym.id)!!
        assertEquals(MONDAY.toEpochDay().toInt(), row.day)
        assertEquals(18 * 60 + 30, row.minuteOfDay)
        assertEquals(2, row.repeat)
        assertEquals(1 + 4 + 16, row.weekdays)
        assertEquals(1L, row.changeNumber)
        assertEquals(listOf(gym), live())
    }

    @Test
    fun aNewReminderCountsFromTheMinuteItIsSaved() {
        val pills = add()

        assertEquals(ReminderEntry(mark = monday(9, 30)), book.entryOf(pills.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.ADDED, listOf(pills.id))), changes)
    }

    @Test
    fun theFormAddsNoReminderPast500() = runBlocking {
        repeat(ReminderLimits.MOST_REMINDERS - 1) { repository.add("Reminder $it", pills()) }
        val deleted = repository.add("Deleted", pills())!!
        repository.delete(listOf(deleted.id))
        assertNotNull("a deleted reminder does not count", repository.add("Number 500", pills()))

        assertNull(repository.add("Number 501", pills()))
        assertEquals(ReminderLimits.MOST_REMINDERS, live().size)

        // Undo may bring the count past the limit.
        assertEquals(1, repository.bringBack(listOf(deleted.id)).size)
        assertEquals(ReminderLimits.MOST_REMINDERS + 1, live().size)
    }

    @Test
    fun theMarkIsTheMinuteTheSaveWasAskedInEvenWhenTheWriteEndsInTheNextMinute() = runBlocking {
        val slowClock = clockAt(monday(9, 59, 59))
        val testIds = TestIdSource()
        // The database write takes long: the clock passes into the next minute while it writes.
        val slowIds = IdSource {
            slowClock.setTo(monday(10, 0, 1))
            testIds.newId()
        }
        val slow = RemindersRepository(database, slowClock, slowIds, RemindersTime(slowClock) { UTC }, book, work = Dispatchers.Unconfined)
        val savedAt = readingAt(monday(9, 59, 59), UTC)

        val bank = slow.add("Call the bank", schedule(Repeat.ONCE, MONDAY, 10), savedAt)!!

        assertEquals(ReminderEntry(mark = monday(9, 59)), book.entryOf(bank.id))
        assertEquals(
            "it shows, and does not go straight to Past",
            listOf(bank),
            ReminderLists.of(listOf(bank), book.entries.value, readingAt(monday(10, 0, 1), UTC)).upcoming.map { it.reminder },
        )

        // A new time, and Undo, count from the moment they were asked for too.
        slowClock.setTo(monday(10, 59, 59))
        slow.change(bank.id, "Call the bank", schedule(Repeat.ONCE, MONDAY, 11), readingAt(monday(10, 59, 59), UTC))
        assertEquals(ReminderEntry(mark = monday(10, 59)), book.entryOf(bank.id))
        slow.delete(listOf(bank.id))
        slow.bringBack(listOf(bank.id), readingAt(monday(10, 59, 59), UTC))
        assertEquals(ReminderEntry(mark = monday(10, 59)), book.entryOf(bank.id))
    }

    @Test
    fun withoutAMomentGivenTheClockIsReadBeforeTheWrite() = runBlocking {
        val slowClock = clockAt(monday(9, 59, 59))
        val testIds = TestIdSource()
        val slowIds = IdSource {
            slowClock.setTo(monday(10, 0, 1))
            testIds.newId()
        }
        val slow = RemindersRepository(database, slowClock, slowIds, RemindersTime(slowClock) { UTC }, book, work = Dispatchers.Unconfined)

        val bank = slow.add("Call the bank", schedule(Repeat.ONCE, MONDAY, 10))!!

        assertEquals(ReminderEntry(mark = monday(9, 59)), book.entryOf(bank.id))
    }

    @Test
    fun aNewTimeCountsFromNowWithNoSnoozeAndNothingOnScreen() = runBlocking {
        val pills = add()
        book.update(pills.id) { ReminderEntry(mark = monday(9), snoozeMillis = 1L, showingMillis = 2L) }
        clock.setTo(monday(10, 0, 30))
        changes.clear()

        val changed = repository.change(pills.id, "Pills", pills().copy(minuteOfDay = 10 * 60 + 30))!!

        assertEquals(10 * 60 + 30, changed.schedule.minuteOfDay)
        assertEquals(ReminderEntry(mark = monday(10)), book.entryOf(pills.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.NEW_TIME, listOf(pills.id))), changes)
    }

    @Test
    fun aNewTitleOnlyLeavesTheEntryAsItWas() = runBlocking {
        val pills = add()
        val entry = ReminderEntry(mark = monday(9), snoozeMillis = 1L, showingMillis = 2L)
        book.update(pills.id) { entry }
        changes.clear()

        assertEquals("Vitamins", repository.change(pills.id, "Vitamins", pills())!!.title)

        assertEquals(entry, book.entryOf(pills.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.NEW_TITLE, listOf(pills.id))), changes)
    }

    @Test
    fun aChangeToNothingWritesNothing() = runBlocking {
        val pills = add()
        changes.clear()

        assertEquals(pills, repository.change(pills.id, "Pills", pills()))

        assertEquals(1L, database.reminders().find(pills.id)!!.changeNumber)
        assertEquals(emptyList<ReminderChange>(), changes)
    }

    @Test
    fun aDeletedReminderCannotBeChanged() = runBlocking {
        val pills = add()
        repository.delete(listOf(pills.id))

        assertNull(repository.change(pills.id, "Vitamins", pills()))
        assertNull(repository.find(pills.id))
        assertNull(repository.change("no such id", "Vitamins", pills()))
    }

    @Test
    fun deletingOnlyMarksRemovesTheEntriesAndUndoCountsFromNow() = runBlocking {
        val pills = add()
        val gym = add("Gym", gym())
        book.update(pills.id) { ReminderEntry(mark = monday(9), snoozeMillis = 1L, showingMillis = 2L) }
        changes.clear()

        assertEquals(listOf(pills, gym), repository.delete(listOf(pills.id, gym.id, pills.id)))
        assertEquals(emptyList<Reminder>(), live())
        assertNotNull("the row stays, marked", database.reminders().find(pills.id)?.record?.deletedAt)
        assertEquals("with its title", "Pills", database.reminders().find(pills.id)?.title)
        assertEquals(emptyMap<String, ReminderEntry>(), book.entries.value)
        assertEquals(emptyList<Reminder>(), repository.delete(listOf(pills.id)))

        clock.setTo(monday(11, 0, 59))
        assertEquals(listOf(pills), repository.bringBack(listOf(pills.id)))
        assertEquals(listOf(pills), live())
        assertEquals(ReminderEntry(mark = monday(11)), book.entryOf(pills.id))
        assertEquals(emptyList<Reminder>(), repository.bringBack(listOf(pills.id)))
        assertEquals(
            listOf(
                ReminderChange(ReminderChange.Kind.DELETED, listOf(pills.id, gym.id)),
                ReminderChange(ReminderChange.Kind.BROUGHT_BACK, listOf(pills.id)),
            ),
            changes,
        )
    }

    @Test
    fun afterARestoreEachReminderItTookCountsFromNowAndADeletedOneLosesItsEntries() = runBlocking {
        val pills = add()
        val gym = add("Gym", gym())
        val bank = add("Call the bank", CALL_THE_BANK)
        repository.delete(listOf(gym.id))
        book.update(listOf(pills.id, gym.id, bank.id)) { _, _ -> ReminderEntry(mark = monday(9), snoozeMillis = 1L, showingMillis = 2L) }
        changes.clear()

        // As the backup content hands them on: "Pills" came back with a newer edit, "Gym" deleted. "Call the bank" was not taken.
        clock.setTo(monday(12, 0, 30))
        val taken = rows(pills.id, gym.id, pills.id)
        repository.restore { taken }

        assertEquals("no snooze and nothing on screen, counted from 12:00", ReminderEntry(mark = monday(12)), book.entryOf(pills.id))
        assertEquals("a deleted one keeps no entry", ReminderEntry(), book.entryOf(gym.id))
        assertEquals("one that was not taken stays as it was", ReminderEntry(monday(9), 1L, 2L), book.entryOf(bank.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.RESTORED, listOf(pills.id, gym.id))), changes)
    }

    @Test
    fun aRestoreThatTookNothingStillLetsTheNotificationsFollow() = runBlocking {
        val pills = add()
        val before = book.entryOf(pills.id)
        changes.clear()

        repository.restore { emptyList() }

        assertEquals(before, book.entryOf(pills.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.RESTORED, emptyList())), changes)
    }

    @Test
    fun afterARestoreNothingIsReadFromTheDatabase() = runBlocking {
        val pills = add()
        val taken = rows(pills.id)
        book.update(listOf(pills.id)) { _, _ -> ReminderEntry(mark = monday(9), snoozeMillis = 1L, showingMillis = 2L) }
        changes.clear()
        // As when the database cannot be read just after the restore wrote: the step still does all of its work.
        database.refuseReadsOf(ReminderEntity.TABLE)

        clock.setTo(monday(12, 0, 30))
        repository.restore { taken }

        assertEquals("no snooze and nothing on screen, counted from 12:00", ReminderEntry(mark = monday(12)), book.entryOf(pills.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.RESTORED, listOf(pills.id))), changes)
    }

    @Test
    fun aNewTimeSavedDuringARestoreWaitsUntilTheRestoreHasWrittenItsEntries() = runBlocking {
        val pills = add()
        val taken = rows(pills.id)
        val test = this
        var saving: Deferred<Reminder?>? = null
        clock.setTo(monday(12, 0, 30))

        repository.restore {
            // The restore's transaction is written. Before its entries, at 12:05, the user saves Pills for 12:03 every day.
            val save = test.async(Dispatchers.Default) {
                repository.change(pills.id, "Pills", schedule(Repeat.DAILY, MONDAY, 12, 3), now = readingAt(monday(12, 5, 30), UTC))
            }
            saving = save
            // It waits for the restore, however long this gives it.
            withTimeoutOrNull(500) { save.await() }
            taken
        }
        checkNotNull(checkNotNull(saving).await())

        // The restore counted from 12:00, so 12:03 today would show at once, though it was past when the user saved it.
        assertEquals("the entries are those of the save, which came last", ReminderEntry(mark = monday(12, 5)), book.entryOf(pills.id))
    }

    @Test
    fun everyWriteThatMovesEntriesSaysSoWhileItStillHoldsTheirLock() = runBlocking {
        val turns = Mutex()
        val moved = mutableListOf<String>()
        val own = RemindersRepository(
            database,
            clock,
            TestIdSource(),
            RemindersTime(clock) { UTC },
            book,
            turns,
            Dispatchers.Unconfined,
            entriesMoved = { ids ->
                assertTrue("said while the lock of the entries is held", turns.isLocked)
                moved += ids
            },
        )
        val pills = checkNotNull(own.add("Pills", pills()))
        val gym = checkNotNull(own.add("Gym", gym()))
        own.changeTitle(pills.id, "Vitamins")
        assertEquals("a new title alone moves no entry", listOf(pills.id, gym.id), moved)

        own.change(pills.id, "Vitamins", schedule(Repeat.DAILY, MONDAY, 10))
        own.delete(listOf(pills.id))
        own.bringBack(listOf(pills.id))
        val restored = rows(gym.id)
        own.restore { restored }
        assertEquals(listOf(pills.id, gym.id, pills.id, pills.id, pills.id, gym.id), moved)
    }

    @Test
    fun everyChangeButWhatSyncTookPokesTheSyncApp() {
        val poking = ReminderChange.Kind.entries.filter { ReminderChange(it, emptyList()).pokesSync }
        assertEquals(ReminderChange.Kind.entries - ReminderChange.Kind.SYNCED, poking)
    }

    @Test
    fun aSyncedReminderCountsFromNowOrLosesItsEntriesAndATitleAloneLeavesThemAsTheyWere() = runBlocking {
        val pills = add()
        val gym = add("Gym", gym())
        val bank = add("Call the bank", CALL_THE_BANK)
        val own = ReminderEntry(mark = monday(9), snoozeMillis = 1L, showingMillis = 2L)
        book.update(listOf(pills.id, gym.id, bank.id)) { _, _ -> own }
        changes.clear()
        // What sync wrote: Pills and Gym as they are, and Call the bank deleted.
        val (newTime, newTitle, live) = rows(pills.id, gym.id, bank.id)
        val deleted = live.copy(record = live.record.copy(updatedAt = live.record.updatedAt + 1, deletedAt = live.record.updatedAt + 1), changeNumber = 0)
        syncWriter.takeFromSync(deleted) { _, _ -> 0 }

        clock.setTo(monday(12, 0, 30))
        repository.afterSync(
            listOf(
                SyncedReminder(newTime, countsFromNow = true),
                SyncedReminder(newTitle, countsFromNow = false),
                SyncedReminder(deleted, countsFromNow = false),
            ),
            stillKept = { true },
        )

        assertEquals("no snooze and nothing on screen, counted from 12:00", ReminderEntry(mark = monday(12)), book.entryOf(pills.id))
        assertEquals("a new title alone changes nothing", own, book.entryOf(gym.id))
        assertEquals("a deleted one keeps no entry", ReminderEntry(), book.entryOf(bank.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.SYNCED, listOf(pills.id, bank.id))), changes)
    }

    @Test
    fun theStepAfterAPageChecksTheReminderOnlyOnceItHoldsTheLockOfTheEntries() = runBlocking {
        val turns = Mutex()
        val held = RemindersRepository(database, clock, TestIdSource(), RemindersTime(clock) { UTC }, book, turns, Dispatchers.Unconfined)
        val pills = add()
        val came = rows(pills.id).single()

        // The step after a page waits for the lock, which a handler or a press holds now.
        turns.lock()
        val step = launch(Dispatchers.Default) { held.afterSync(listOf(SyncedReminder(came, countsFromNow = true)), stillKept = { true }) }
        Thread.sleep(200)
        // Meanwhile the user gives Pills a new time here. Its write and its entry do not wait for that lock.
        clock.setTo(monday(10))
        repository.change(pills.id, "Pills", schedule(Repeat.DAILY, MONDAY, 11))
        val afterTheEdit = book.entryOf(pills.id)
        clock.setTo(monday(10, 30))
        turns.unlock()
        step.join()

        assertEquals("the step saw the new time and left the entry of the edit", afterTheEdit, book.entryOf(pills.id))
    }

    @Test
    fun everyWriteIsAChangeAndDeletedRemindersAreAmongTheChanges() = runBlocking {
        val pills = add()
        repository.change(pills.id, "Vitamins", pills())
        repository.delete(listOf(pills.id))

        val changed = database.reminders().changedSince(BEFORE_FIRST_CHANGE, 10)
        assertEquals(listOf(3L), changed.map { it.changeNumber })
        assertNotNull(changed.single().record.deletedAt)
    }

    /**
     * A repository whose work cancels the caller each time it starts: the
     * moment right after the database write, as when the screen goes away
     * in the middle of a save. [run] is the write, in a job of its own that
     * this cancels.
     */
    private fun cancelledAfterTheWrite(run: suspend RemindersRepository.() -> Unit) = runBlocking {
        lateinit var caller: Job
        val cancelsTheCaller = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                caller.cancel()
                block.run()
            }
        }
        val cancelled = RemindersRepository(
            database,
            clock,
            TestIdSource(),
            RemindersTime(clock) { UTC },
            book,
            work = cancelsTheCaller,
            onChange = { changes += it },
        )
        caller = launch(Dispatchers.Unconfined, start = CoroutineStart.LAZY) { cancelled.run() }
        caller.start()
        caller.join()
        assertTrue("the caller was cancelled", caller.isCancelled)
    }

    @Test
    fun aSaveWhoseCallerIsCancelledAfterTheWriteStillWritesTheMarkAndTellsTheNotifications() {
        cancelledAfterTheWrite { add("Pills", pills()) }

        val stored = live().single()
        assertEquals(ReminderEntry(mark = monday(9, 30)), book.entryOf(stored.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.ADDED, listOf(stored.id))), changes)
    }

    @Test
    fun aNewTimeWhoseCallerIsCancelledAfterTheWriteStillEndsTheSnoozeAndTellsTheNotifications() {
        val pills = add()
        book.update(pills.id) { it.copy(snoozeMillis = 1L, showingMillis = 2L) }
        changes.clear()

        cancelledAfterTheWrite { change(pills.id, "Pills", schedule(Repeat.DAILY, MONDAY, 10)) }

        assertEquals(ReminderEntry(mark = monday(9, 30)), book.entryOf(pills.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.NEW_TIME, listOf(pills.id))), changes)
    }

    @Test
    fun aDeleteWhoseCallerIsCancelledAfterTheWriteStillRemovesTheEntriesAndTellsTheNotifications() {
        val pills = add()
        changes.clear()

        cancelledAfterTheWrite { delete(listOf(pills.id)) }

        assertEquals(emptyList<Reminder>(), live())
        assertEquals(ReminderEntry(), book.entryOf(pills.id))
        assertEquals(listOf(ReminderChange(ReminderChange.Kind.DELETED, listOf(pills.id))), changes)
    }

    @Test
    fun aTitleOrAScheduleOutsideItsLimitsIsRefused() {
        val wrong = listOf(
            "" to pills(),
            " Pills" to pills(),
            "Pills " to pills(),
            "Two\nlines" to pills(),
            "x".repeat(201) to pills(),
            "Pills" to pills().copy(minuteOfDay = 1_440),
            "Pills" to pills().copy(weekdays = 1),
            "Gym" to gym().copy(weekdays = 0),
            "Gym" to gym().copy(weekdays = 128),
            "Pills" to pills(from = LocalDate.of(1969, 12, 31)),
        )
        wrong.forEach { (title, schedule) ->
            assertThrows("$title $schedule", IllegalArgumentException::class.java) { runBlocking { repository.add(title, schedule) } }
        }
        assertEquals(emptyList<Reminder>(), live())
    }

    @Test
    fun aTitleOf200CodePointsIsKept() {
        // 200 code points that each take two UTF-16 units and four UTF-8 bytes.
        val title = "🔔".repeat(200)
        assertEquals(title, add(title).title)
    }
}
