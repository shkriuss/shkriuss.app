package app.shkriuss.feature.reminders

import androidx.room3.withWriteTransaction
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.reminders.data.ReminderEntity
import app.shkriuss.feature.reminders.data.RemindersDatabase
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The ViewModels of Upcoming, Past and the reminder form on a real
 * database in memory and a real preferences file, at 09:30 on Monday 16
 * November 2026, in UTC. Their work runs at once on the thread that
 * starts it, and each test waits for the state it expects: Room's reads
 * come a moment later.
 */
@RunWith(RobolectricTestRunner::class)
class ViewModelsTest {
    private val database: RemindersDatabase = memoryDatabase()
    private val clock = clockAt(monday(9, 30, 15))
    private val time = RemindersTime(clock) { UTC }
    private val book = emptyBook()
    private val ids = TestIdSource()
    private val repository = RemindersRepository(database, clock, ids, time, book, work = Dispatchers.Unconfined)

    /** How long the clock of the screens asked to wait, each time, in milliseconds. */
    private val waits = CopyOnWriteArrayList<Long>()
    private val waitEnds = Channel<Unit>(Channel.UNLIMITED)
    private val sourceScope = CoroutineScope(Dispatchers.Unconfined)

    /** The one clock of the screens, as `RemindersServices` builds it, with a wait that the test ends. */
    private val now = RemindersNow(time, sourceScope) { millis ->
        waits += millis
        waitEnds.receive()
    }

    @After
    fun closeTheDatabase() {
        sourceScope.cancel()
        database.close()
    }

    private fun upcoming() = UpcomingViewModel(repository, now, Dispatchers.Unconfined)

    private fun past() = PastViewModel(repository, now, Dispatchers.Unconfined)

    private fun form(work: CoroutineContext = Dispatchers.Unconfined) = ReminderFormViewModel(repository, time, now, work)

    private fun add(title: String, schedule: Schedule): Reminder = runBlocking { checkNotNull(repository.add(title, schedule)) }

    private fun live() = runBlocking { repository.reminders().first().getOrThrow() }

    /**
     * Waits until the reminders that are not deleted are [expected]. Undo
     * starts its write and returns at once, so a test waits for it.
     */
    private fun liveBecomes(expected: List<Reminder>) = runBlocking {
        withTimeout(5_000) { repository.reminders().first { it.getOrThrow() == expected } }
    }

    /** Waits until the phone-only entry of [id] is [expected]. The repository writes it right after the database. */
    private fun entryBecomes(id: String, expected: ReminderEntry) = repository.entries.await { (it[id] ?: ReminderEntry()) == expected }

    /** Moves the clock to [local] and lets the clock of the screens read it, as at a whole minute. */
    private fun clockTo(local: LocalDateTime) {
        clock.setTo(local)
        now.check()
    }

    private fun UpcomingViewModel.rows(count: Int) = state.await { it.loaded && it.rows.size == count }.rows

    private fun PastViewModel.rows(count: Int) = state.await { it.loaded && it.rows.size == count }.rows

    /** **Delete all** while [past] is the only past reminder. Returns its snackbar, once it shows. */
    private fun PastViewModel.deleteAll(past: Reminder): PastSnackbar {
        state.await { it.rows.map { row -> row.reminder } == listOf(past) }
        askDeleteAll()
        confirmDeleteAll()
        return checkNotNull(state.await { it.snackbar == PastSnackbar.AllDeleted(listOf(past.id)) }.snackbar)
    }

    /** Delete in the form of [reminder]. Returns its snackbar, once it shows. */
    private fun ReminderFormViewModel.delete(reminder: Reminder): FormSnackbar {
        openEdit(reminder)
        delete()
        return checkNotNull(state.await { it.snackbar == FormSnackbar.Deleted(reminder.id) }.snackbar)
    }

    private fun ReminderFormViewModel.openForm(condition: (ReminderForm) -> Boolean = { true }): ReminderForm =
        state.await { screen -> screen.form?.let(condition) == true }.form!!

    // Upcoming.

    @Test
    fun upcomingStartsEmpty() {
        val screen = upcoming().state.await { it.loaded }
        assertTrue(screen.isEmpty)
        assertEquals(MONDAY, screen.today)
    }

    @Test
    fun upcomingIsSoonestFirstAndAtTheSameMomentTheOneCreatedFirst() {
        val gym = add("Gym", gym())
        val bank = add("Call the bank", CALL_THE_BANK)
        clock.advanceBy(1)
        val alsoAt14 = add("Also at 14:00", CALL_THE_BANK)
        val pills = add("Pills", pills())

        val rows = upcoming().rows(4)

        assertEquals(listOf(bank, alsoAt14, gym, pills), rows.map { it.reminder })
        assertEquals(NextShow.At(monday(14)), rows[0].next)
        assertEquals(NextShow.At(monday(18, 30)), rows[2].next)
        assertEquals("saved at 09:30: tomorrow", NextShow.At(day(1, 9)), rows[3].next)
    }

    @Test
    fun aDueReminderSaysNowAndASnoozeSaysUntilWhen() {
        val bank = add("Call the bank", schedule(Repeat.ONCE, MONDAY, 10))
        val pills = add("Pills", pills())
        book.update(pills.id) { it.copy(snoozeMillis = millisAt(monday(9, 40), UTC)) }
        val model = upcoming()

        assertEquals(NextShow.SnoozedUntil(monday(9, 40)), model.state.await { s -> s.rows.any { it.reminder == pills } }.rows.first().next)

        clockTo(monday(10, 0, 5))
        val rows = model.state.await { s -> s.rows.all { it.next == NextShow.Now } && s.rows.size == 2 }.rows
        // The snooze ended first, so it comes first.
        assertEquals(listOf(pills, bank), rows.map { it.reminder })
    }

    @Test
    fun aOneTimeReminderMovesToPastOnceItShowed() {
        val bank = add("Call the bank", schedule(Repeat.ONCE, MONDAY, 10))
        val upcoming = upcoming()
        val past = past()
        upcoming.rows(1)

        clockTo(monday(10, 0, 5))
        // The handler of its alarm writes the mark at its time.
        book.update(bank.id) { it.copy(mark = monday(10)) }

        upcoming.rows(0)
        assertEquals(listOf(PastRow(bank)), past.rows(1))
        assertEquals(monday(10), past.state.value.rows.single().time)
    }

    @Test
    fun theClockOfTheScreensWaitsForTheNextWholeMinuteWhileItIsObserved() {
        upcoming().state.await { it.loaded }
        // Read at 09:30:15: the next read at 09:31:00.
        assertEquals(45_000L, waits.first())
    }

    // Past.

    @Test
    fun pastIsNewestFirst() {
        val early = add("Early", schedule(Repeat.ONCE, MONDAY, 10))
        val late = add("Late", schedule(Repeat.ONCE, MONDAY, 11))
        add("Pills", pills())
        clockTo(monday(12))
        book.update(listOf(early.id, late.id)) { _, entry -> entry.copy(mark = monday(12)) }

        val model = past()

        assertEquals(listOf(late, early), model.rows(2).map { it.reminder })
        assertTrue(model.state.value.canDeleteAll)
    }

    @Test
    fun deleteAllAsksDeletesEveryPastReminderAndUndoBringsThemBack() {
        val early = add("Early", schedule(Repeat.ONCE, MONDAY, 10))
        val late = add("Late", schedule(Repeat.ONCE, MONDAY, 11))
        val pills = add("Pills", pills())
        clockTo(monday(12))
        book.update(listOf(early.id, late.id)) { _, entry -> entry.copy(mark = monday(12)) }
        val model = past()
        model.rows(2)

        model.askDeleteAll()
        assertEquals(2, model.state.await { it.question != null }.question!!.count)
        model.cancelDeleteAll()
        assertNull(model.state.await { it.question == null }.question)
        assertEquals(3, live().size)

        model.askDeleteAll()
        model.confirmDeleteAll()
        val deleted = model.state.await { it.snackbar != null && it.rows.isEmpty() }
        assertEquals(2, (deleted.snackbar as PastSnackbar.AllDeleted).count)
        assertNull(deleted.question)
        assertEquals(listOf(pills), live())

        model.undo(checkNotNull(deleted.snackbar))
        // The snackbar and the rows reach the screen's state each by itself, on the thread that changed it: wait for the
        // state that has both.
        val back = model.state.await { it.rows.size == 2 && it.snackbar == null }
        assertEquals(listOf(late, early), back.rows.map { it.reminder })
        // Undo counts from now: they stay past.
        entryBecomes(early.id, ReminderEntry(mark = monday(12)))
        entryBecomes(late.id, ReminderEntry(mark = monday(12)))
    }

    @Test
    fun deleteAllThatTheDatabaseRefusesChangesNothingAndSaysSo() {
        val early = add("Early", schedule(Repeat.ONCE, MONDAY, 10))
        val late = add("Late", schedule(Repeat.ONCE, MONDAY, 11))
        clockTo(monday(12))
        book.update(listOf(early.id, late.id)) { _, entry -> entry.copy(mark = monday(12)) }
        val model = past()
        model.rows(2)
        database.refuseWritesTo(ReminderEntity.TABLE)
        model.askDeleteAll()
        model.state.await { it.question != null }
        model.confirmDeleteAll()

        val screen = model.state.await { it.snackbar != null }
        assertTrue(screen.snackbar is PastSnackbar.CouldNotChange)
        assertNull(screen.question)
        assertEquals(listOf(late, early), screen.rows.map { it.reminder })
        assertEquals(ReminderEntry(mark = monday(12)), book.entryOf(early.id))
        // It offers no Undo.
        model.undo(checkNotNull(screen.snackbar))
        assertTrue(model.state.value.snackbar is PastSnackbar.CouldNotChange)
    }

    @Test
    fun anUndoOfDeleteAllThatTheDatabaseRefusesChangesNothingAndSaysSo() {
        val early = add("Early", schedule(Repeat.ONCE, MONDAY, 10))
        clockTo(monday(12))
        book.update(early.id) { it.copy(mark = monday(12)) }
        val model = past()
        model.rows(1)
        model.askDeleteAll()
        model.state.await { it.question != null }
        model.confirmDeleteAll()
        val deleted = checkNotNull(model.state.await { it.snackbar is PastSnackbar.AllDeleted }.snackbar)

        database.refuseWritesTo(ReminderEntity.TABLE)
        model.undo(deleted)

        // The list is read again on Room's thread, so it can be empty only after the snackbar shows.
        model.state.await { it.snackbar is PastSnackbar.CouldNotChange && it.rows.isEmpty() }
        assertEquals(emptyList<Reminder>(), live())
    }

    /** A second **Delete all** can end in the moment the first snackbar is pressed or goes, before the screen shows the second one. */
    @Test
    fun anOlderSnackbarOfPastThatIsUndoneOrGoesLeavesTheNewerOneWithItsUndo() {
        clockTo(monday(12))
        val model = past()
        val early = add("Early", schedule(Repeat.ONCE, MONDAY, 10))
        val older = model.deleteAll(early)
        val late = add("Late", schedule(Repeat.ONCE, MONDAY, 11))
        val newer = model.deleteAll(late)

        // The end of the older one leaves the newer one.
        model.snackbarDismissed(older)
        stays(A_MOMENT) { model.state.value.snackbar == newer }

        // Undo in the older one brings back its own reminder, and leaves the newer one.
        model.undo(older)
        model.state.await { it.rows.map { row -> row.reminder } == listOf(early) }
        stays(A_MOMENT) { model.state.value.snackbar == newer }

        model.undo(newer)
        model.state.await { it.rows.map { row -> row.reminder } == listOf(late, early) && it.snackbar == null }

        // The end of the newest one clears it.
        model.askDeleteAll()
        model.confirmDeleteAll()
        model.snackbarDismissed(checkNotNull(model.state.await { it.snackbar != null }.snackbar))
        model.state.await { it.snackbar == null }
    }

    @Test
    fun deleteAllLeavesAReminderSnoozedWhileTheQuestionWasOpen() {
        val early = add("Early", schedule(Repeat.ONCE, MONDAY, 10))
        val late = add("Late", schedule(Repeat.ONCE, MONDAY, 11))
        clockTo(monday(12))
        book.update(listOf(early.id, late.id)) { _, entry -> entry.copy(mark = monday(12)) }
        val model = past()
        model.rows(2)
        model.askDeleteAll()
        assertEquals(2, model.state.await { it.question != null }.question!!.count)

        // Snooze 10 min on the notification of "Late" while the question is open: it is upcoming again.
        val snoozeEnd = millisAt(monday(12, 10), UTC)
        book.update(late.id) { it.copy(snoozeMillis = snoozeEnd) }
        model.confirmDeleteAll()

        val deleted = model.state.await { it.snackbar != null }
        assertEquals("only the one still past", 1, (deleted.snackbar as PastSnackbar.AllDeleted).count)
        assertEquals(listOf("Late"), live().map { it.title })
        assertEquals("its snooze stays", snoozeEnd, book.entryOf(late.id).snoozeMillis)
    }

    @Test
    fun deleteAllClosesAFormOnlyIfItsReminderWasDeleted() {
        val early = add("Early", schedule(Repeat.ONCE, MONDAY, 10))
        val late = add("Late", schedule(Repeat.ONCE, MONDAY, 11))
        clockTo(monday(12))
        book.update(listOf(early.id, late.id)) { _, entry -> entry.copy(mark = monday(12)) }
        val model = past()
        model.rows(2)
        val onLate = form()
        onLate.openEdit(late)
        onLate.onTitleChange("Late, and more")
        val onEarly = form()
        onEarly.openEdit(early)
        model.askDeleteAll()
        model.state.await { it.question != null }

        // Snooze 10 min on the notification of "Late" while the question is open: it stays, and so does its form.
        book.update(late.id) { it.copy(snoozeMillis = millisAt(monday(12, 10), UTC)) }
        model.confirmDeleteAll()

        model.state.await { it.snackbar != null }
        assertNull("the form of the deleted reminder closed", onEarly.state.await { it.form == null }.form)
        assertEquals("the unsaved title stays", "Late, and more", onLate.state.value.form?.title)
    }

    /**
     * The form of Upcoming stays open on "Call the bank" while the user is
     * on Past, where the reminder is deleted from its own form. The form of
     * Upcoming closes too: a Save there could write nothing, and the typed
     * change would be lost without a word.
     */
    @Test
    fun aFormOpenOnAReminderDeletedFromTheOtherFormCloses() {
        val bank = add("Call the bank", schedule(Repeat.ONCE, MONDAY, 14))
        val other = add("Pills", pills())
        val upcomingForm = form()
        upcomingForm.openEdit(bank)
        upcomingForm.onTitleChange("Call the bank about the card")
        val otherForm = form()
        otherForm.openEdit(other)
        val pastForm = form()
        pastForm.openEdit(bank)

        pastForm.delete()

        assertNull("the form on the deleted reminder closed", upcomingForm.state.await { it.form == null }.form)
        assertEquals("a form on another reminder stays", "Pills", otherForm.state.value.form?.title)
        assertEquals(listOf(other), live())
    }

    @Test
    fun deleteAllWithNoPastReminderAsksNothing() {
        val model = past()
        assertTrue(model.state.await { it.loaded }.isEmpty)
        model.askDeleteAll()
        assertNull(model.state.value.question)
        assertFalse(model.state.value.canDeleteAll)
    }

    // The form.

    @Test
    fun aNewReminderIsOnceTodayAtTheNextFullHour() {
        val model = form()
        model.openNew()

        val open = model.openForm()
        assertEquals(ReminderForm(null, "", Repeat.ONCE, MONDAY, Weekdays.NONE, 10 * 60, first = Schedule(Repeat.ONCE, MONDAY, 10 * 60)), open)
        assertFalse(open.isEdit)
        assertEquals(monday(10), model.state.value.next)

        // At 23:10 that is tomorrow at 00:00.
        val late = FormRules.newForm(readingAt(monday(23, 10), UTC))
        assertEquals(MONDAY.plusDays(1), late.date)
        assertEquals(0, late.minuteOfDay)
    }

    @Test
    fun aNewReminderIsSavedTrimmedAndTheSnackbarSaysWhenItShows() {
        val model = form()
        model.openNew()
        model.onTitleChange("  Call the bank  ")
        model.onTimeChange(LocalTime.of(14, 0))
        model.save()

        val screen = model.state.await { it.form == null && it.snackbar != null }
        assertEquals(FormSnackbar.Saved(monday(14)), screen.snackbar)
        val stored = live().single()
        assertEquals("Call the bank", stored.title)
        assertEquals(CALL_THE_BANK, stored.schedule)
        assertEquals(ReminderEntry(mark = monday(9, 30)), book.entryOf(stored.id))
    }

    @Test
    fun everySaveTellsTheQuestionForNotificationsAlsoOneWithNoChangeButNotAWrongOne() {
        val saves = AtomicInteger()
        val model = ReminderFormViewModel(repository, time, now, Dispatchers.Unconfined, onSaved = { saves.incrementAndGet() })
        model.openNew()
        model.onTitleChange("Pills")
        model.save()
        val saved = checkNotNull(model.state.await { it.form == null && it.snackbar != null }.snackbar)
        assertEquals(1, saves.get())

        // No change: nothing is written, and the question still follows (the owner's decision 9: after every save).
        model.snackbarDismissed(saved)
        model.openEdit(live().single())
        model.save()
        model.state.await { it.form == null }
        assertEquals(2, saves.get())
        // A wrong title: nothing is written, and it is no save.
        model.openEdit(live().single())
        model.onTitleChange(" ")
        model.save()
        model.openForm { it.titleError != null }

        assertEquals(2, saves.get())
    }

    @Test
    fun theLineNextOfAnUnchangedFormShowsTheSnooze() {
        val bank = add("Call the bank", schedule(Repeat.ONCE, MONDAY, 10))
        clockTo(monday(10, 5))
        val snoozeEnd = millisAt(monday(10, 12), UTC)
        book.update(bank.id) { ReminderEntry(mark = monday(10), snoozeMillis = snoozeEnd) }
        val model = form()

        model.openEdit(bank)

        assertEquals("the snooze, as Upcoming says it", monday(10, 12), model.state.await { it.next != null }.next)
        model.onTimeChange(LocalTime.of(11, 0))
        assertEquals("a new time counts as if saved now", monday(11), model.state.await { it.next == monday(11) }.next)
    }

    @Test
    fun aWrongTitleIsNamedAndNothingIsWritten() {
        val model = form()
        model.openNew()
        model.onTitleChange("   ")
        model.save()
        assertEquals(TitleProblem.EMPTY, model.openForm { it.titleError != null }.titleError)

        model.onTitleChange("x".repeat(201))
        assertEquals("the error follows what is typed", TitleProblem.TOO_LONG, model.openForm { it.titleError == TitleProblem.TOO_LONG }.titleError)
        model.save()
        model.onTitleChange("x".repeat(200))
        assertNull(model.openForm { it.titleError == null }.titleError)
        assertEquals(emptyList<Reminder>(), live())
    }

    @Test
    fun aLineBreakInTheTitleBecomesASpace() {
        val model = form()
        model.openNew()
        model.onTitleChange("Call\nthe bank")
        assertEquals("Call the bank", model.openForm().title)
    }

    @Test
    fun aOneTimeReminderInThePastIsRefused() {
        val model = form()
        model.openNew()
        model.onTitleChange("Too late")
        assertTrue("the picker refuses 09:30", model.timeHasPassed(LocalTime.of(9, 30)))
        assertFalse(model.timeHasPassed(LocalTime.of(9, 31)))

        // The time passes while the form is open.
        clock.setTo(monday(10, 0, 1))
        model.save()

        assertTrue(model.openForm { it.timeError }.timeError)
        assertEquals(emptyList<Reminder>(), live())
        model.onTimeChange(LocalTime.of(10, 1))
        assertFalse(model.openForm { !it.timeError }.timeError)
    }

    @Test
    fun theTimePickerRefusesNothingForARepeat() {
        val model = form()
        model.openNew()
        model.onRepeatChange(Repeat.DAILY)
        assertFalse(model.timeHasPassed(LocalTime.of(8, 0)))
    }

    @Test
    fun everyWeekSelectsTheDayOfTheDateAndNeedsADay() {
        val model = form()
        model.openNew()
        model.onTitleChange("Gym")
        model.onRepeatChange(Repeat.WEEKLY)
        assertEquals(Weekdays.of(DayOfWeek.MONDAY), model.openForm { it.repeat == Repeat.WEEKLY }.weekdays)

        model.onDayChange(DayOfWeek.MONDAY, chosen = false)
        assertNull("no day, no next", model.state.await { it.form?.weekdays == Weekdays.NONE }.next)
        model.save()
        assertTrue(model.openForm { it.daysError }.daysError)

        model.onDayChange(DayOfWeek.WEDNESDAY, chosen = true)
        assertFalse(model.openForm { !it.daysError }.daysError)
        assertEquals(day(2, 10), model.state.await { it.next != null }.next)
    }

    @Test
    fun everyDayAndEveryWeekStartOnTheDayTheyAreSaved() {
        val model = form()
        model.openNew()
        model.onTitleChange("Pills")
        model.onDateChange(MONDAY.plusDays(10))
        model.onRepeatChange(Repeat.DAILY)
        model.save()

        model.state.await { it.form == null }
        assertEquals(Schedule(Repeat.DAILY, MONDAY, 10 * 60), live().single().schedule)
    }

    @Test
    fun theDatePickerGoesFromTodayTo2100() {
        val model = form()
        model.openNew()
        model.onDateChange(MONDAY.minusDays(1))
        assertEquals(MONDAY, model.openForm().date)
        model.onDateChange(LocalDate.of(2101, 1, 1))
        assertEquals(LocalDate.of(2100, 12, 31), model.openForm { it.date.year == 2100 }.date)
    }

    @Test
    fun withAClockPast2100TheDatePickerOffersOnlyToday() {
        val today = LocalDate.of(2101, 1, 5)
        clockTo(today.atTime(9, 30))
        val model = form()
        model.openNew()
        model.onDateChange(today.plusDays(1))
        assertEquals(today, model.openForm().date)
        model.onDateChange(LocalDate.of(2100, 12, 31))
        assertEquals(today, model.openForm().date)
    }

    @Test
    fun withAClockBefore1970AReminderIsSavedOnTheFirstDayRemindersKeeps() {
        clockTo(LocalDateTime.of(1969, 12, 31, 9, 30))
        assertEquals(LocalDate.EPOCH, upcoming().state.value.today)
        val model = form()
        model.openNew()
        assertEquals(LocalDate.EPOCH, model.openForm().date)
        model.onTitleChange("Call the bank")
        model.save()
        model.state.await { it.form == null }

        for ((title, repeat) in listOf("Pills" to Repeat.DAILY, "Gym" to Repeat.WEEKLY)) {
            model.openNew()
            model.onTitleChange(title)
            model.onRepeatChange(repeat)
            // The state can show the closed form of the round before a moment longer: seen open first, a closed form means it was saved.
            model.openForm { it.title == title }
            model.save()
            model.state.await { it.form == null }
        }

        assertEquals(setOf("Call the bank", "Pills", "Gym"), live().map { it.title }.toSet())
        assertEquals(setOf(LocalDate.EPOCH), live().map { it.schedule.date }.toSet())
    }

    @Test
    fun withAClockPastTheYear9999ASaveKeepsTheLastDayRemindersKeeps() {
        clockTo(LocalDateTime.of(10_000, 1, 5, 9, 30))
        val lastDay = LocalDate.of(9999, 12, 31)
        assertEquals(lastDay, upcoming().state.value.today)
        val model = form()
        model.openNew()
        model.onTitleChange("Pills")
        model.save()
        // Once, on the last day: its time has passed, and the form says so.
        assertEquals(lastDay, model.openForm { it.timeError }.date)

        model.onRepeatChange(Repeat.DAILY)
        model.save()
        model.state.await { it.form == null }
        assertEquals(Schedule(Repeat.DAILY, lastDay, 10 * 60), live().single().schedule)
    }

    @Test
    fun eachSaveRefusedForTheTitleAsksTheScreenToShowIt() {
        val model = form()
        model.openNew()
        model.save()
        assertEquals(1, model.openForm { it.titleError != null }.titleRefusals)
        model.save()
        assertEquals("also with the same words", 2, model.openForm { it.titleRefusals == 2 }.titleRefusals)

        // Every week with no day: another field is wrong, not the title.
        model.onTitleChange("Gym")
        model.onRepeatChange(Repeat.WEEKLY)
        model.onDayChange(DayOfWeek.MONDAY, chosen = false)
        model.save()
        assertEquals(2, model.openForm { it.daysError }.titleRefusals)
    }

    @Test
    fun aSaveWithNoChangeWritesNothing() {
        val pills = add("Pills", pills(from = MONDAY.minusDays(30)))
        val model = form()
        model.openEdit(pills)
        val open = model.openForm()
        assertTrue(open.isEdit)
        assertEquals("the date of Every day is not shown: the row starts today", MONDAY, open.date)

        model.save()

        model.state.await { it.form == null }
        assertNull(model.state.value.snackbar)
        assertEquals(1L, database.reminders().let { runBlocking { it.find(pills.id)!!.changeNumber } })
    }

    @Test
    fun aNewTitleAloneKeepsAPastTime() {
        val bank = add("Call the bank", CALL_THE_BANK)
        clockTo(monday(15))
        book.update(bank.id) { it.copy(mark = monday(14)) }
        val model = form()
        model.openEdit(bank)
        model.onTitleChange("Call the bank again")
        model.save()

        model.state.await { it.form == null }
        assertEquals("Call the bank again", live().single().title)
        assertEquals(CALL_THE_BANK, live().single().schedule)
        assertNull("it does not show again, so no snackbar", model.state.value.snackbar)
    }

    @Test
    fun aNewTitleAloneKeepsATimeThatAnotherFormChangedMeanwhile() {
        val bank = add("Call the bank", CALL_THE_BANK)
        clockTo(monday(8))
        val upcoming = form()
        upcoming.openEdit(bank)
        val past = form()
        past.openEdit(bank)
        past.onTimeChange(LocalTime.of(16, 0))
        past.save()
        past.state.await { it.form == null }
        val rescheduled = live().single().schedule

        upcoming.onTitleChange("Call the bank about the card")
        upcoming.save()

        upcoming.state.await { it.form == null }
        assertEquals("Call the bank about the card", live().single().title)
        assertEquals("the time the other form saved stays", rescheduled, live().single().schedule)
        assertEquals(16 * 60, rescheduled.minuteOfDay)
    }

    @Test
    fun aNewTimeAloneKeepsATitleThatAnotherFormChangedMeanwhile() {
        val bank = add("Call the bank", CALL_THE_BANK)
        clockTo(monday(8))
        val upcoming = form()
        upcoming.openEdit(bank)
        val past = form()
        past.openEdit(bank)
        past.onTitleChange("Call the clinic")
        past.save()
        past.state.await { it.form == null }

        upcoming.onTimeChange(LocalTime.of(16, 0))
        upcoming.save()

        upcoming.state.await { it.form == null }
        assertEquals("the title the other form saved stays", "Call the clinic", live().single().title)
        assertEquals(16 * 60, live().single().schedule.minuteOfDay)
    }

    @Test
    fun aNewTimeCountsFromNow() {
        val pills = add("Pills", pills(from = MONDAY.minusDays(30)))
        book.update(pills.id) { ReminderEntry(mark = monday(9), snoozeMillis = 1L, showingMillis = 2L) }
        clockTo(monday(9, 45))
        val model = form()
        model.openEdit(pills)
        model.onTimeChange(LocalTime.of(9, 50))
        model.save()

        assertEquals(FormSnackbar.Saved(monday(9, 50)), model.state.await { it.snackbar != null }.snackbar)
        assertEquals(Schedule(Repeat.DAILY, MONDAY, 9 * 60 + 50), live().single().schedule)
        assertEquals(ReminderEntry(mark = monday(9, 45)), book.entryOf(pills.id))
    }

    @Test
    fun the501stReminderIsRefusedAndTheFormStays() {
        runBlocking { repeat(ReminderLimits.MOST_REMINDERS) { repository.add("Reminder $it", pills()) } }
        val model = form()
        model.openNew()
        model.onTitleChange("One more")
        model.save()

        val open = model.openForm { it.limitError }
        assertFalse(open.saving)
        assertEquals("One more", open.title)
        assertEquals(ReminderLimits.MOST_REMINDERS, live().size)
    }

    @Test
    fun aSaveTheDatabaseRefusesKeepsTheFormOpenWithWhatWasTyped() {
        database.refuseWritesTo(ReminderEntity.TABLE)
        val model = form()
        model.openNew()
        model.onTitleChange("Call the bank")
        model.save()

        // The form is a sheet over the bottom of the screen, so it says so itself, not in a snackbar.
        val screen = model.state.await { it.form?.saveFailed == true }
        assertNull(screen.snackbar)
        assertEquals(listOf("Call the bank", false), listOf(screen.form!!.title, screen.form.saving))
        assertEquals(emptyList<Reminder>(), live())

        // The next Save tries again, and the words go.
        database.acceptWritesTo(ReminderEntity.TABLE)
        model.save()
        assertTrue(model.state.await { it.form == null }.snackbar is FormSnackbar.Saved)
        assertEquals(listOf("Call the bank"), live().map { it.title })
    }

    @Test
    fun aChangeTheDatabaseRefusesKeepsTheFormOpenAndTheReminderAsItWas() {
        val pills = add("Pills", pills())
        database.refuseWritesTo(ReminderEntity.TABLE)
        val model = form()
        model.openEdit(pills)
        model.onTitleChange("Vitamins")
        model.onTimeChange(LocalTime.of(10, 0))
        model.save()

        val open = model.openForm { it.saveFailed }
        assertEquals(listOf("Vitamins", 10 * 60, false), listOf(open.title, open.minuteOfDay, open.saving))
        assertEquals(listOf(pills), live())
        assertEquals(ReminderEntry(mark = monday(9, 30)), book.entryOf(pills.id))
    }

    @Test
    fun aDeleteTheDatabaseRefusesChangesNothingAndSaysSo() {
        val pills = add("Pills", pills())
        val model = form()
        model.openEdit(pills)
        database.refuseWritesTo(ReminderEntity.TABLE)
        model.delete()

        val screen = model.state.await { it.snackbar != null }
        assertTrue(screen.snackbar is FormSnackbar.CouldNotChange)
        assertNull(screen.form)
        assertEquals(listOf(pills), live())
        assertEquals(ReminderEntry(mark = monday(9, 30)), book.entryOf(pills.id))
    }

    @Test
    fun anUndoTheDatabaseRefusesChangesNothingAndSaysSo() {
        val pills = add("Pills", pills())
        val model = form()
        model.openEdit(pills)
        model.delete()
        val deleted = checkNotNull(model.state.await { it.snackbar is FormSnackbar.Deleted }.snackbar)

        database.refuseWritesTo(ReminderEntity.TABLE)
        model.undo(deleted)

        model.state.await { it.snackbar is FormSnackbar.CouldNotChange }
        assertEquals(emptyList<Reminder>(), live())
    }

    @Test
    fun deleteClosesTheFormAndUndoBringsTheReminderBack() {
        val pills = add("Pills", pills())
        val model = form()
        model.openEdit(pills)
        model.delete()

        val deleted = checkNotNull(model.state.await { it.form == null && it.snackbar != null }.snackbar)
        assertEquals(FormSnackbar.Deleted(pills.id), deleted)
        assertEquals(emptyList<Reminder>(), live())

        model.undo(deleted)
        assertNull(model.state.await { it.snackbar == null }.snackbar)
        liveBecomes(listOf(pills))
        entryBecomes(pills.id, ReminderEntry(mark = monday(9, 30)))
    }

    /** A second delete can end in the moment the first snackbar is pressed or goes, before the screen shows the second one. */
    @Test
    fun anOlderSnackbarThatIsUndoneOrGoesLeavesTheNewerOneWithItsUndo() {
        val bank = add("Call the bank", schedule(Repeat.ONCE, MONDAY, 14))
        val pills = add("Pills", pills())
        val model = form()
        val older = model.delete(bank)
        val newer = model.delete(pills)

        // The end of the older one leaves the newer one.
        model.snackbarDismissed(older)
        stays(A_MOMENT) { model.state.value.snackbar == newer }

        // Undo in the older one brings back its own reminder, and leaves the newer one.
        model.undo(older)
        liveBecomes(listOf(bank))
        stays(A_MOMENT) { model.state.value.snackbar == newer }

        model.undo(newer)
        liveBecomes(listOf(bank, pills))
        model.state.await { it.snackbar == null }

        // The end of the newest one clears it.
        model.snackbarDismissed(model.delete(pills))
        model.state.await { it.snackbar == null }
    }

    /**
     * While Save writes, the form takes no change, so nothing typed after
     * the tap is shown and then lost when the form closes. The test holds
     * the database's write lock on another thread, so the save waits.
     */
    @Test
    fun whileSaveWritesTheFormTakesNoChange() {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking {
                database.withWriteTransaction {
                    held.countDown()
                    release.await()
                }
            }
        }
        held.await()
        val model = form()
        model.openNew()
        model.onTitleChange("Call the bank")
        model.save()

        model.state.await { it.form?.saving == true }
        model.onTitleChange("Call the bank tomorrow")
        model.onRepeatChange(Repeat.DAILY)
        val waiting = checkNotNull(model.state.value.form)
        assertEquals("Call the bank", waiting.title)
        assertEquals(Repeat.ONCE, waiting.repeat)

        release.countDown()
        holder.join()
        model.state.await { it.form == null && it.snackbar != null }
        assertEquals(listOf("Call the bank"), live().map { it.title })
    }

    /**
     * A form opened while another one is being saved stays when that save
     * ends, with what was typed in it: the end of a save closes only the
     * form it saved. On a tablet the list is beside the form, so a row can
     * be tapped while Save writes.
     */
    @Test
    fun aFormOpenedWhileAnotherIsSavedStaysWhenTheSaveEnds() {
        val pills = add("Pills", pills())
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking {
                database.withWriteTransaction {
                    held.countDown()
                    release.await()
                }
            }
        }
        held.await()
        val model = form()
        model.openNew()
        model.onTitleChange("Call the bank")
        model.save()
        model.state.await { it.form?.saving == true }

        model.openEdit(pills)
        model.onTitleChange("Vitamins")
        release.countDown()
        holder.join()

        val screen = model.state.await { it.snackbar != null }
        assertEquals(pills.id, screen.form?.reminderId)
        assertEquals("Vitamins", screen.form?.title)
        assertEquals(setOf("Pills", "Call the bank"), live().map { it.title }.toSet())
    }

    /**
     * Cancel while Save writes does nothing: the write has begun, so
     * closing the form then would say that nothing is written while it
     * is. The form closes when the save ends, with its snackbar.
     */
    @Test
    fun cancelWhileSaveWritesDoesNothing() {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking {
                database.withWriteTransaction {
                    held.countDown()
                    release.await()
                }
            }
        }
        held.await()
        val model = form()
        model.openNew()
        model.onTitleChange("Call the bank")
        model.save()
        model.state.await { it.form?.saving == true }

        model.cancel()
        assertEquals(true, model.state.value.form?.saving)
        release.countDown()
        holder.join()

        model.state.await { it.form == null && it.snackbar is FormSnackbar.Saved }
        assertEquals(listOf("Call the bank"), live().map { it.title })
    }

    /**
     * Delete while Save writes does nothing: the save of the edit has
     * begun, and a delete then would race it, so its Undo could be lost.
     * The form closes when the save ends, and the reminder stays.
     */
    @Test
    fun deleteWhileSaveWritesDoesNothing() {
        val pills = add("Pills", pills())
        holdingTheDatabase { release ->
            val model = form()
            model.openEdit(pills)
            model.onTitleChange("Vitamins")
            model.save()
            model.state.await { it.form?.saving == true }

            model.delete()
            assertEquals(true, model.state.value.form?.saving)
            release()

            model.state.await { it.form == null && it.snackbar is FormSnackbar.Saved }
            assertEquals(listOf("Vitamins"), live().map { it.title })
        }
    }

    /**
     * The sheet swiped away while Save writes is gone from the screen, so
     * its form closes at once, and the save goes on. A form opened then
     * opens a sheet of its own, and stays when the save ends.
     */
    @Test
    fun aSheetDismissedWhileSaveWritesClosesAtOnceAndTheSaveGoesOn() {
        holdingTheDatabase { release ->
            val model = form()
            model.openNew()
            model.onTitleChange("Call the bank")
            model.save()
            model.state.await { it.form?.saving == true }

            model.dismissSheet()
            model.state.await { it.form == null }
            model.openNew()
            model.onTitleChange("Water the plants")
            release()

            val screen = model.state.await { it.snackbar is FormSnackbar.Saved }
            assertEquals("Water the plants", screen.form?.title)
            assertEquals(listOf("Call the bank"), live().map { it.title })
        }
    }

    /**
     * A 501st reminder refused after its sheet was swiped away: the form
     * opens again with what was typed, and says why.
     */
    @Test
    fun aReminderRefusedFor500AfterTheSheetWasSwipedAwayOpensTheFormAgainWithWhatWasTyped() {
        runBlocking { repeat(ReminderLimits.MOST_REMINDERS) { repository.add("Reminder $it", pills()) } }
        val gate = Gate()
        val model = form(gate)
        model.openNew()
        model.onTitleChange("One more")
        model.save()
        model.dismissSheet()
        gate.open()

        val open = model.state.await { it.form?.limitError == true && it.opening == 2 }.form!!
        assertEquals(listOf("One more", false), listOf(open.title, open.saving))
        assertEquals(ReminderLimits.MOST_REMINDERS, live().size)
    }

    /** A save the database refused after its sheet was swiped away: the form opens again with what was typed, and says so. */
    @Test
    fun aSaveRefusedAfterTheSheetWasSwipedAwayOpensTheFormAgainWithWhatWasTyped() {
        database.refuseWritesTo(ReminderEntity.TABLE)
        val gate = Gate()
        val model = form(gate)
        model.openNew()
        model.onTitleChange("Call the bank")
        model.save()
        model.dismissSheet()
        gate.open()

        val open = model.state.await { it.form?.saveFailed == true && it.opening == 2 }.form!!
        assertEquals(listOf("Call the bank", false), listOf(open.title, open.saving))
        assertEquals(emptyList<Reminder>(), live())
    }

    /** A refused save of a swiped-away sheet opens nothing once another form opened meanwhile. */
    @Test
    fun aRefusedSaveOfASwipedAwaySheetDoesNotOpenAgainAfterAnotherFormOpened() {
        runBlocking { repeat(ReminderLimits.MOST_REMINDERS) { repository.add("Reminder $it", pills()) } }
        val gate = Gate()
        val model = form(gate)
        model.openNew()
        model.onTitleChange("One more")
        model.save()
        model.dismissSheet()
        model.openNew()
        model.cancel()
        gate.open()

        model.state.await { it.opening == 2 }
        stays { model.state.value.form == null }
    }

    // "Discard your changes?"

    @Test
    fun aFormWithoutAChangeClosesAtOnce() {
        val gym = add("Gym", schedule(Repeat.WEEKLY, MONDAY, 18, 0, DayOfWeek.MONDAY))
        val model = form()
        val changes: List<Pair<String, (ReminderFormViewModel) -> Unit>> = listOf(
            "nothing" to {},
            "a space at the end" to { it.onTitleChange(it.openForm().title + " ") },
            "typed and erased" to { it.openForm().title.let { title -> it.onTitleChange("Dentist"); it.onTitleChange(title) } },
            "another repeat and back" to { it.openForm().repeat.let { repeat -> it.onRepeatChange(Repeat.MONTHLY); it.onRepeatChange(repeat) } },
        )
        for ((change, make) in changes) for (open in listOf<() -> Unit>(model::openNew, { model.openEdit(gym) })) {
            open()
            make(model)
            model.dismissSheet()
            assertNull(change, model.state.await { it.form?.asksDiscard != false }.form)
        }
        // A Save that a wrong title stopped is no change either.
        model.openNew()
        model.save()
        model.openForm { it.titleError != null }
        model.dismissSheet()
        assertNull(model.state.await { it.form?.asksDiscard != false }.form)
    }

    @Test
    fun aFormWithAChangeAsksBeforeItCloses() {
        val gym = add("Gym", schedule(Repeat.WEEKLY, MONDAY, 18, 0, DayOfWeek.MONDAY))
        val dentist = add("Dentist", CALL_THE_BANK)
        val model = form()
        val title: (ReminderFormViewModel) -> Unit = { it.onTitleChange("Vitamins") }
        val repeat: (ReminderFormViewModel) -> Unit = { it.onRepeatChange(Repeat.YEARLY) }
        val time: (ReminderFormViewModel) -> Unit = { it.onTimeChange(LocalTime.of(19, 0)) }
        val date: (ReminderFormViewModel) -> Unit = { it.onDateChange(MONDAY.plusDays(3)) }
        val day: (ReminderFormViewModel) -> Unit = { it.onDayChange(DayOfWeek.FRIDAY, true) }
        val forms: List<Pair<() -> Unit, List<(ReminderFormViewModel) -> Unit>>> = listOf(
            model::openNew to listOf(title, repeat, time, date),
            { model.openEdit(dentist) } to listOf(title, repeat, time, date),
            { model.openEdit(gym) } to listOf(title, repeat, time, day),
        )
        forms.forEachIndexed { form, (open, changes) ->
            changes.forEachIndexed { change, make ->
                open()
                make(model)
                val typed = model.openForm()
                model.dismissSheet()
                val asks = model.state.await { it.form?.asksDiscard != false }.form
                assertEquals("Form $form, change $change", typed.copy(asksDiscard = true), asks)
                model.keepEditing()
                assertEquals(typed, model.openForm { !it.asksDiscard })
                model.dismissSheet()
                model.openForm { it.asksDiscard }
                model.discard()
                model.state.await { it.form == null }
            }
        }
        assertEquals(listOf(gym, dentist), live().sortedBy { it.title == "Dentist" })
    }

    /** The sheet is on its way down then, and a second press or a late one can still come. */
    @Test
    fun underTheQuestionNothingElseOfTheFormCounts() {
        val dentist = add("Dentist", CALL_THE_BANK)
        val model = form()
        model.openEdit(dentist)
        model.onTitleChange("Vitamins")
        model.discard()
        model.dismissSheet()
        model.dismissSheet()
        val asked = model.openForm { it.asksDiscard }

        model.onTitleChange("Dentist")
        model.save()
        model.delete()
        model.cancel()
        stays(A_MOMENT) { model.state.value.form == asked }
        assertEquals(listOf(dentist), live())
    }

    /** The sheet slides for a moment after a swipe, and the save can be refused in it: the form is here still, and must not go without a word. */
    @Test
    fun aSaveRefusedWhileTheSheetStillSlidesDownAsksBeforeTheFormCloses() {
        database.refuseWritesTo(ReminderEntity.TABLE)
        val model = form()
        model.openNew()
        model.onTitleChange("Call the bank")
        model.save()
        model.openForm { it.saveFailed }
        model.dismissSheet()

        model.openForm { it.asksDiscard }
        model.keepEditing()
        val open = model.state.await { it.form?.asksDiscard == false }
        assertEquals(listOf("Call the bank", true, 1), listOf(open.form?.title, open.form?.saveFailed, open.opening))
    }

    @Test
    fun aFormWhoseSaveWasRefusedAsksAlsoWithItsFirstTitleAgain() {
        val dentist = add("Dentist", CALL_THE_BANK)
        database.refuseWritesTo(ReminderEntity.TABLE)
        val model = form()
        model.openEdit(dentist)
        model.onTitleChange("Vitamins")
        model.save()
        model.openForm { it.saveFailed }
        model.onTitleChange("Dentist")
        model.dismissSheet()
        model.openForm { it.asksDiscard }
    }

    /** From 840dp the list stands beside the form, and a tap there opens another one in its place. */
    @Test
    fun aTapOnTheListBesideAFormWithAChangeAsksAndDiscardOpensTheOther() {
        val dentist = add("Dentist", CALL_THE_BANK)
        val pills = add("Pills", pills())
        val model = form()
        for ((tap, title) in listOf<Pair<() -> Unit, String>>({ model.openEdit(pills) } to "Pills", model::openNew to "")) {
            model.openEdit(dentist)
            model.onTitleChange("Vitamins")
            tap()
            assertEquals("Vitamins", model.openForm { it.asksDiscard }.title)
            model.keepEditing()
            model.openForm { !it.asksDiscard }
            tap()
            model.openForm { it.asksDiscard }
            val before = model.state.value.opening
            model.discard()
            val open = model.state.await { it.form?.asksDiscard == false }
            assertEquals(listOf(title, before + 1), listOf(open.form?.title, open.opening))
            // With no change it makes way at once.
            model.openEdit(dentist)
            assertEquals("Dentist", model.openForm { it.reminderId == dentist.id }.title)
            model.cancel()
        }

        // What was tapped once and not opened does not open later.
        model.openEdit(dentist)
        model.onTitleChange("Vitamins")
        model.openEdit(pills)
        model.keepEditing()
        model.dismissSheet()
        model.openForm { it.asksDiscard }
        model.discard()
        model.state.await { it.form == null }
        assertEquals(setOf(dentist, pills), live().toSet())
    }

    /** Two rows tapped at once, before the question is on the screen: the second tap is no answer to it. */
    @Test
    fun aSecondTapOnTheListBesideAFormWithAChangeStillAsks() {
        val dentist = add("Dentist", CALL_THE_BANK)
        val pills = add("Pills", pills())
        val model = form()
        model.openEdit(dentist)
        model.onTitleChange("Vitamins")
        model.openNew()
        model.openEdit(pills)
        assertEquals("Vitamins", model.openForm { it.asksDiscard }.title)
        model.discard()
        assertEquals("Pills", model.openForm { !it.asksDiscard }.title)
    }

    @Test
    fun aReminderDeletedElsewhereClosesItsFormAlsoUnderTheQuestion() {
        val dentist = add("Dentist", CALL_THE_BANK)
        val model = form()
        model.openEdit(dentist)
        model.onTitleChange("Vitamins")
        model.dismissSheet()
        model.openForm { it.asksDiscard }
        runBlocking { repository.delete(listOf(dentist.id)) }
        model.state.await { it.form == null }
    }

    /** Each form opened is counted, so the screen starts it afresh, also a new form opened over a new form. */
    @Test
    fun eachFormOpenedIsCounted() {
        val pills = add("Pills", pills())
        val model = form()
        model.openNew()
        model.state.await { it.opening == 1 && it.form != null }
        model.openNew()
        model.state.await { it.opening == 2 }
        model.openEdit(pills)
        model.state.await { it.opening == 3 && it.form?.reminderId == pills.id }
    }

    /** The count starts again after Android stopped Reminders, so the ID tells the screen that its kept picker is of an earlier run. */
    @Test
    fun eachViewModelOfTheFormHasAnIdOfItsOwn() = assertNotEquals(form().id, form().id)

    /** Runs [test] while another thread holds the database's write lock, so that a save waits until [test] calls its release. */
    private fun holdingTheDatabase(test: (release: () -> Unit) -> Unit) {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = thread {
            runBlocking {
                database.withWriteTransaction {
                    held.countDown()
                    release.await()
                }
            }
        }
        held.await()
        try {
            test {
                release.countDown()
                holder.join()
            }
        } finally {
            release.countDown()
            holder.join()
        }
    }

    @Test
    fun cancelWritesNothing() {
        val model = form()
        model.openNew()
        model.onTitleChange("Not saved")
        model.cancel()
        model.state.await { it.form == null }
        assertEquals(emptyList<Reminder>(), live())
    }

    /**
     * Work of a ViewModel that waits until [open], then runs one task at a
     * time on another thread, as on the main thread. A test swipes a sheet
     * away before a Save's write has even started. Holding the database's
     * writer does not wait for sure here: Room finds a connection by the
     * thread first, and with `Dispatchers.Unconfined` a thread can keep a
     * connection that another coroutine holds.
     */
    private class Gate : CoroutineDispatcher() {
        private val after = Dispatchers.Default.limitedParallelism(1)
        private val waiting = ArrayList<Pair<CoroutineContext, Runnable>>()
        private var isOpen = false

        override fun dispatch(context: CoroutineContext, block: Runnable) = synchronized(this) {
            if (isOpen) after.dispatch(context, block) else waiting += context to block
        }

        /** Runs the work that waited, in order, and all work from now on. */
        fun open() = synchronized(this) {
            isOpen = true
            waiting.forEach { (context, block) -> after.dispatch(context, block) }
            waiting.clear()
        }
    }

    private companion object {
        /** Long enough for a snackbar that goes to leave the state too, in milliseconds. Its write runs at once. */
        const val A_MOMENT = 300L
    }
}
