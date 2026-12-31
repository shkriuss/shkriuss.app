package app.shkriuss.feature.repairs

import androidx.lifecycle.SavedStateHandle
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.Money
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.feature.repairs.data.ThingEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner

/**
 * The entry form without its photos, and **Log it**
 * (docs/apps/repairs/spec.md, "The entry form", "The next one" and "When
 * things go wrong"). Each test runs with the work where the press is, and
 * with the work on other threads, as in the app.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class EntryFormViewModelTest(onThreads: Boolean) {
    private val screens = TestScreens(onThreads)
    private val repairs = screens.repairs
    private val saved = SavedStateHandle()
    private val model = screens.form(saved)

    private val full = content(kind = EntryKind.SERVICE, day = TODAY.minusDays(3), cost = gel(123_450), note = "5W-30", next = NEXT_YEAR)

    @After
    fun close() = screens.close()

    private val open: EntryForm get() = checkNotNull(model.form.value) { "No form is open" }

    private fun openNew(thing: String = OTHER, of: EntryFormViewModel = model): EntryForm {
        of.openNew(thing)
        return checkNotNull(of.form.waitFor { it != null })
    }

    private fun openEdit(id: String, of: EntryFormViewModel = model): EntryForm {
        of.openEdit(id)
        return checkNotNull(of.form.waitFor { it != null })
    }

    private fun waitUntilClosed(of: EntryFormViewModel = model) {
        of.form.waitFor { it == null }
    }

    private fun waitForMessage(message: RepairsMessage) {
        screens.snackbars.current.waitFor { it == message }
    }

    private fun entries(): List<Entry> = runBlocking { repairs.database.entries().shownWithNext() + repairs.repository.currentThing(OTHER).entries }
        .map { it.id }.distinct().map { checkNotNull(repairs.entry(it)) }

    /** Saves the open form, and waits until it closed. */
    private fun save() {
        model.save()
        waitUntilClosed()
    }

    // Opening and saving

    @Test
    fun aNewFormIsARepairOfTodayWithNothingElse() {
        val car = repairs.addThing("Car")
        val fields = openNew(car).fields
        assertEquals(EntryFields("", EntryKind.REPAIR, car, TODAY, "", "GBP", "", null), fields)
        val screen = model.screen.waitFor { it.thing != null }
        assertEquals("Car", screen.thing?.name)
        assertEquals(TODAY, screen.today)
        assertTrue(screen.canAddNext)
        assertFalse(screen.offersLogIt)
    }

    @Test
    fun saveAddsWhatWasTyped() {
        val car = repairs.addThing("Car")
        openNew(car)
        model.onTitleChange("  Oil change ")
        model.onKindChange(EntryKind.SERVICE)
        model.onDayChange(TODAY.minusDays(3))
        model.onCostChange("1234.50")
        model.onCurrencyChange("GEL")
        model.onNoteChange("\n5W-30\r\nfilter ")
        model.addNext()
        model.save()
        waitForMessage(RepairsMessage.EntryAdded)
        waitUntilClosed()
        val stored = runBlocking { repairs.repository.currentThing(car) }.entries.single()
        assertEquals(
            EntryContent(car, EntryKind.SERVICE, "Oil change", TODAY.minusDays(3), gel(123_450), "5W-30\nfilter", NextOne(LocalDate.of(2027, 12, 21), 540)),
            repairs.entry(stored.id)?.content,
        )
        waitUntil { screens.ends == 1 }
    }

    @Test
    fun anEditedEntryOpensAsItIsStoredAndSavesOnlyTheChange() {
        val id = repairs.add(full)
        assertEquals(EntryFields("Oil change", EntryKind.SERVICE, OTHER, full.day, "1234.50", "GEL", "5W-30", NEXT_YEAR), openEdit(id).fields)
        model.onNoteChange("5W-40")
        // Another phone changes the cost while the form is open.
        repairs.entryRow(id).let { repairs.take(repairs.database.entries(), it.copy(record = it.record.after(9), costMinor = 5)) }
        save()
        assertEquals(full.copy(note = "5W-40", cost = gel(5)), repairs.entry(id)?.content)
        assertNull("Nothing says that it was saved", screens.snackbars.current.value)
    }

    @Test
    fun aSaveWithANextOneAsksForNotifications() {
        openNew()
        model.onTitleChange("Oil change")
        save()
        staysSo { screens.asks == 0 }
        val id = entries().single().id
        openEdit(id)
        model.addNext()
        save()
        waitUntil { screens.asks == 1 }
        openEdit(id)
        model.onNoteChange("5W-30")
        save()
        waitUntil { screens.asks == 2 }
        openNew()
        model.onTitleChange("Tyres")
        model.addNext()
        save()
        waitUntil { screens.asks == 3 }
        openEdit(id)
        model.removeNext()
        save()
        openEdit(id)
        save()
        staysSo { screens.asks == 3 }
    }

    /** Else a next one of 09:00 that Save took at 08:59:59 could count from 09:00, and never remind. */
    @Test
    fun aReminderCountsFromTheMomentForWhichSaveCheckedItsTime() {
        openNew()
        model.onTitleChange("Oil change")
        model.addNext()
        val saves = listOf<() -> Unit>({ model.save() }, { model.onNextMinuteChange(600); model.save() })
        saves.forEachIndexed { index, press ->
            if (index > 0) openEdit(entries().single().id)
            screens.work.stop()
            press()
            val pressed = repairs.clock.nowMillis
            repairs.clock.advanceBy(60_000)
            screens.work.go()
            waitUntilClosed()
            assertEquals(pressed, repairs.movesBegan.single())
            repairs.movesBegan.clear()
        }
    }

    @Test
    fun aSaveThatStoresNothingDoesNotAskForNotifications() {
        val id = repairs.add(full)
        openEdit(id)
        model.onNoteChange("5W-40")
        repairs.refuseWrites("entry")
        model.save()
        model.form.waitFor { it?.saveProblem != null }
        repairs.acceptWrites("entry")
        model.cancel()
        waitUntilClosed()
        openEdit(id)
        model.onNoteChange("5W-40")
        screens.work.stop()
        model.save()
        runBlocking { repairs.repository.deleteEntry(id) }
        screens.work.go()
        waitUntilClosed()
        staysSo { screens.asks == 0 }
    }

    @Test
    fun saveWithoutAChangeWritesNothing() {
        val id = repairs.add(full)
        val before = repairs.entryRow(id)
        openEdit(id)
        model.onTitleChange(" Oil change  ")
        model.onNoteChange("5W-30\n")
        // It does not even ask the database.
        repairs.hide("entry")
        save()
        repairs.bringBack("entry")
        assertEquals(before, repairs.entryRow(id))
    }

    @Test
    fun aDeletedEntryDoesNotOpen() {
        val id = repairs.add()
        runBlocking { repairs.repository.deleteEntry(id) }
        model.openEdit(id)
        staysSo { model.form.value == null }
    }

    @Test
    fun aRefusedReadOpensNoFormAndSaysSo() {
        val id = repairs.add()
        repairs.hide("entry")
        model.openEdit(id)
        waitForMessage(RepairsMessage.NotChanged)
        assertNull(model.form.value)
        repairs.bringBack("entry")
        // The snackbar can show a moment before a next press counts.
        waitUntil {
            model.openEdit(id)
            model.form.value != null
        }
    }

    @Test
    fun aSecondPressOpensNoSecondForm() {
        val id = repairs.add(full)
        screens.work.stop()
        model.openEdit(id)
        model.openNew(OTHER)
        screens.work.go()
        assertEquals(id, model.form.waitFor { it != null }?.entryId)
        model.openNew(OTHER)
        staysSo { model.form.value?.entryId == id }
    }

    // What Save refuses

    @Test
    fun aWrongFieldSaysWhyAndSaveWritesNothing() {
        openNew()
        model.onTitleChange(" ")
        model.onNoteChange("a".repeat(2_001))
        model.onCostChange("0")
        model.onDayChange(TODAY.plusDays(1))
        model.addNext()
        model.onNextDayChange(TODAY)
        model.onNextMinuteChange(720)
        assertEquals("No word before a Save", EntryProblems.NONE, open.problems)
        model.save()
        assertEquals(EntryProblems(TextProblem.MISSING, dayHasNotCome = true, AmountProblem.ZERO, TextProblem.TOO_LONG, nextHasPassed = true), open.problems)
        assertEquals(1, open.refusals)
        model.save()
        assertEquals("The screen goes to the first wrong field again", 2, open.refusals)

        model.onTitleChange("a".repeat(101))
        assertEquals("The words change with the field", TextProblem.TOO_LONG, open.problems.title)
        model.onTitleChange("Oil")
        model.onNoteChange("a")
        model.onDayChange(TODAY)
        model.onCostChange("")
        assertEquals(EntryProblems(nextHasPassed = true), open.problems)
        model.onNextMinuteChange(721)
        assertEquals(EntryProblems.NONE, open.problems)
        model.onCostChange("abc")
        assertEquals("A new fault waits for the next Save", EntryProblems.NONE, open.problems)
        staysSo { entries().isEmpty() }
    }

    @Test
    fun aDayAndANextOneThatWereStoredAreNotRefused() {
        val id = repairs.add(full.copy(day = TODAY.plusDays(5), next = NextOne(TODAY.minusDays(5), 540)))
        openEdit(id)
        model.onTitleChange("Oil and filter")
        save()
        assertEquals("Oil and filter", repairs.entry(id)?.content?.title)

        openEdit(id)
        model.onDayChange(TODAY.plusDays(4))
        model.onNextMinuteChange(541)
        model.save()
        assertEquals(EntryProblems(dayHasNotCome = true, nextHasPassed = true), open.problems)
        model.onDayChange(TODAY.plusDays(5))
        model.onNextMinuteChange(540)
        assertEquals("Back at what is stored", EntryProblems.NONE, open.problems)
    }

    @Test
    fun aTitleThatGoesAfterASaveSaysSoWithTheNextOne() {
        openNew()
        model.onTitleChange("Oil")
        model.onDayChange(TODAY.plusDays(1))
        model.save()
        model.onTitleChange("")
        assertEquals(EntryProblems(dayHasNotCome = true), open.problems)
        model.save()
        assertEquals(EntryProblems(title = TextProblem.MISSING, dayHasNotCome = true), open.problems)
    }

    @Test
    fun aDateThatBecomesWrongSaysSoWithTheNextSave() {
        openNew()
        model.save()
        model.onDayChange(TODAY.plusDays(1))
        assertEquals(EntryProblems(title = TextProblem.MISSING), open.problems)
        model.save()
        assertEquals(EntryProblems(title = TextProblem.MISSING, dayHasNotCome = true), open.problems)
        model.onDayChange(TODAY)
        assertEquals(EntryProblems(title = TextProblem.MISSING), open.problems)
    }

    @Test
    fun noDayBeforeThoseOfThePickerIsTaken() {
        openNew()
        model.onDayChange(LocalDate.of(1969, 12, 31))
        assertEquals(LocalDate.EPOCH, open.fields.day)
    }

    @Test
    fun theChecksUseTheClockAtSave() {
        openNew()
        model.onTitleChange("Oil")
        model.addNext()
        model.onNextDayChange(TODAY)
        model.onNextMinuteChange(721)
        // It is 12:01 now, and no screen has read the clock again.
        repairs.clock.advanceBy(60_000)
        model.save()
        assertEquals(EntryProblems(nextHasPassed = true), open.problems)
        // One day back.
        repairs.clock.advanceBy(-86_400_000)
        model.save()
        waitUntilClosed()
        assertEquals("The date did not change in the form, so it is not checked", TODAY, entries().single().content.day)
    }

    @Test
    fun aDateOfAnotherTimeZoneIsChecked() {
        openNew()
        model.onTitleChange("Oil")
        repairs.clock.advanceBy(10 * 3_600_000)
        screens.zone = ZoneId.of("Asia/Tbilisi")
        model.onDayChange(TODAY.plusDays(1))
        save()
        assertEquals("It is tomorrow there already", TODAY.plusDays(1), entries().single().content.day)
    }

    // Money

    @Test
    fun aCostIsReadWithTheMarksOfThePhone() {
        screens.language = Locale.GERMANY
        val id = repairs.add(full)
        assertEquals("1234,50", openEdit(id).fields.cost)
        model.onCostChange("1234,60")
        save()
        assertEquals(gel(123_460), repairs.entry(id)?.content?.cost)
    }

    @Test
    fun aCostThatWasNotTouchedStaysWhateverTheLanguageIsNow() {
        val id = repairs.add(full)
        openEdit(id)
        screens.language = Locale.GERMANY
        model.onNoteChange("5W-40")
        save()
        assertEquals(gel(123_450), repairs.entry(id)?.content?.cost)
    }

    @Test
    fun anotherCurrencyAloneIsAChangeOnlyWithACost() {
        val id = repairs.add(content())
        openEdit(id)
        model.onCurrencyChange("JPY")
        assertFalse(open.isTyped)
        save()
        assertEquals(2, repairs.add().let { repairs.entryRow(it).changeNumber })

        val withCost = repairs.add(full)
        openEdit(withCost)
        model.onCurrencyChange("JPY")
        assertTrue(open.isTyped)
        model.save()
        assertEquals("A yen has no smaller part", AmountProblem.TOO_MANY_PLACES, open.problems.cost)
        model.onCostChange("1234")
        save()
        assertEquals(Money(1_234, "JPY"), repairs.entry(withCost)?.content?.cost)
        openEdit(withCost)
        model.onCostChange("")
        save()
        assertNull(repairs.entry(withCost)?.content?.cost)
        assertEquals("", repairs.entryRow(withCost).currency)
    }

    @Test
    fun aCurrencyThatIsNotInTheTableIsNotTaken() {
        openNew()
        model.onCurrencyChange("ZZZ")
        assertEquals("GBP", open.fields.currency)
    }

    @Test
    fun theFormStartsInTheCurrencyOfTheCostMadeLast() {
        val plain = repairs.add()
        repairs.clock.advanceBy(1)
        repairs.add(full)
        assertEquals("GEL", openNew().fields.currency)
        model.cancel()
        assertEquals("An entry with no cost, too", "GEL", openEdit(plain).fields.currency)
        assertEquals("What is in use", setOf("GEL"), runBlocking { model.currenciesInUse() })
        model.onCurrencyChange("USD")
        assertEquals("And what the form shows", setOf("USD", "GEL"), runBlocking { model.currenciesInUse() })
    }

    @Test
    fun withNoCostYetTheCurrencyIsThatOfTheRegionOrTheDollar() {
        screens.language = Locale.forLanguageTag("ka-GE")
        assertEquals("GEL", openNew().fields.currency)
        model.cancel()
        waitUntilClosed()
        screens.language = Locale.forLanguageTag("eo")
        assertEquals("USD", openNew().fields.currency)
    }

    // The next one

    @Test
    fun addANextOneFillsInAYearAfterTheDate() {
        openNew()
        model.onDayChange(TODAY.minusMonths(1))
        model.addNext()
        val added = NextOne(LocalDate.of(2027, 11, 24), 540)
        assertEquals(added, open.fields.next)
        model.onDayChange(TODAY)
        model.addNext()
        assertEquals("One that is there stays", added, open.fields.next)
        model.onNextDayChange(LocalDate.of(2150, 1, 1))
        assertEquals("At most the last day of 2100", LocalDate.of(2100, 12, 31), open.fields.next?.day)
        model.removeNext()
        assertNull(open.fields.next)
        model.onNextDayChange(TODAY)
        model.onNextMinuteChange(1)
        assertNull("There is none to change", open.fields.next)
    }

    @Test
    fun theTimePickerRefusesATimeThatHasPassed() {
        openNew()
        assertFalse("There is no next one", model.refusesNextMinute(0))
        model.addNext()
        model.onNextDayChange(TODAY)
        assertEquals(listOf(true, false), listOf(720, 721).map(model::refusesNextMinute))
        repairs.clock.advanceBy(60_000)
        assertTrue("A minute later", model.refusesNextMinute(721))
    }

    @Test
    fun theTimePickerTakesTheStoredTimeAgain() {
        val stored = NextOne(TODAY, 540)
        openEdit(repairs.add(full.copy(next = stored)))
        assertEquals(listOf(false, true), listOf(540, 541).map(model::refusesNextMinute))
    }

    @Test
    fun after2100NoNextOneCanBeAdded() {
        repairs.clock.nowMillis = Instant.parse("2101-01-01T00:00:00Z").toEpochMilli()
        openNew()
        assertFalse(model.screen.waitFor { it.today.year == 2101 }.canAddNext)
        model.addNext()
        assertNull(open.fields.next)
    }

    // The thing

    @Test
    fun aThingIsChosenByNameAndOtherIsNone() {
        val car = repairs.addThing("Car")
        val boiler = repairs.addThing("Boiler")
        val id = repairs.add(content(car))
        openEdit(id)
        assertEquals(listOf("Boiler", "Car"), model.screen.waitFor { it.things.size == 2 }.things.map { it.name })
        model.onThingChange(boiler)
        assertEquals("Boiler", model.screen.waitFor { it.thing?.id == boiler }.thing?.name)
        model.onThingChange(OTHER)
        model.screen.waitFor { it.thing == null }
        save()
        assertEquals(OTHER, repairs.entry(id)?.content?.thingId)
    }

    @Test
    fun aThingThatIsDeletedMeanwhileShowsAsOtherAndIsStillNamed() {
        val car = repairs.addThing("Car")
        openNew(car)
        model.screen.waitFor { it.thing != null }
        runBlocking { repairs.repository.deleteThing(car, emptySet()) }
        model.screen.waitFor { it.thing == null }
        model.onThingChange(OTHER)
        assertEquals("Other shows already, so nothing changes", car, open.fields.thingId)
        model.onTitleChange("Oil")
        save()
        assertEquals("It goes back if the thing comes back", car, entries().single().content.thingId)
    }

    // Log it

    @Test
    fun logItOpensTheSameWorkForToday() {
        val car = repairs.addThing("Car")
        val old = repairs.add(full.copy(thingId = car))
        repairs.add(content(title = "Tyres", cost = Money(5, "EUR")))
        openEdit(old)
        model.screen.waitFor { it.offersLogIt }
        model.logIt()
        val form = checkNotNull(model.form.waitFor { it?.entryId == null && it != null })
        assertEquals(EntryFields("Oil change", EntryKind.SERVICE, car, TODAY, "", "GEL", "", null), form.fields)
        // The screen follows a moment later.
        model.screen.waitFor { it.thing?.id == car && !it.offersLogIt }
        assertEquals("Nothing is written yet", NEXT_YEAR, repairs.entry(old)?.content?.next)
        model.save()
        waitForMessage(RepairsMessage.EntryAdded)
        assertNull(repairs.entry(old)?.content?.next)
        assertEquals(2, runBlocking { repairs.repository.currentThing(car) }.entries.size)
    }

    @Test
    fun cancelAfterLogItLeavesTheOldEntry() {
        val old = repairs.add(full)
        openEdit(old)
        model.screen.waitFor { it.offersLogIt }
        model.logIt()
        model.form.waitFor { it != null && it.entryId == null }
        model.cancel()
        waitUntilClosed()
        assertEquals(NEXT_YEAR, repairs.entry(old)?.content?.next)
        assertEquals(listOf(old), entries().map { it.id })
    }

    @Test
    fun logItStartsFromTheNextOneThatTheFormOpenedWith() {
        val old = repairs.add(full)
        openEdit(old)
        model.screen.waitFor { it.offersLogIt }
        repairs.change(old, EntryChanges(next = To(NEXT_YEAR.copy(minute = 600))))
        model.logIt()
        model.form.waitFor { it != null && it.entryId == null }
        save()
        assertEquals("It was moved elsewhere, so it stays", 600, repairs.entry(old)?.content?.next?.minute)
        assertEquals(2, entries().size)
    }

    @Test
    fun logItNeedsANextOneAndNoChange() {
        openEdit(repairs.add())
        staysSo { !model.screen.value.offersLogIt }
        model.logIt()
        assertNull("No next one", open.busyWith)
        model.addNext()
        staysSo { !model.screen.value.offersLogIt }
        model.logIt()
        assertNull("It is not stored yet", open.busyWith)
        model.cancel()
        waitUntilClosed()

        openEdit(repairs.add(full))
        model.screen.waitFor { it.offersLogIt }
        model.onNoteChange("5W")
        model.screen.waitFor { !it.offersLogIt }
        model.logIt()
        assertNull("There is a change", open.busyWith)
        model.onNoteChange("5W-30")
        model.screen.waitFor { it.offersLogIt }
    }

    @Test
    fun logItIsOnePressAndTheFormStaysIfTheNextCannotOpen() {
        val old = repairs.add(full)
        openEdit(old)
        model.screen.waitFor { it.offersLogIt }
        screens.work.stop()
        repeat(2) { model.logIt() }
        assertEquals(FormWork.LOGGING, open.busyWith)
        model.onNoteChange("x")
        model.save()
        model.delete()
        model.cancel()
        assertEquals("No other press counts", FormWork.LOGGING to "5W-30", open.busyWith to open.fields.note)
        repairs.hide("entry")
        screens.work.go()
        waitForMessage(RepairsMessage.NotChanged)
        assertEquals(old, model.form.waitFor { it?.busyWith == null }?.entryId)
        repairs.bringBack("entry")
        model.screen.waitFor { it.offersLogIt && !it.couldNotRead }
        model.logIt()
        model.form.waitFor { it != null && it.entryId == null }
    }

    // The limit of 20,000

    @Test
    fun at20000EntriesNoFormOpens() {
        val old = repairs.add(full)
        fill(20_000)
        model.openNew(OTHER)
        waitForMessage(RepairsMessage.TooManyEntries)
        assertNull(model.form.value)
        screens.snackbars.gone(RepairsMessage.TooManyEntries)
        // The press before has to end first.
        waitUntil {
            model.openEdit(old)
            model.form.value != null
        }
        model.screen.waitFor { it.offersLogIt }
        model.logIt()
        waitForMessage(RepairsMessage.TooManyEntries)
        assertEquals("Log it only says so", old, model.form.waitFor { it?.busyWith == null }?.entryId)
        model.onNoteChange("An old entry can still change")
        save()
    }

    @Test
    fun entriesThatSyncBroughtMeanwhileCountAtSave() {
        openNew()
        model.onTitleChange("Oil")
        fill(20_000)
        model.save()
        assertEquals(SaveProblem.TOO_MANY_ENTRIES, model.form.waitFor { it?.saveProblem != null }?.saveProblem)
        repairs.sql("DELETE FROM entry")
        save()
        assertEquals(1, entries().size)
    }

    /** Stores entries until [count] are shown. */
    private fun fill(count: Int) {
        repairs.sql(
            "WITH RECURSIVE n(i) AS (SELECT (SELECT COUNT(*) FROM entry) + 1 UNION ALL SELECT i + 1 FROM n WHERE i < $count) " +
                "INSERT INTO entry (id, createdAt, updatedAt, changeNumber, thingId, kind, title, day, currency, note, photoChanges) " +
                "SELECT printf('10000000-0000-4000-8000-%012x', i), 1, 1, 1000000 + i, '', 0, 'a', 0, '', '', 0 FROM n",
        )
    }

    // Closing

    @Test
    fun aFormWithAChangeAsksBeforeItCloses() {
        openNew()
        model.dismiss()
        waitUntilClosed()

        openNew()
        model.onTitleChange("  ")
        model.dismiss()
        assertNull("Spaces are no change", model.form.value)

        openNew()
        model.onTitleChange("Oil")
        model.dismiss()
        assertTrue(open.asksDiscard)
        model.dismiss()
        model.save()
        model.onTitleChange("x")
        model.cancel()
        assertEquals("Only the question takes a press", "Oil" to true, open.fields.title to open.asksDiscard)
        model.keepEditing()
        assertFalse(open.asksDiscard)
        model.discard()
        assertEquals("No question is open", "Oil", open.fields.title)
        model.dismiss()
        model.discard()
        waitUntilClosed()
        assertEquals(emptyList<Entry>(), entries())
    }

    @Test
    fun cancelClosesWithoutAQuestion() {
        val id = repairs.add(full)
        openEdit(id)
        model.onTitleChange("x")
        model.cancel()
        waitUntilClosed()
        assertEquals(full, repairs.entry(id)?.content)
        waitUntil { screens.ends == 1 }
    }

    @Test
    fun everyFieldIsAChangeThatAsks() {
        val car = repairs.addThing("Car")
        val id = repairs.add(full)
        listOf<EntryFormViewModel.() -> Unit>(
            { onTitleChange("x") }, { onKindChange(EntryKind.REPAIR) }, { onThingChange(car) }, { onDayChange(TODAY) }, { onCostChange("") },
            { onCurrencyChange("USD") }, { onNoteChange("") }, { onNextDayChange(TODAY) }, { onNextMinuteChange(1) }, { removeNext() },
        ).forEachIndexed { at, change ->
            openEdit(id)
            waitUntil { model.screen.value.things.size == 1 }
            model.change()
            model.dismiss()
            assertTrue("Change $at", open.asksDiscard)
            model.discard()
            waitUntilClosed()
        }
    }

    // Deleted elsewhere, and Delete

    @Test
    fun theFormClosesWhenItsEntryIsDeletedElsewhere() {
        val id = repairs.add(full)
        openEdit(id)
        model.onNoteChange("x")
        runBlocking { repairs.repository.deleteEntry(id) }
        waitUntilClosed()
        assertEquals("5W-30", repairs.entryRow(id).note)
    }

    @Test
    fun deleteClosesTheFormAndOffersUndo() {
        val id = repairs.add(full)
        openEdit(id)
        model.onNoteChange("x")
        model.delete()
        assertNull("At once", model.form.value)
        model.delete()
        val shown = screens.snackbars.current.waitFor { it != null } as RepairsMessage.Deleted
        assertFalse(shown.undo.isOfThing)
        assertNull(repairs.entry(id))
        screens.snackbars.undo(shown)
        waitUntil { repairs.entry(id)?.content == full }
    }

    @Test
    fun aDeleteThatIsWrittenAfterRepairsLeftTheScreenHasNoUndo() {
        val id = repairs.add(full)
        openEdit(id)
        screens.work.stop()
        model.delete()
        screens.snackbars.endUndo()
        screens.work.go()
        waitUntil { repairs.entryRow(id).title.isEmpty() }
        assertNull(screens.snackbars.current.value)
    }

    @Test
    fun aRefusedDeleteSaysSoAndChangesNothing() {
        val id = repairs.add(full)
        openEdit(id)
        repairs.refuseWrites("entry")
        model.delete()
        waitForMessage(RepairsMessage.NotChanged)
        assertEquals(full, repairs.entry(id)?.content)
    }

    @Test
    fun aRefusedUndoOffersItAgain() {
        val id = repairs.add(full)
        openEdit(id)
        model.delete()
        val deleted = screens.snackbars.current.waitFor { it != null } as RepairsMessage.Deleted
        repairs.refuseWrites("entry")
        screens.snackbars.undo(deleted)
        waitForMessage(RepairsMessage.UndoRefused(deleted.undo))
        repairs.acceptWrites("entry")
        screens.snackbars.undo(RepairsMessage.UndoRefused(deleted.undo))
        waitUntil { repairs.entry(id) != null }
    }

    @Test
    fun aDeletedEntryIsWipedOnceItsSnackbarIsGone() {
        val id = repairs.add(full)
        openEdit(id)
        model.delete()
        val deleted = checkNotNull(screens.snackbars.current.waitFor { it != null })
        assertEquals("Oil change", repairs.entryRow(id).title)
        screens.snackbars.gone(deleted)
        waitUntil { repairs.entryRow(id).title.isEmpty() }
    }

    // One press at a time, and a Save that is refused

    @Test
    fun saveIsOnePress() {
        openNew()
        model.onTitleChange("Oil")
        screens.work.stop()
        repeat(3) { model.save() }
        assertTrue(open.isSaving)
        model.onTitleChange("x")
        model.delete()
        model.cancel()
        assertEquals("Oil", open.fields.title)
        screens.work.go()
        waitUntilClosed()
        assertEquals(1, entries().size)
    }

    @Test
    fun aRefusedSaveKeepsTheFormAndTheNextOneWorks() {
        val old = repairs.add(full)
        openEdit(old)
        model.screen.waitFor { it.offersLogIt }
        model.logIt()
        model.form.waitFor { it != null && it.entryId == null }
        model.onNoteChange("New")
        repairs.refuseWrites("entry")
        model.save()
        val form = checkNotNull(model.form.waitFor { it?.saveProblem == SaveProblem.REFUSED })
        assertEquals(null to "New", form.busyWith to form.fields.note)
        assertEquals("The old one keeps its next one", NEXT_YEAR, repairs.entry(old)?.content?.next)
        model.onTitleChange("")
        model.save()
        assertEquals("Only the words of this Save", null to TextProblem.MISSING, open.saveProblem to open.problems.title)
        model.onTitleChange("Oil change")
        repairs.acceptWrites("entry")
        save()
        assertEquals(2, entries().size)
        assertNull(repairs.entry(old)?.content?.next)
    }

    @Test
    fun aRefusedNewEntryAsksBeforeItIsLostEvenUnchanged() {
        val old = repairs.add(full)
        openEdit(old)
        model.screen.waitFor { it.offersLogIt }
        model.logIt()
        model.form.waitFor { it != null && it.entryId == null }
        repairs.refuseWrites("entry")
        model.save()
        model.form.waitFor { it?.saveProblem != null }
        model.dismiss()
        assertTrue(open.asksDiscard)
    }

    @Test
    fun aFormSwipedAwayWhileItSavesShowsAgainOnlyIfItIsRefused() {
        openNew()
        model.onTitleChange("Oil")
        screens.work.stop()
        model.save()
        model.dismiss()
        assertTrue(open.isAway)
        repairs.refuseWrites("entry")
        screens.work.go()
        val back = checkNotNull(model.form.waitFor { it?.saveProblem != null })
        assertFalse(back.isAway)
        repairs.acceptWrites("entry")
        screens.work.stop()
        model.save()
        model.dismiss()
        // The next form waits for the end of this one.
        model.openNew(OTHER)
        assertEquals("Oil", open.fields.title)
        screens.work.go()
        assertEquals("", model.form.waitFor { it != null && !it.isSaving }?.fields?.title)
        assertEquals(listOf("Oil"), entries().map { it.content.title })
    }

    @Test
    fun aSaveOfAnEntryThatIsDeletedInThatMomentCloses() {
        val id = repairs.add(full)
        openEdit(id)
        model.onNoteChange("x")
        screens.work.stop()
        model.save()
        // The delete comes first. The form must not close before the Save has its answer.
        runBlocking { repairs.repository.deleteEntry(id) }
        assertTrue(open.isSaving)
        screens.work.go()
        waitUntilClosed()
        assertEquals("5W-30", repairs.entryRow(id).note)
    }

    /** Its new photos go when it closes, and the write may still store them. */
    @Test
    fun aFormThatSavesWaitsForTheAnswerAlsoOnceItsEntryIsDeleted() {
        val id = repairs.add(full)
        openEdit(id)
        model.onNoteChange("x")
        whileTheFileKeysMove {
            model.save()
            runBlocking { repairs.repository.deleteEntry(id) }
            staysSo { open.isSaving }
        }
        waitUntilClosed()
        assertNull(repairs.entry(id))
    }

    @Test
    fun theNextFormOpensAfterOneThatWasSwipedAwayHoweverLongItsSaveTakes() {
        val id = repairs.add(full)
        openEdit(id)
        model.onNoteChange("x")
        whileTheFileKeysMove {
            model.save()
            model.dismiss()
            model.openNew(OTHER)
            staysSo { open.isAway }
        }
        assertNull(model.form.waitFor { it != null && !it.isSaving }?.entryId)
        assertEquals("x", repairs.entry(id)?.content?.note)
    }

    /** Runs [test] while the move of the file keys has the turn. The Save of a stored entry waits for it. */
    private fun whileTheFileKeysMove(test: () -> Unit) {
        val (hasTurn, mayEnd) = List(2) { CompletableDeferred<Unit>() }
        screens.scope.launch(Dispatchers.IO) {
            screens.snackbars.inTurn {
                hasTurn.complete(Unit)
                mayEnd.await()
            }
        }
        runBlocking { hasTurn.await() }
        test()
        mayEnd.complete(Unit)
    }

    @Test
    fun aRefusedSaveOfAnEntryThatIsDeletedMeanwhileCloses() {
        val id = repairs.add(full)
        openEdit(id)
        model.onNoteChange("x")
        screens.work.stop()
        model.save()
        runBlocking { repairs.repository.deleteEntry(id) }
        repairs.hide("entry")
        screens.work.go()
        // It is refused. A read that saw the delete before that closes the form in the same moment.
        model.form.waitFor { it?.isSaving != true }
        repairs.bringBack("entry")
        waitUntilClosed()
    }

    @Test
    fun aSaveGoesOnWhenTheScreensEnd() {
        openNew()
        model.onTitleChange("Oil")
        screens.work.stop()
        model.save()
        screens.leave()
        screens.work.go()
        waitUntil { entries().size == 1 }
    }

    /** Without a Save, the form closes with its ViewModel, and the move of the file keys goes on. */
    @Test
    fun anOpenFormEndsWithTheScreens() {
        openNew()
        val before = screens.ends
        screens.leave()
        waitUntilClosed()
        waitUntil { screens.ends > before }
    }

    // What Android keeps

    /** Repairs starts again after a stop, with what Android kept. */
    private fun startAgain(test: (TestScreens, EntryFormViewModel) -> Unit) {
        val kept = saved.afterAStop()
        screens.stop()
        val again = TestScreens(repairs = repairs.startedAgain())
        try {
            test(again, again.form(kept))
        } finally {
            again.stop()
        }
    }

    @Test
    fun aFormComesBackAfterAStopWithWhatWasTyped() {
        val car = repairs.addThing("Car")
        val id = repairs.add(full)
        openEdit(id)
        model.onTitleChange("Oil and filter")
        model.onThingChange(car)
        model.onCostChange("99")
        model.removeNext()
        val before = open.fields
        waitUntil { saved.keptForm?.form?.fields == before }
        startAgain { again, form ->
            assertEquals(before, form.form.value?.fields)
            repairs.entryRow(id).let { repairs.take(repairs.database.entries(), it.copy(record = it.record.after(9), note = "Theirs")) }
            again.repairs.clock.nowMillis = NOON + 10
            form.save()
            waitUntilClosed(form)
            assertEquals("Only what was typed is written", content(car, "Oil and filter", EntryKind.SERVICE, full.day, gel(9_900), "Theirs"), repairs.entry(id)?.content)
        }
    }

    @Test
    fun aCostThatIsTakenAwayAfterAStopGoes() {
        val id = repairs.add(full)
        val before = openEdit(id).fields
        waitUntil { saved.keptForm?.form?.fields == before }
        startAgain { _, form ->
            form.onCostChange("")
            form.save()
            waitUntilClosed(form)
            assertEquals(full.copy(cost = null), repairs.entry(id)?.content)
        }
    }

    @Test
    fun aFormFromLogItIsStillOneAfterAStop() {
        val old = repairs.add(full)
        openEdit(old)
        model.screen.waitFor { it.offersLogIt }
        model.logIt()
        model.form.waitFor { it != null && it.entryId == null }
        waitUntil { saved.keptForm?.form?.logged != null }
        startAgain { _, form ->
            form.save()
            waitUntilClosed(form)
            waitUntil { repairs.entry(old)?.content?.next == null }
        }
    }

    @Test
    fun aFormWhoseSaveWasWrittenBeforeTheStopDoesNotComeBack() {
        openNew()
        model.onTitleChange("Oil")
        // Android wrote the form down while Save ran, and its process ended after the write.
        screens.work.stop()
        model.save()
        val kept = saved.afterAStop()
        screens.work.go()
        waitUntil { entries().size == 1 }
        screens.stop()
        val again = TestScreens(repairs = repairs.startedAgain())
        val form = again.form(kept)
        staysSo { form.form.value == null }
        assertEquals(1, entries().size)
        again.stop()
    }

    @Test
    fun aFormWhoseSaveNeverRanComesBackAndSavesOnce() {
        openNew()
        model.onTitleChange("Oil")
        repairs.refuseWrites("entry")
        screens.work.stop()
        model.save()
        val kept = saved.afterAStop()
        screens.stop()
        repairs.acceptWrites("entry")
        val again = TestScreens(repairs = repairs.startedAgain())
        val form = again.form(kept)
        assertEquals("Oil", form.form.waitFor { it != null }?.fields?.title)
        assertFalse(checkNotNull(form.form.value).isSaving)
        form.save()
        waitUntilClosed(form)
        assertEquals(1, entries().size)
        again.stop()
    }

    /** Repairs cannot tell yet whether the Save was written, and the user goes on with another entry. */
    @Test
    fun aFormThatWaitsForItsAnswerGivesWayToAnotherOne() {
        openNew()
        model.onTitleChange("Oil")
        repairs.refuseWrites("entry")
        screens.work.stop()
        model.save()
        val kept = saved.afterAStop()
        screens.stop()
        repairs.acceptWrites("entry")
        repairs.hide("photo")
        val again = TestScreens(repairs = repairs.startedAgain())
        val form = again.form(kept)
        staysSo { form.form.value == null }
        form.openNew(OTHER)
        form.form.waitFor { it != null }
        form.onTitleChange("Tyres")
        fun keptTitle() = kept.keptForm?.form?.fields?.title
        waitUntil { keptTitle() == "Tyres" }
        repairs.bringBack("photo")
        staysSo { form.form.value?.fields?.title == "Tyres" && keptTitle() == "Tyres" }
        again.stop()
    }

    @Test
    fun aFormOfAnEntryDeletedMeanwhileClosesAfterAStop() {
        val id = repairs.add(full)
        openEdit(id)
        waitUntil { saved.keptForm != null }
        runBlocking { repairs.repository.deleteEntry(id) }
        val kept = saved.afterAStop()
        screens.stop()
        val again = TestScreens(repairs = repairs.startedAgain())
        waitUntilClosed(again.form(kept))
        again.stop()
    }

    @Test
    fun aClosedFormIsNotKept() {
        openNew()
        waitUntil { saved.keptForm != null }
        model.cancel()
        waitUntil { saved.keptForm == null }
        // Null, not taken out: with nothing in it, AndroidX would bring back the form of the last turn of the phone.
        assertTrue(saved.keys().isNotEmpty())
    }

    /** What Android keeps of a picker hangs on the number of its form: it comes back with that form, and never over another one. */
    @Test
    fun afterAStopTheFormHasItsNumberAndNoNumberComesTwice() {
        openNew()
        model.cancel()
        openNew()
        model.onTitleChange("Oil")
        val number = checkNotNull(model.form.value).opening
        assertEquals(2, number)
        waitUntil { saved.keptForm?.form?.fields?.title == "Oil" }
        startAgain { _, form ->
            assertEquals(number, form.form.value?.opening)
            form.cancel()
            form.openNew(OTHER)
            assertEquals(number + 1, form.form.waitFor { it != null }?.opening)
        }
    }

    @Test
    fun aVeryLongTextIsKeptOnlyInPart() {
        openNew()
        model.onNoteChange("🚗".repeat(12_000))
        waitUntil { saved.keptForm?.form?.fields?.note?.isNotEmpty() == true }
        startAgain { _, form ->
            assertEquals("Android is not given more", "🚗".repeat(10_000), form.form.value?.fields?.note)
        }
    }

    // What cannot be read

    @Test
    fun aFormThatCannotBeReadKeepsWhatWasTypedAndSaysSo() {
        val id = repairs.add(full)
        repairs.addThing("Car")
        openEdit(id)
        // Room watches the tables now. One that it cannot begin to watch stays an error until Repairs starts again.
        model.screen.waitFor { it.things.size == 1 }
        model.onNoteChange("x")
        repairs.hide("entry")
        repairs.addThing("Boat")
        model.screen.waitFor { it.couldNotRead }
        assertEquals("x", open.fields.note)
        repairs.bringBack("entry")
        model.screen.waitFor { !it.couldNotRead }
        repairs.take(repairs.database.things(), ThingEntity(RecordFields(idNumber(900), NOON, NOON, null), 0, "Well"))
        model.screen.waitFor { it.things.size == 3 }
    }

    /** It must not say Other of an entry that names a thing, only because the things cannot be read. */
    @Test
    fun aFormGoesOnNamingItsThingWhileTheThingsCannotBeRead() {
        val car = repairs.addThing("Car")
        openNew(car)
        assertEquals("Car", model.screen.waitFor { it.thing != null }.thing?.name)
        repairs.hide("thing")
        repairs.sql("UPDATE thing_away SET id = id")
        val failed = model.screen.waitFor { it.couldNotRead }
        assertEquals("Car" to listOf("Car"), failed.thing?.name to failed.things.map { it.name })
        assertTrue(failed.isThingKnown)
        repairs.bringBack("thing")
        model.screen.waitFor { !it.couldNotRead }
    }

    /** Before the first read of the things works, nobody can say whether an entry is in Other. Other itself needs no read. */
    @Test
    fun whileNoReadOfTheThingsHasWorkedTheFormSaysThatItsThingIsNotKnown() {
        val car = repairs.addThing("Car")
        openNew(car)
        model.screen.waitFor { it.isThingKnown }
        repairs.hide("thing")
        startAgain { _, form ->
            val screen = form.screen.waitFor { it.couldNotRead }
            assertEquals(false to null, screen.isThingKnown to screen.thing)
            repairs.bringBack("thing")
            assertEquals("Car", form.screen.waitFor { it.isThingKnown }.thing?.name)
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "onThreads={0}")
        fun ways(): List<Boolean> = listOf(false, true)
    }
}
