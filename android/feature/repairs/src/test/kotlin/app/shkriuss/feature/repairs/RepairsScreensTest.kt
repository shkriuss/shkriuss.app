package app.shkriuss.feature.repairs

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import java.util.Locale
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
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
 * The ViewModels of **Things**, of an open thing with its question, of the
 * thing dialog, of **Next** and of Settings (docs/apps/repairs/spec.md,
 * "Screens" and "A press twice or late").
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class RepairsScreensTest(onThreads: Boolean) {
    private val screens = TestScreens(onThreads)
    private val repairs = screens.repairs
    private val repository = repairs.repository

    @After
    fun close() = screens.close()

    private fun <T> StateFlow<Loaded<T>>.ready(fits: (T) -> Boolean = { true }): T =
        waitFor { it is Loaded.Ready && fits(it.value) }.shown

    private fun waitForMessage(message: RepairsMessage) {
        screens.snackbars.current.waitFor { it == message }
    }

    // Things and Next

    @Test
    fun thingsFollowEachWrite() {
        val model = screens.things()
        assertEquals(ThingsScreen(emptyList(), TODAY), model.screen.ready())
        val car = repairs.addThing("Car")
        repairs.addThing("Boiler")
        val id = repairs.add(content(car, next = NEXT_YEAR))
        repairs.add()
        val rows = model.screen.ready { it.rows.size == 3 }.rows
        assertEquals(listOf("Boiler" to 0, "Car" to 1, null to 1), rows.map { it.thing?.name to it.entries })
        assertEquals(DueWork("Oil change", NEXT_YEAR, isOverdue = false), rows[1].next)
        runBlocking { repository.deleteEntry(id) }
        model.screen.ready { it.rows[1] == ThingRow(rows[1].thing, 0, null) }
    }

    @Test
    fun atMidnightANextOneOfYesterdayIsOverdue() {
        val next = NextOne(TODAY, 540)
        val car = repairs.addThing("Car")
        val id = repairs.add(content(car, next = next))
        val things = screens.things()
        val list = screens.next()
        val thing = screens.thing().also { it.open(car) }
        assertEquals(false, things.screen.ready { it.rows.isNotEmpty() }.rows.single().next?.isOverdue)
        assertEquals(listOf(NextRow(id, "Oil change", "Car", next)), list.screen.ready { it.toCome.isNotEmpty() }.toCome)
        assertEquals(TODAY, thing.screen.ready().today)

        repairs.clock.advanceBy(12 * 3_600_000)
        screens.now.check()
        things.screen.ready { it.today == TODAY.plusDays(1) && it.rows.single().next?.isOverdue == true }
        val after = list.screen.ready { it.overdue.isNotEmpty() }
        assertEquals(emptyList<NextRow>() to TODAY.plusDays(1), after.toCome to after.today)
        thing.screen.ready { it.today == TODAY.plusDays(1) }
    }

    @Test
    fun aNewLanguageOrdersTheNamesAnew() {
        listOf("Zug", "äpple", "Bil").forEach(repairs::addThing)
        val model = screens.things()
        assertEquals(listOf("äpple", "Bil", "Zug"), model.screen.ready { it.rows.size == 3 }.rows.map { it.thing?.name })
        screens.language = Locale.forLanguageTag("sv")
        screens.now.check()
        model.screen.ready { screen -> screen.rows.map { it.thing?.name } == listOf("Bil", "Zug", "äpple") }
    }

    @Test
    fun nextComesInTheOrderOfTheClock() {
        val day = NEXT_YEAR.day
        listOf(day to 600, day.plusDays(1) to 0, day to 540, day to 540).forEachIndexed { at, (on, minute) ->
            repairs.add(content(title = "Work $at", next = NextOne(on, minute)))
            repairs.clock.advanceBy(1)
        }
        repairs.add(content(title = "No next one"))
        assertEquals(listOf("Work 2", "Work 3", "Work 0", "Work 1"), screens.next().screen.ready { it.toCome.size == 4 }.toCome.map { it.title })
    }

    @Test
    fun aScreenThatCannotBeReadSaysSoAndComesBack() {
        repairs.add(content(next = NEXT_YEAR))
        repairs.hide("entry")
        val things = screens.things()
        val next = screens.next()
        val thing = screens.thing().also { it.open(OTHER) }
        val settings = screens.settings()
        listOf(things.screen, next.screen, thing.screen, settings.photos).forEach { screen -> screen.waitFor { it == Loaded.Failed } }
        repairs.bringBack("entry")
        assertEquals(1, things.screen.ready().rows.size)
        assertEquals(1, next.screen.ready().toCome.size)
        assertEquals(1, thing.screen.ready().rows.size)
        settings.photos.ready()
    }

    /** The screens would show their data once and follow no write. So they say that they cannot be read, until Repairs starts again. */
    @Test
    fun whenRoomCannotWatchTheTablesEveryScreenSaysSo() {
        val things = repairs.database.whileRoomCannotStartToWatch {
            screens.things().also { model -> model.screen.waitFor { it == Loaded.Failed } }
        }
        val next = screens.next()
        next.screen.waitFor { it == Loaded.Failed }
        staysSo { things.screen.value == Loaded.Failed && next.screen.value == Loaded.Failed }
    }

    @Test
    fun settingsCountsThePhotosOfShownEntries() {
        val model = screens.settings()
        assertEquals(0 to 0L, model.photos.ready().let { it.count to it.bytes })
        val id = repairs.add(photos = List(2) { repairs.newPhoto(size = 1_000) })
        repairs.add(photos = listOf(repairs.newPhoto(size = 5)))
        assertEquals(2_005L, model.photos.ready { it.count == 3 }.bytes)
        runBlocking { repository.deleteEntry(id) }
        assertEquals(5L, model.photos.ready { it.count == 1 }.bytes)
    }

    // A thing

    @Test
    fun aThingShowsItsEntriesAndTotals() {
        val car = repairs.addThing("Car")
        val model = screens.thing()
        assertNull(model.openId.value)
        assertEquals(Loaded.Waiting, model.screen.value)
        model.open(car)
        assertEquals(ThingScreen(Thing(car, NOON, "Car"), emptyList(), emptyList(), TODAY), model.screen.ready())
        repairs.add(content(car, cost = gel(18_000), kind = EntryKind.SERVICE), listOf(repairs.newPhoto()))
        repairs.add(content(OTHER, cost = gel(5)))
        val screen = model.screen.ready { it.rows.isNotEmpty() }
        assertEquals(listOf("GEL" to 18_000L), screen.totals.map { it.currency to it.minor.toLong() })
        assertEquals(1, screen.rows.single().photos)

        model.open(OTHER)
        assertNull(model.screen.ready { it.thing == null }.thing)
        model.close()
        model.openId.waitFor { it == null }
        assertEquals(Loaded.Waiting, model.screen.waitFor { it == Loaded.Waiting })
    }

    @Test
    fun otherStaysOpenWithoutAnEntry() {
        val id = repairs.add()
        val model = screens.thing().also { it.open(OTHER) }
        model.screen.ready { it.rows.size == 1 }
        runBlocking { repository.deleteEntry(id) }
        model.screen.ready { it.rows.isEmpty() }
        staysSo { model.openId.value == OTHER }
        model.delete()
        assertNull("Other cannot be deleted", model.question.value)
    }

    @Test
    fun aThingThatIsDeletedElsewhereClosesWithItsQuestion() {
        val car = repairs.addThing("Car")
        val model = screens.thing().also { it.open(car) }
        model.screen.ready()
        model.delete()
        assertEquals("Car", model.question.value?.thing?.name)
        runBlocking { repository.deleteThing(car, emptySet()) }
        model.openId.waitFor { it == null }
        assertNull(model.question.value)
    }

    @Test
    fun aThingThatIsDeletedInThatMomentDoesNotOpen() {
        val car = repairs.addThing("Car")
        runBlocking { repository.deleteThing(car, emptySet()) }
        val model = screens.thing()
        model.open(car)
        staysSo { model.openId.value == null }
    }

    @Test
    fun aThingThatCannotBeReadOpensAndSaysSo() {
        val car = repairs.addThing("Car")
        val model = screens.thing()
        repairs.hide("thing")
        model.open(car)
        model.screen.waitFor { it == Loaded.Failed }
        assertEquals(car, model.openId.value)
        repairs.bringBack("thing")
        assertEquals("Car", model.screen.ready().thing?.name)
    }

    @Test
    fun theOpenThingComesBackAfterAStop() {
        val car = repairs.addThing("Car")
        val saved = SavedStateHandle()
        screens.thing(saved).open(car)
        waitUntil { saved.get<String>("openThing") == car }
        val kept = saved.afterAStop()
        val again = screens.thing(kept)
        assertEquals(car, again.openId.value)
        assertEquals("Car", again.screen.ready().thing?.name)
        // Deleted while Repairs was away.
        runBlocking { repository.deleteThing(car, emptySet()) }
        val gone = screens.thing(saved.afterAStop().also { it["openThing"] = car })
        gone.openId.waitFor { it == null }
    }

    @Test
    fun theQuestionSaysWhatItCounted() {
        val car = repairs.addThing("Car")
        val inside = repairs.add(content(car), List(2) { repairs.newPhoto() })
        val model = screens.thing().also { it.open(car) }
        model.screen.ready { it.rows.size == 1 }
        model.delete()
        assertEquals(1 to 2, model.question.value?.let { it.entries to it.photos })
        val late = repairs.add(content(car, "Tyres"))
        model.screen.ready { it.rows.size == 2 }
        assertEquals("As it was asked", 1, model.question.value?.entries)
        model.keep()
        assertNull(model.question.value)
        model.confirmDelete()
        staysSo { model.openId.value == car }

        model.delete()
        assertEquals(2, model.question.value?.entries)
        val latest = repairs.add(content(car, "Brakes"))
        model.confirmDelete()
        assertNull("At once", model.question.value)
        model.confirmDelete()
        model.openId.waitFor { it == null }
        val message = screens.snackbars.current.waitFor { it != null } as RepairsMessage.Deleted
        assertTrue(message.undo.isOfThing)
        assertEquals(listOf(null, null, latest), listOf(inside, late, latest).map { repairs.entry(it)?.id })
        screens.snackbars.undo(message)
        waitUntil { repairs.entry(inside) != null && runBlocking { repository.isThing(car) } }
        staysSo { model.openId.value == null }
    }

    /** Between a tap on another thing and what it shows, and while a delete is written. */
    @Test
    fun aThingThatIsNoLongerOpenIsNotAskedAboutAndDoesNotCloseTheOther() {
        val (car, boat) = listOf("Car", "Boat").map(repairs::addThing)
        val saved = SavedStateHandle()
        val model = screens.thing(saved).also { it.open(car) }
        model.screen.ready()
        screens.work.stop()
        saved["openThing"] = boat
        model.delete()
        assertNull("The Car still shows", model.question.value)
        saved["openThing"] = car
        screens.work.go()
        model.screen.ready { it.thing?.id == car }

        model.delete()
        screens.work.stop()
        model.confirmDelete()
        saved["openThing"] = boat
        screens.work.go()
        waitUntil { !runBlocking { repository.isThing(car) } }
        staysSo { model.openId.value == boat }
    }

    /** The user pressed **Delete** in its question, and no read may ever see it deleted. */
    @Test
    fun aThingClosesAfterItsDeleteHoweverSoonTheUndoComes() {
        val car = repairs.addThing("Car")
        // It reads on the main thread, which stands still until the Undo is written.
        val model = ThingViewModel(repository, screens.snackbars, screens.now, SavedStateHandle(), screens.scope, EmptyCoroutineContext)
        model.open(car)
        model.screen.ready()
        model.delete()
        model.confirmDelete()
        runBlocking {
            screens.snackbars.undo(checkNotNull(screens.snackbars.current.first { it != null }))
            while (!repository.isThing(car)) delay(1)
        }
        model.openId.waitFor { it == null }
        ViewModelStore().also { it.put("thing", model) }.clear()
    }

    @Test
    fun aRefusedDeleteOfAThingSaysSoAndItStaysOpen() {
        val car = repairs.addThing("Car")
        val model = screens.thing().also { it.open(car) }
        model.screen.ready()
        model.delete()
        repairs.refuseWrites("thing")
        model.confirmDelete()
        waitForMessage(RepairsMessage.NotChanged)
        staysSo { model.openId.value == car }
    }

    @Test
    fun anUndoIsOverWhenRepairsLeftTheScreenBeforeTheDelete() {
        val car = repairs.addThing("Car")
        val model = screens.thing().also { it.open(car) }
        model.screen.ready()
        model.delete()
        screens.work.stop()
        model.confirmDelete()
        screens.snackbars.endUndo()
        screens.work.go()
        waitUntil { repairs.thingRow(car).name.isEmpty() }
        assertNull(screens.snackbars.current.value)
    }

    @Test
    fun theLastOfTwoTapsOpens() {
        val (car, boat) = listOf("Car", "Boat").map(repairs::addThing)
        val model = screens.thing()
        screens.work.stop()
        model.open(car)
        model.open(boat)
        screens.work.go()
        model.openId.waitFor { it != null }
        staysSo { model.openId.value == boat }
        screens.work.stop()
        model.open(car)
        model.close()
        screens.work.go()
        staysSo { model.openId.value == null }
    }

    // The thing dialog

    @Test
    fun aNewThingIsSavedAndOpens() {
        val model = screens.thingDialog()
        var added: String? = null
        model.openNew { added = it }
        assertEquals(ThingDialog(null, ""), model.dialog.value)
        model.onNameChange(" Car\n")
        assertEquals("On one line", " Car ", model.dialog.value?.name)
        model.save()
        waitUntil { added != null }
        model.dialog.waitFor { it == null }
        assertEquals("Car", repairs.thingRow(checkNotNull(added)).name)
    }

    @Test
    fun aWrongNameSaysWhy() {
        val model = screens.thingDialog()
        model.openNew { error("Nothing is added") }
        model.save()
        assertEquals(NameProblem.MISSING, model.dialog.value?.problem)
        model.onNameChange("a".repeat(61))
        assertEquals("The words follow the field", NameProblem.TOO_LONG, model.dialog.value?.problem)
        model.onNameChange("a")
        assertNull(model.dialog.value?.problem)
        model.onNameChange("")
        assertNull("New ones wait for the next Save", model.dialog.value?.problem)
        model.cancel()
        assertNull(model.dialog.value)
        model.save()
        model.onNameChange("x")
        assertNull(model.dialog.value)
    }

    @Test
    fun at200ThingsNoneIsAdded() {
        repeat(200) { repairs.addThing("Thing $it") }
        val model = screens.thingDialog()
        model.openNew { error("Nothing is added") }
        model.onNameChange("Car")
        model.save()
        assertEquals(ThingDialog(null, "Car", NameProblem.TOO_MANY_THINGS), model.dialog.waitFor { it?.problem != null })
        model.onNameChange("Cart")
        assertNull("The words go when the name changes", model.dialog.value?.problem)
    }

    @Test
    fun aRenameIsWrittenOnceAndOnlyIfItIsNew() {
        val car = repairs.addThing("Car")
        val model = screens.thingDialog()
        model.openRename(Thing(car, NOON, "Car"))
        assertEquals("Car", model.dialog.value?.name)
        model.save()
        model.dialog.waitFor { it == null }
        assertEquals(1, repairs.thingRow(car).changeNumber)

        model.openRename(Thing(car, NOON, "Car"))
        model.onNameChange("Old car")
        screens.work.stop()
        repeat(2) { model.save() }
        assertTrue(checkNotNull(model.dialog.value).isSaving)
        model.cancel()
        model.onNameChange("x")
        model.openNew { }
        assertEquals("One press at a time", "Old car", model.dialog.value?.name)
        screens.work.go()
        model.dialog.waitFor { it == null }
        assertEquals("Old car" to 2L, repairs.thingRow(car).let { it.name to it.changeNumber })
    }

    /** The name that the dialog opened with is the old one by then. Written back, it would be the newest one on every phone. */
    @Test
    fun aRenameThatChangesNothingKeepsANameFromElsewhere() {
        val car = repairs.addThing("Car")
        val model = screens.thingDialog()
        for (typed in listOf("Car", " Car ")) {
            model.openRename(Thing(car, NOON, "Car"))
            model.onNameChange(typed)
            runBlocking { repository.renameThing(car, "Blue car") }
            model.save()
            model.dialog.waitFor { it == null }
            assertEquals("Blue car" to 2L, repairs.thingRow(car).let { it.name to it.changeNumber })
        }
    }

    @Test
    fun aThingKeepsItsNameWhenTheNewOneIsEmpty() {
        val car = repairs.addThing("Car")
        val model = screens.thingDialog()
        model.openRename(Thing(car, NOON, "Car"))
        model.onNameChange(" ")
        model.save()
        staysSo { model.dialog.value == ThingDialog(Thing(car, NOON, "Car"), " ", NameProblem.MISSING) }
        assertEquals("Car" to 1L, repairs.thingRow(car).let { it.name to it.changeNumber })
    }

    @Test
    fun twoPressesOnSaveAddOneThing() {
        val model = screens.thingDialog()
        model.openNew { }
        model.onNameChange("Car")
        screens.work.stop()
        repeat(2) { model.save() }
        screens.work.go()
        model.dialog.waitFor { it == null }
        staysSo { runBlocking { repairs.database.things().shownCount() } == 1 }
    }

    /** Another dialog could open in its place, and the end of the write would close that one. */
    @Test
    fun aDialogThatSavesWaitsForTheAnswerAlsoOnceItsThingIsDeleted() {
        val car = repairs.addThing("Car")
        val writing = StoppableWork(screens.work.onThreads)
        val model = ThingDialogViewModel(repository, CoroutineScope(screens.scope.coroutineContext + writing), EmptyCoroutineContext)
        model.openRename(Thing(car, NOON, "Car"))
        model.onNameChange("Old car")
        writing.stop()
        model.save()
        runBlocking { repository.deleteThing(car, emptySet()) }
        staysSo { model.dialog.value?.isSaving == true }
        writing.go()
        model.dialog.waitFor { it == null }
        ViewModelStore().also { it.put("dialog", model) }.clear()
    }

    @Test
    fun aRefusedNameStaysInTheDialog() {
        val model = screens.thingDialog()
        model.openNew { }
        model.onNameChange("Car")
        repairs.refuseWrites("thing")
        model.save()
        assertEquals(ThingDialog(null, "Car", NameProblem.REFUSED), model.dialog.waitFor { it?.problem != null })
        repairs.acceptWrites("thing")
        model.save()
        model.dialog.waitFor { it == null }
        assertEquals(1, runBlocking { repairs.database.things().shownCount() })
    }

    @Test
    fun aRenameClosesWhenItsThingIsDeletedElsewhere() {
        val car = repairs.addThing("Car")
        val model = screens.thingDialog()
        model.openRename(Thing(car, NOON, "Car"))
        model.onNameChange("Old car")
        staysSo { model.dialog.value != null }
        val undo = runBlocking { checkNotNull(repository.deleteThing(car, emptySet())) }
        model.dialog.waitFor { it == null }
        runBlocking { repository.undo(undo) }
        model.openRename(Thing(car, NOON, "Car"))
        staysSo { model.dialog.value != null }
        model.cancel()
        model.openNew { }
        runBlocking { repository.deleteThing(car, emptySet()) }
        staysSo { model.dialog.value?.thing == null && model.dialog.value != null }
    }

    @Test
    fun aRenameOfAThingThatIsDeletedAsItIsSavedCloses() {
        val car = repairs.addThing("Car")
        val model = screens.thingDialog()
        model.openRename(Thing(car, NOON, "Car"))
        model.onNameChange("Old car")
        screens.work.stop()
        model.save()
        runBlocking { repository.deleteThing(car, emptySet()) }
        screens.work.go()
        model.dialog.waitFor { it == null }
        assertEquals("Car", repairs.thingRow(car).name)
    }

    // The snackbar

    @Test
    fun aRefusedWipeWaitsForTheNextStart() {
        val id = repairs.add()
        val message = runBlocking {
            checkNotNull(screens.snackbars.offer(screens.snackbars.leaveCount(), deleting = id) { repository.deleteEntry(id)?.let(RepairsMessage::Deleted) })
        }
        repairs.refuseWrites("entry")
        screens.snackbars.gone(message)
        staysSo { repairs.entryRow(id).title == "Oil change" }
        repairs.acceptWrites("entry")
        runBlocking { screens.snackbars.sweep(repository::sweep) }
        waitUntil { repairs.entryRow(id).title.isEmpty() }
        assertFalse(id in screens.snackbars.openUndoIds)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "onThreads={0}")
        fun ways(): List<Boolean> = listOf(false, true)
    }
}
