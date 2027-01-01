package app.shkriuss.repairs

import android.app.Application
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.R as MoneyR
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.tapAsTalkBack
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.repairs.EntryContent
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.OTHER
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.ui.RepairsFormat
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What Repairs' screens do and what TalkBack hears
 * (docs/apps/repairs/spec.md, "Screens", "The next one" and "TalkBack"),
 * with the real activity and the app lock off, on Thursday 24 December 2026
 * at noon. The phone's language is British English and its clock the
 * 24-hour one. The rules behind the screens have their own tests in
 * feature/repairs; these check what the user sees and does. The photos are
 * in [RepairsPhotosTest], the notifications in [RepairsNotificationsTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<RepairsActivity>

    /** What the screens write, in the test's language. */
    private val format = RepairsFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.getDefault(), is24Hour = true)

    @Before
    fun theClockOfTheSpecification() {
        use24HourClock()
        allowNotifications()
    }

    @After
    fun closeTheScreen() {
        testApp.test.work.open()
        testApp.test.databaseWork.open()
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Repairs on Things, and waits until it shows [ready]. */
    private fun start(ready: String = words(R.string.repairs_no_things)) {
        scenario = ActivityScenario.launch(RepairsActivity::class.java)
        compose.waitForText(ready)
    }

    /** Starts Repairs with the thing Car, opens it, and gives its `id`. */
    private fun startInCar(): String {
        val car = seed { newThing("Car") }
        start(ready = "Car")
        compose.openThing("Car")
        return car
    }

    // Things and a thing.

    @Test
    fun aThingIsOneItemWithItsEntriesAndItsEarliestNextOne() {
        seed {
            val car = newThing("Car")
            newEntry(car, day = TODAY.minusDays(3), next = NextOne(LocalDate.of(2026, 12, 12), 540))
            newEntry(car, title = "Tyres", next = NEXT_YEAR)
            newThing("Boiler")
            newEntry(title = "Bike chain")
        }
        start(ready = "Car")

        compose.onNode(readsAs("Boiler, no entries")).assert(hasAction(R.string.repairs_open))
        compose.onNode(readsAs("Car, 2 entries, overdue: Oil change since Saturday 12 December")).assert(hasAction(R.string.repairs_open))
        compose.onNode(readsAs("Other, 1 entry")).assertExists()
        compose.waitForText("2 entries · Overdue: Oil change, Sat 12 Dec")
        // By name, and Other last.
        val tops = listOf("Boiler, ", "Car, ", "Other, ").map { compose.onNode(rowMatcher(it)).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun aThingOpensInPlaceWithItsTotalAndItsEntriesAndBackGoesToTheList() {
        seed {
            val car = newThing("Car")
            newEntry(car, cost = Money(18_000, "GEL"), next = NEXT_YEAR)
            newEntry(car, title = "Tyres", kind = EntryKind.REPAIR, day = LocalDate.of(2025, 11, 3), cost = Money(4_000, "USD"))
        }
        start(ready = "Car")
        compose.openThing("Car")

        compose.waitFor(readsAs("Total, 180.00 Georgian laris, 40.00 US dollars"))
        compose.onNode(readsAs("Oil change, service, Thursday 24 December, 180.00 Georgian laris, next on Friday, 24 December 2027"))
            .assert(hasAction(R.string.repairs_edit))
            .assert(hasText("Thu 24 Dec · Service · 180.00 GEL · Next: Fri, 24 Dec 2027"))
        compose.onNode(readsAs("Tyres, repair, Monday, 3 November 2025, 40.00 US dollars")).assertExists()

        pressBack()
        compose.waitFor(heading(R.string.repairs_things))
        compose.onNode(rowMatcher("Tyres, ")).assertDoesNotExist()
    }

    @Test
    fun otherHasNoMenuAndSaysSoOnceItsLastEntryGoes() {
        val chain = seed { newEntry(title = "Bike chain") }
        start(ready = words(R.string.repairs_other))
        compose.openThing(words(R.string.repairs_other))
        compose.waitFor(rowMatcher("Bike chain, "))
        compose.onNode(hasContentDescription(words(DesignR.string.shk_more_options))).assertDoesNotExist()

        seed { deleteEntry(chain) }
        compose.waitForText(words(R.string.repairs_no_entries_yet))
        compose.onNode(heading(R.string.repairs_other)).assertExists()
    }

    @Test
    @Config(qualifiers = TABLET)
    fun fromEightHundredFortyDpTheThingOpensBesideTheList() {
        seed {
            newEntry(newThing("Car"))
            newEntry(newThing("Boiler"), title = "Yearly check")
        }
        start(ready = "Car")
        compose.waitForText(words(R.string.repairs_choose_thing))

        compose.tap(rowMatcher("Car, "))
        compose.waitFor(rowMatcher("Oil change, "))
        compose.onNode(rowMatcher("Car, ")).assertIsSelected()
        compose.tap(rowMatcher("Boiler, "))
        compose.waitFor(rowMatcher("Yearly check, "))
        compose.onNode(rowMatcher("Boiler, ")).assertIsSelected()
        assertNoText(words(R.string.repairs_choose_thing))
    }

    @Test
    fun newThingAsksForANameAndTheNewThingOpens() {
        start()
        compose.tap(R.string.repairs_new_thing)
        compose.waitFor(field(R.string.repairs_name))
        compose.onNode(field(R.string.repairs_name)).assertIsFocused()
        compose.tap(R.string.repairs_save)
        compose.waitFor(hasError("Enter a name."))
        compose.type(R.string.repairs_name, "a".repeat(61))
        compose.tap(R.string.repairs_save)
        compose.waitFor(hasError("A name has at most 60 characters."))

        compose.type(R.string.repairs_name, " Car ")
        compose.onNode(field(R.string.repairs_name)).performImeAction()

        compose.waitFor(hasText("Car") and isHeading())
        compose.waitForText(words(R.string.repairs_no_entries_yet))
        compose.waitForGone(isDialog())
    }

    @Test
    fun aNameThatTheDatabaseRefusesStaysInTheDialog() {
        start()
        refuseWritesTo("thing")
        compose.tap(R.string.repairs_new_thing)
        compose.type(R.string.repairs_name, "Car")
        compose.tap(R.string.repairs_save)

        compose.waitFor(hasError(words(R.string.repairs_thing_not_saved)))
        compose.onNode(field(R.string.repairs_name) and hasText("Car", substring = true)).assertExists()
        acceptWritesTo("thing")
        compose.tap(R.string.repairs_save)
        compose.waitFor(hasText("Car") and isHeading())
    }

    @Test
    fun renameChangesTheNameInTheTopBarAndTheList() {
        startInCar()
        compose.openMenu()
        compose.tap(R.string.repairs_rename)
        compose.waitFor(field(R.string.repairs_name) and hasText("Car", substring = true))
        compose.type(R.string.repairs_name, "Van")
        compose.tap(R.string.repairs_save)

        compose.waitFor(hasText("Van") and isHeading())
        pressBack()
        compose.waitFor(readsAs("Van, no entries"))
    }

    @Test
    fun deleteThingAsksWithItsCountsAndUndoBringsAllBack() {
        val car = seed { newThing("Car").also { newEntry(it) } }
        start(ready = "Car")
        compose.openThing("Car")
        askToDelete("Car")
        compose.onNode(hasText("This deletes its 1 entry.")).assertExists()
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(isDialog())
        assertEquals(1, entriesOf(car).size)

        askToDelete("Car")
        compose.tap(R.string.repairs_delete)
        compose.waitForText(words(R.string.repairs_thing_deleted))
        compose.waitForText(words(R.string.repairs_no_things))
        compose.tap(DesignR.string.shk_undo)

        compose.waitFor(readsAs("Car, 1 entry"))
        assertEquals(1, entriesOf(car).size)
    }

    @Test
    fun whenItsThingIsDeletedElsewhereItClosesWithItsQuestion() {
        val car = startInCar()
        askToDelete("Car")

        seed { deleteThing(car, emptySet()) }
        compose.waitForText(words(R.string.repairs_no_things))
        compose.waitForGone(hasText(words(R.string.repairs_delete_question, "Car")))
    }

    @Test
    fun aDeleteTheDatabaseRefusesSaysSoInTheSnackbar() {
        startInCar()
        askToDelete("Car")
        refuseWritesTo("thing")
        compose.tap(R.string.repairs_delete)

        compose.waitForText(words(R.string.repairs_not_changed))
        assertEquals(listOf("Car"), storedThings().map { it.name })
    }

    /** Another destination ends the **Undo**, and nothing can bring the entry back then: its words go. */
    @Test
    fun goingToAnotherDestinationEndsTheUndoAndWipes() {
        val id = seed { newEntry(newThing("Car"), note = "5W-30") }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(R.string.repairs_delete)
        compose.waitForText(words(R.string.repairs_entry_deleted))
        compose.destination(R.string.repairs_settings)

        compose.waitForGone(hasText(words(R.string.repairs_entry_deleted)))
        waitUntilWiped(id)
    }

    @Test
    fun aDeletedEntryIsWipedWhenItsSnackbarGoesByItself() {
        val id = seed { newEntry(newThing("Car"), note = "5W-30") }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(R.string.repairs_delete)
        compose.waitForText(words(R.string.repairs_entry_deleted))

        // The snackbar counts on the screen's clock.
        compose.mainClock.advanceTimeBy(60_000)
        compose.waitForGone(hasText(words(R.string.repairs_entry_deleted)))
        waitUntilWiped(id)
    }

    // Next.

    @Test
    fun nextHasTheOverdueOnesFirstEachWithItsThingItsDayAndItsTime() {
        seed {
            val car = newThing("Car")
            newEntry(car, next = NEXT_YEAR)
            newEntry(car, title = "Tyres", next = NextOne(LocalDate.of(2026, 12, 12), 540))
            newEntry(title = "Bike chain", next = NextOne(TODAY, 18 * 60 + 30))
        }
        start(ready = "Car")
        compose.destination(R.string.repairs_next)

        val rows = listOf(
            "Tyres, Car, Saturday 12 December at 09:00, overdue",
            "Bike chain, today at 18:30",
            "Oil change, Car, Friday, 24 December 2027 at 09:00",
        )
        rows.forEach { compose.waitFor(readsAs(it)) }
        compose.waitForText("Car · Fri, 24 Dec 2027, 09:00")
        val order = listOf(heading(R.string.repairs_overdue), readsAs(rows[0]), heading(R.string.repairs_to_come), readsAs(rows[1]), readsAs(rows[2]))
        val tops = order.map { compose.onNode(it).fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)

        // The form opens over Next, on the entry, where Log it is.
        compose.openEntry("Tyres")
        compose.waitForText(words(R.string.repairs_log_it))
        compose.waitFor(readsAs("Next day, Sat, 12 Dec 2026"))
        compose.onNode(readsAs("Next time, 09:00")).assertExists()
    }

    @Test
    fun withNothingToComeNextSaysSoAndBackGoesToThings() {
        start()
        compose.destination(R.string.repairs_next)
        compose.waitForText(words(R.string.repairs_nothing_to_come))
        pressBack()
        compose.waitFor(heading(R.string.repairs_things))
    }

    /** The open thing waits under the other destinations. */
    @Test
    fun theOpenThingIsStillOpenAfterAnotherDestination() {
        startInCar()
        compose.destination(R.string.repairs_next)
        compose.waitFor(heading(R.string.repairs_next))
        compose.destination(R.string.repairs_things)
        compose.waitFor(hasText("Car") and isHeading())
    }

    // The entry form.

    @Test
    fun aNewEntryIsWrittenAsItIsTyped() {
        seed { newThing("Boiler") }
        startInCar()
        compose.openNewEntry()
        compose.onNode(field(R.string.repairs_what_was_done)).assertIsFocused()
        chip(R.string.repairs_repair).assertIsSelected()
        compose.waitFor(readsAs("Thing, Car"))
        compose.onNode(readsAs("Date, Thu, 24 Dec 2026")).assertExists()

        compose.type(R.string.repairs_what_was_done, "Yearly check")
        compose.tap(R.string.repairs_service)
        compose.tap(readsAs("Thing, Car"))
        compose.waitFor(isDialog())
        compose.tap(hasText("Boiler") and hasAnyAncestor(isDialog()))
        compose.waitFor(readsAs("Thing, Boiler"))
        compose.tap(rowMatcher("Date, "))
        chooseTheDay(" 1 December 2026")
        compose.waitFor(readsAs("Date, Tue, 1 Dec 2026"))
        compose.type(R.string.repairs_cost, "180.5")
        chooseTheCurrency("gel", "GEL")
        compose.type(R.string.repairs_note, "New filter")
        compose.tap(R.string.repairs_add_next_one)
        compose.waitFor(readsAs("Next day, Wed, 1 Dec 2027"))
        compose.tap(rowMatcher("Next time, "))
        chooseTheTime("18", "30")
        compose.waitFor(readsAs("Next time, 18:30"))
        compose.tap(R.string.repairs_save)

        compose.waitForText(words(R.string.repairs_entry_added))
        compose.waitForGone(heading(R.string.repairs_new_entry))
        val boiler = storedThings().single { it.name == "Boiler" }.id
        val next = NextOne(LocalDate.of(2027, 12, 1), 18 * 60 + 30)
        assertEquals(
            listOf(EntryContent(boiler, EntryKind.SERVICE, "Yearly check", LocalDate.of(2026, 12, 1), Money(18_050, "GEL"), "New filter", next)),
            entriesOf(boiler),
        )
    }

    @Test
    fun wrongFieldsSayWhyUnderThemAndNothingIsWritten() {
        val car = startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_cost, "0")
        compose.type(R.string.repairs_note, "n".repeat(2_001))
        compose.tap(R.string.repairs_save)

        compose.waitFor(hasError("Enter what was done."))
        compose.onNode(hasError("Enter an amount above zero.")).assertExists()
        compose.onNode(hasError("A note has at most 2,000 characters.")).assertExists()
        compose.type(R.string.repairs_what_was_done, "a".repeat(101))
        compose.waitFor(hasError("Use at most 100 characters."))
        assertEquals(emptyList<EntryContent>(), entriesOf(car))
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysARefusedSaveScrollsToTheFirstWrongField() {
        startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_cost, "x")
        repeat(2) {
            scrollToSave()
            compose.tap(R.string.repairs_save)
            compose.waitFor(hasError("Enter what was done."))
            compose.onNode(hasError("Enter what was done.")).assertIsDisplayed()
        }
        compose.type(R.string.repairs_what_was_done, "Oil change")
        scrollToSave()
        compose.tap(R.string.repairs_save)
        compose.waitForIdle()
        compose.onNode(field(R.string.repairs_cost)).assertIsDisplayed()
    }

    @Test
    fun anEntryTheDatabaseRefusesSaysSoAboveTheButtonsAndTheFormStays() {
        val car = startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        refuseWritesTo("entry")
        compose.tap(R.string.repairs_save)

        val words = hasText(words(R.string.repairs_entry_not_saved))
        compose.waitFor(words)
        compose.onNode(words).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        acceptWritesTo("entry")
        compose.tap(R.string.repairs_save)
        compose.waitForText(words(R.string.repairs_entry_added))
        assertEquals(1, entriesOf(car).size)
    }

    @Test
    fun deleteInTheFormClosesItAndUndoBringsTheEntryBack() {
        val car = seed { newThing("Car").also { newEntry(it, note = "5W-30") } }
        val before = entriesOf(car)
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(R.string.repairs_delete)

        compose.waitForText(words(R.string.repairs_entry_deleted))
        compose.waitForText(words(R.string.repairs_no_entries_yet))
        compose.tap(DesignR.string.shk_undo)
        compose.waitFor(rowMatcher("Oil change, "))
        assertEquals(before, entriesOf(car))
    }

    /** The sheet covers the screen that offered it, so the **Undo** moves onto the sheet. */
    @Test
    fun anUndoStaysInSightOverAFormThatOpens() {
        val car = seed {
            newThing("Car").also {
                newEntry(it)
                newEntry(it, title = "Tyres")
            }
        }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(R.string.repairs_delete)
        compose.waitForText(words(R.string.repairs_entry_deleted))
        compose.openEntry("Tyres")

        val undo = hasText(words(DesignR.string.shk_undo)) and hasClickAction()
        compose.waitFor(undo and hasAnyAncestor(isDialog()))
        // Under the form's buttons, not over them.
        scrollToSave()
        assertIsUnder(undo, save)
        compose.tap(undo)
        compose.waitForGone(undo)
        compose.waitUntil(WAIT_MILLIS) { entriesOf(car).size == 2 }
        // The form is as it was.
        compose.onNode(field(R.string.repairs_what_was_done) and hasText("Tyres", substring = true)).assertExists()
    }

    // Closing the form.

    @Test
    fun closingAChangedFormAsksFirstAndKeepEditingBringsItBack() {
        startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        compose.swipeTheSheetDown()

        compose.waitForText(words(R.string.repairs_discard_question))
        compose.tap(R.string.repairs_keep_editing)
        compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change", substring = true))
        compose.swipeTheSheetDown()
        compose.tap(R.string.repairs_discard)

        compose.waitForGone(heading(R.string.repairs_new_entry))
        compose.openNewEntry()
        compose.onNode(hasText("Oil change") and IS_EDITABLE).assertDoesNotExist()
    }

    @Test
    fun closingAFormWithNoChangeClosesItAtOnceAndItOpensAgain() {
        startInCar()
        repeat(2) {
            compose.openNewEntry()
            compose.swipeTheSheetDown()
            compose.waitForGone(heading(R.string.repairs_new_entry))
            assertNoText(words(R.string.repairs_discard_question))
        }
    }

    /** The user swiped it away, so it does not come back while Save writes, nor after. */
    @Test
    fun aFormSwipedAwayWhileItsSaveWritesStaysAwayOnceItIsWritten() {
        startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        testApp.test.databaseWork.close()
        compose.tap(R.string.repairs_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(heading(R.string.repairs_new_entry))
        assertNoText(words(R.string.repairs_discard_question))

        testApp.test.databaseWork.open()
        compose.waitForText(words(R.string.repairs_entry_added))
        compose.onNode(heading(R.string.repairs_new_entry)).assertDoesNotExist()
        // What was under the sheet can be used: no window without a sheet is left over it.
        compose.openEntry("Oil change")
    }

    @Test
    fun aFormSwipedAwayWhileItsSaveWritesComesBackIfTheDatabaseRefusesIt() {
        startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        refuseWritesTo("entry")
        testApp.test.databaseWork.close()
        compose.tap(R.string.repairs_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(heading(R.string.repairs_new_entry))

        testApp.test.databaseWork.open()
        compose.waitForText(words(R.string.repairs_entry_not_saved))
        compose.onNode(field(R.string.repairs_what_was_done) and hasText("Oil change", substring = true)).assertExists()
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAFormThatComesBackShowsThatItsSaveWasRefused() {
        startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    @Test
    fun underALongNoteAFormThatComesBackShowsThatItsSaveWasRefused() {
        seed { newEntry(newThing("Car")) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.type(R.string.repairs_note, "New filter.\n".repeat(40) + "5W-30.")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    /** The snackbar is on the screen while the form is away, and comes back with it. The room that the sheet makes for it hides neither the words nor Save. */
    @Test
    fun whileUndoShowsAFormThatComesBackShowsThatItsSaveWasRefused() {
        seed { newThing("Car").also { newEntry(it) } }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(R.string.repairs_delete)
        compose.waitForText(words(R.string.repairs_entry_deleted))
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Tyres")
        aSaveRefusedAfterTheSwipeSaysSoInSight()

        val undo = hasText(words(DesignR.string.shk_undo)) and hasClickAction()
        compose.waitFor(undo and hasAnyAncestor(isDialog()))
        assertShowsWhole(hasText(words(R.string.repairs_entry_not_saved)))
        assertIsUnder(undo, save)

        // The same after Keep editing, at once too, when the sheet has not quite gone.
        for (atOnce in listOf(false, true)) {
            askAndKeepEditing(atOnce)
            compose.waitFor(undo and hasAnyAncestor(isDialog()))
            assertShowsWhole(hasText(words(R.string.repairs_entry_not_saved)))
            assertIsUnder(undo, save)
        }
    }

    /** Swipes the open form away and presses **Keep editing**, [atOnce] in the frame in which the question shows. */
    private fun askAndKeepEditing(atOnce: Boolean) {
        val question = hasText(words(R.string.repairs_discard_question))
        compose.mainClock.autoAdvance = !atOnce
        compose.swipeTheSheetDown()
        if (atOnce) {
            compose.waitUntil(WAIT_MILLIS) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.tap(R.string.repairs_keep_editing)
        compose.mainClock.autoAdvance = true
        compose.waitForGone(question)
        compose.waitFor(save)
        compose.waitForIdle()
    }

    /**
     * Swipes the form away while its Save waits for the database, which then
     * refuses it: the form comes back, and its words are in sight with Save
     * under them. Words at the edge of the window would be under a phone's
     * navigation bar, which Robolectric does not have.
     */
    private fun aSaveRefusedAfterTheSwipeSaysSoInSight() {
        refuseWritesTo("entry")
        testApp.test.databaseWork.close()
        scrollToSave()
        compose.tap(R.string.repairs_save)
        compose.swipeTheSheetDown()
        compose.waitForGone(field(R.string.repairs_what_was_done))
        testApp.test.databaseWork.open()

        compose.waitForText(words(R.string.repairs_entry_not_saved))
        assertShowsWhole(hasText(words(R.string.repairs_entry_not_saved)))
        assertShowsWhole(save)
    }

    /** The sheet of a form that closed still slides down. A choice of a currency would have no form left to go to. */
    @Test
    fun theCurrencyDialogDoesNotOpenFromAFormThatIsClosing() {
        startInCar()
        compose.openNewEntry()
        // Frame by frame, while the sheet still shows.
        compose.mainClock.autoAdvance = false
        compose.onNode(hasText(words(R.string.repairs_cancel)) and hasClickAction()).tapAsTalkBack()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        compose.onNode(rowMatcher("Currency, ")).tapAsTalkBack()
        compose.mainClock.autoAdvance = true
        compose.waitForGone(heading(R.string.repairs_new_entry))
        compose.waitForIdle()
        compose.onNode(field(MoneyR.string.money_search_currencies)).assertDoesNotExist()
    }

    @Test
    fun whenItsEntryIsDeletedElsewhereTheCurrencyDialogGoesWithTheForm() {
        val id = seed { newEntry(newThing("Car")) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(rowMatcher("Currency, "))
        compose.waitFor(field(MoneyR.string.money_search_currencies))

        seed { deleteEntry(id) }
        compose.waitForGone(field(MoneyR.string.money_search_currencies))
        compose.waitForGone(heading(R.string.repairs_edit_entry))
        compose.waitForText(words(R.string.repairs_no_entries_yet))
    }

    @Test
    fun whenItsEntryIsDeletedElsewhereTheDatePickerGoesWithTheForm() {
        val id = seed { newEntry(newThing("Car")) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(rowMatcher("Date, "))
        val picker = aDatePicker
        compose.waitFor(picker)

        // Frame by frame: the picker goes at once, while the sheet still slides down.
        compose.mainClock.autoAdvance = false
        seed { deleteEntry(id) }
        compose.waitUntil(WAIT_MILLIS) {
            compose.mainClock.advanceTimeByFrame()
            compose.onAllNodes(picker).fetchSemanticsNodes().isEmpty()
        }
        compose.onNode(heading(R.string.repairs_edit_entry)).assertExists()
        compose.mainClock.autoAdvance = true
        compose.waitForGone(heading(R.string.repairs_edit_entry))
    }

    @Test
    @Config(qualifiers = TABLET)
    fun afterTwoQuickPressesOnlyTheFirstOpensSomething() {
        startInCar()
        // The form waits for the database, so that the second press comes before it shows.
        testApp.test.databaseWork.close()
        compose.tap(R.string.repairs_add_entry)
        compose.tap(R.string.repairs_new_thing)
        compose.onNode(isDialog()).assertDoesNotExist()
        testApp.test.databaseWork.open()

        compose.waitFor(heading(R.string.repairs_new_entry))
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(heading(R.string.repairs_new_entry))
        compose.onNode(field(R.string.repairs_name)).assertDoesNotExist()
    }

    // What Android keeps.

    @Test
    fun theFormAndTheOpenThingStayWhenThePhoneIsTurned() {
        seed { newEntry(newThing("Car"), next = NEXT_YEAR) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.type(R.string.repairs_note, "5W-30")
        scenario.recreate()

        compose.waitFor(field(R.string.repairs_note) and hasText("5W-30", substring = true))
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(heading(R.string.repairs_edit_entry))
        compose.waitFor(hasText("Car") and isHeading())
    }

    /** Android stops Repairs in the background, and brings it back later with its saved state alone. */
    @Test
    fun theFormAndTheOpenThingComeBackAfterAStop() {
        seed { newEntry(newThing("Car"), next = NEXT_YEAR) }
        val state = Bundle()
        Robolectric.buildActivity(RepairsActivity::class.java).setup().use { first ->
            compose.openThing("Car")
            compose.openEntry("Oil change")
            compose.type(R.string.repairs_note, "5W-30")
            compose.waitForIdle()
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(RepairsActivity::class.java).setup(state).use {
            compose.waitFor(field(R.string.repairs_note) and hasText("5W-30", substring = true))
            compose.waitFor(readsAs("Thing, Car"))
            compose.tap(R.string.repairs_cancel)
            compose.waitForGone(heading(R.string.repairs_edit_entry))
            compose.waitFor(hasText("Car") and isHeading())
        }
    }

    /** The date picker is open in the second form when Android stops Repairs. It comes back with that form, and never over another entry. */
    @Test
    fun anOpenPickerComesBackAfterAStopWithItsOwnFormOnly() {
        seed { newThing("Car").let { car -> listOf("Oil change", "Tyres", "Wipers").forEach { newEntry(car, title = it) } } }
        val state = Bundle()
        Robolectric.buildActivity(RepairsActivity::class.java).setup().use { first ->
            compose.openThing("Car")
            openAndCancel("Oil change")
            compose.openEntry("Tyres")
            compose.tap(readsAs("Date, Thu, 24 Dec 2026"))
            compose.waitFor(aDatePicker)
            compose.waitForTheWork()
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(RepairsActivity::class.java).setup(state).use {
            compose.waitFor(aDatePicker)
            closeThePicker()
            compose.waitForGone(aDatePicker)
            compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Tyres", substring = true))
            compose.tap(R.string.repairs_cancel)
            compose.waitForGone(heading(R.string.repairs_edit_entry))
            listOf("Oil change", "Wipers", "Tyres").forEach { openAndCancel(it) }
        }
    }

    /** The form is there before the things, the photos and the day are read. It would name no thing, and offer a wrong day. */
    @Test
    fun aFormThatComesBackAfterAStopWaitsForWhatStandsAroundIt() {
        seed { newEntry(newThing("Car")) }
        val state = Bundle()
        Robolectric.buildActivity(RepairsActivity::class.java).setup().use { first ->
            compose.openThing("Car")
            compose.openEntry("Oil change")
            compose.waitForTheWork()
            first.saveInstanceState(state)
        }

        testApp.test.work.close()
        Robolectric.buildActivity(RepairsActivity::class.java).setup(state).use {
            compose.waitForIdle()
            compose.onNode(heading(R.string.repairs_edit_entry)).assertDoesNotExist()

            testApp.test.work.open()
            compose.waitFor(heading(R.string.repairs_edit_entry))
            compose.onNode(readsAs("Thing, Car")).assertExists()
        }
    }

    /** **OK** of the date picker, or of the time picker. */
    private val aDatePicker = hasText(words(DesignR.string.shk_ok)) and hasClickAction()

    /** Opens the entry [title] of the open thing, sees that no picker is over its form, and closes it. */
    private fun openAndCancel(title: String) {
        compose.openEntry(title)
        compose.waitFor(field(R.string.repairs_what_was_done) and hasText(title, substring = true))
        compose.waitForTheWork()
        compose.onNode(aDatePicker).assertDoesNotExist()
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(heading(R.string.repairs_edit_entry))
    }

    /**
     * AndroidX passes over a `SavedStateHandle` that is empty, and would
     * bring back what it held at the last turn of the phone. A second Save
     * would then add the entry twice.
     */
    @Test
    fun aFormThatWasSavedAfterATurnDoesNotComeBackAfterAStop() {
        val car = seed { newThing("Car") }
        val state = Bundle()
        Robolectric.buildActivity(RepairsActivity::class.java).setup().use { first ->
            compose.openThing("Car")
            compose.openNewEntry()
            compose.type(R.string.repairs_what_was_done, "Oil change")
            first.recreate()
            compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change", substring = true))
            compose.tap(R.string.repairs_save)
            compose.waitForGone(heading(R.string.repairs_new_entry))
            compose.waitFor(rowMatcher("Oil change, "))
            pressBackIn(first.get())
            compose.waitFor(heading(R.string.repairs_things))
            compose.waitForTheWork()
            first.saveInstanceState(state)
        }

        Robolectric.buildActivity(RepairsActivity::class.java).setup(state).use {
            compose.waitFor(rowMatcher("Car, "))
            compose.waitForTheWork()
            compose.onNode(heading(R.string.repairs_new_entry)).assertDoesNotExist()
            compose.onNode(heading(R.string.repairs_things)).assertExists()
        }
        assertEquals(1, entriesOf(car).size)
    }

    // The next one.

    @Test
    fun logItOpensANewFormForTheSameWorkAndItsSaveTakesTheNextOne() {
        val car = seed { newThing("Car").also { newEntry(it, day = TODAY.minusYears(1), cost = Money(18_000, "GEL"), note = "5W-30", next = NextOne(TODAY, 540)) } }
        val before = entriesOf(car).single()
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(R.string.repairs_log_it)

        compose.waitFor(heading(R.string.repairs_new_entry))
        compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change", substring = true))
        compose.onNode(field(R.string.repairs_what_was_done)).assertIsNotFocused()
        chip(R.string.repairs_service).assertIsSelected()
        listOf("Thing, Car", "Date, Thu, 24 Dec 2026", "Currency, ${format.currencyRow("GEL")}").forEach { compose.waitFor(readsAs(it)) }
        assertNoText(words(R.string.repairs_log_it))
        assertNoText("5W-30")
        // Cancel leaves the old entry as it was.
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(heading(R.string.repairs_new_entry))
        assertEquals(listOf(before), entriesOf(car))

        compose.openEntry("Oil change")
        compose.tap(R.string.repairs_log_it)
        compose.waitFor(heading(R.string.repairs_new_entry))
        compose.tap(R.string.repairs_save)
        compose.waitForText(words(R.string.repairs_entry_added))
        assertEquals(listOf(EntryContent(car, EntryKind.SERVICE, "Oil change", TODAY, null, "", null), before.copy(next = null)), entriesOf(car))
    }

    /** It is for the entry as it is stored: with a change, which of the two would it mean? */
    @Test
    fun logItGoesOnceTheFormHasAChange() {
        seed { newEntry(newThing("Car"), next = NEXT_YEAR) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.waitForText(words(R.string.repairs_log_it))
        compose.type(R.string.repairs_note, "5W-30")
        compose.waitForGone(hasText(words(R.string.repairs_log_it)))
        compose.type(R.string.repairs_note, "")
        compose.waitForText(words(R.string.repairs_log_it))
    }

    @Test
    fun removeTakesTheNextOneAway() {
        val car = seed { newThing("Car").also { newEntry(it, next = NEXT_YEAR) } }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(hasContentDescription("Remove the next one"))
        compose.waitForText(words(R.string.repairs_no_next_one))
        compose.tap(R.string.repairs_save)
        compose.waitForGone(heading(R.string.repairs_edit_entry))
        assertNull(entriesOf(car).single().next)
    }

    @Test
    fun theTimePickerOfTheNextOneRefusesATimeThatHasPassed() {
        startInCar()
        compose.openNewEntry()
        compose.tap(R.string.repairs_add_next_one)
        compose.tap(rowMatcher("Next day, "))
        closeThePicker()
        testApp.test.clock.nowMillis = NEXT_YEAR.day.atTime(8, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        compose.tap(rowMatcher("Next time, "))
        chooseTheTime("8", "30", closes = false)
        compose.waitForText(words(R.string.repairs_time_has_passed))
        chooseTheTime("8", "31")
        compose.waitFor(readsAs("Next time, 08:31"))
    }

    /**
     * Its day is before the first one of the picker. So the picker chooses
     * none, and nobody can choose a day that has passed with one press. It
     * then opens on the month of the real clock, so no day is tapped here.
     */
    @Test
    fun theDatePickerOfAnOverdueNextOneOpensWithNoDayChosen() {
        seed { newEntry(newThing("Car"), day = TODAY.minusDays(20), next = NextOne(TODAY.minusDays(2), 540)) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(rowMatcher("Next day, "))
        compose.waitFor(aDatePicker)
        compose.onNode(aDatePicker).assertIsNotEnabled()

        closeThePicker()
        compose.waitFor(readsAs("Next day, Tue, 22 Dec 2026"))
    }

    /** The picker offers no year before this one. */
    @Test
    fun theDatePickerOfAnOverdueNextOneOfAnotherYearOpens() {
        val car = seed { newThing("Car").also { newEntry(it, day = LocalDate.of(2024, 5, 2), next = NextOne(LocalDate.of(2025, 5, 2), 540)) } }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(rowMatcher("Next day, "))
        closeThePicker()
        compose.waitFor(readsAs("Next day, Fri, 2 May 2025"))
        // Another change is written, although that moment has passed.
        compose.type(R.string.repairs_note, "5W-30")
        compose.tap(R.string.repairs_save)
        compose.waitForGone(heading(R.string.repairs_edit_entry))
        assertEquals("5W-30" to NextOne(LocalDate.of(2025, 5, 2), 540), entriesOf(car).single().let { it.note to it.next })
    }

    /** As after the clock was set back: the entry is of a year that has not come yet. */
    @Test
    fun theDatePickerOfAnEntryOfAYearToComeOpens() {
        testApp.test.clock.nowMillis = LocalDate.of(2090, 6, 1).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        seed { newEntry(newThing("Car"), day = LocalDate.of(2091, 1, 2)) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.tap(rowMatcher("Date, "))
        closeThePicker()
        compose.waitFor(readsAs("Date, Tue, 2 Jan 2091"))
    }

    /** No phone's picker shows a day after the last one, so there is nothing to add. */
    @Test
    fun afterTheLastDayNoNextOneCanBeAddedAndTheFormStillWorks() {
        testApp.test.clock.nowMillis = LocalDate.of(2101, 6, 1).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val car = startInCar()
        compose.openNewEntry()
        compose.waitFor(readsAs("Date, Wed, 1 Jun 2101"))
        compose.onNode(hasText(words(R.string.repairs_add_next_one)) and hasClickAction()).assertIsNotEnabled()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        compose.tap(R.string.repairs_save)
        compose.waitForText(words(R.string.repairs_entry_added))
        assertEquals(1, entriesOf(car).size)
    }

    // Reading and the keyboard.

    @Test
    fun whenTheDatabaseCannotBeReadEachScreenSaysSoAndTheFormKeepsWhatIsTyped() {
        startInCar()
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        sql("ALTER TABLE thing RENAME TO thing_away", "UPDATE thing_away SET id = id")
        compose.waitForText(words(R.string.repairs_could_not_open))
        compose.onNode(field(R.string.repairs_what_was_done) and hasText("Oil change", substring = true)).assertExists()

        sql("ALTER TABLE thing_away RENAME TO thing", "UPDATE thing SET id = id")
        compose.waitForGone(hasText(words(R.string.repairs_could_not_open)))
        compose.tap(R.string.repairs_save)
        compose.waitFor(rowMatcher("Oil change, "))
    }

    /** The box shows "GEL". TalkBack reads the name, with the label. */
    @Test
    fun theCurrencyOfTheCostIsReadByItsName() {
        seed { newEntry(newThing("Car"), cost = Money(18_000, "GEL")) }
        start(ready = "Car")
        compose.openThing("Car")
        compose.openEntry("Oil change")
        compose.waitFor(field(R.string.repairs_cost) and hasText("180.00", substring = true))
        compose.onNode(field(R.string.repairs_cost)).assert(hasText("Georgian Lari")).assert(!hasText("GEL"))
    }

    /** What is typed is the user's own: the keyboard is asked not to learn it, and may still suggest. */
    @Test
    fun theKeyboardIsAskedNotToLearnWhatIsTyped() {
        startInCar()
        compose.openNewEntry()
        listOf(R.string.repairs_what_was_done, R.string.repairs_cost, R.string.repairs_note).forEach(::assertTheKeyboardDoesNotLearn)
        compose.tap(R.string.repairs_cancel)
        compose.waitForGone(heading(R.string.repairs_new_entry))
        compose.openMenu()
        compose.tap(R.string.repairs_rename)
        compose.waitFor(field(R.string.repairs_name))
        assertTheKeyboardDoesNotLearn(R.string.repairs_name)
    }

    // Settings.

    @Test
    fun settingsCountsThePhotosAndNamesTheVersion() {
        start()
        compose.destination(R.string.repairs_settings)
        compose.waitForText(words(R.string.repairs_no_photos))
        val version = ApplicationProvider.getApplicationContext<Application>().run { packageManager.getPackageInfo(packageName, 0).versionName }
        compose.waitForText(checkNotNull(version))

        val photos = listOf(newPhoto(), newPhoto())
        seed { newEntry(photos = photos) }
        compose.waitForText("2 photos, ${format.size(photos.sumOf { it.size })} of 2 GB")
    }

    /** The chip with the words of string [label] in the open form. */
    private fun chip(label: Int) = compose.onNode(hasText(words(label)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))

    /** The open date picker's own **Cancel**, not that of the form behind it. */
    private fun closeThePicker() {
        val ok = hasText(words(DesignR.string.shk_ok))
        compose.tap(hasText(words(DesignR.string.shk_cancel)) and hasAnyAncestor(hasAnyDescendant(ok)))
        compose.waitForGone(ok)
    }

    private fun chooseTheDay(day: String) {
        compose.tap(hasText(day, substring = true))
        compose.tap(DesignR.string.shk_ok)
        compose.waitForGone(hasText(words(DesignR.string.shk_ok)))
    }

    private fun chooseTheTime(hour: String, minute: String, closes: Boolean = true) {
        compose.waitFor(field(DesignR.string.shk_hour))
        compose.onNode(field(DesignR.string.shk_hour)).performTextReplacement(hour)
        compose.onNode(field(DesignR.string.shk_minute)).performTextReplacement(minute)
        compose.tap(DesignR.string.shk_ok)
        if (closes) compose.waitForGone(field(DesignR.string.shk_hour))
    }

    private fun chooseTheCurrency(search: String, code: String) {
        compose.tap(rowMatcher("Currency, "))
        compose.waitFor(field(MoneyR.string.money_search_currencies))
        compose.onNode(field(MoneyR.string.money_search_currencies)).performTextInput(search)
        compose.tap(hasText(format.currencyRow(code)) and hasAnyAncestor(isDialog()))
        compose.waitFor(readsAs("Currency, ${format.currencyRow(code)}"))
    }

    private fun askToDelete(thing: String) {
        compose.openMenu()
        compose.tap(R.string.repairs_delete_thing)
        compose.waitForText(words(R.string.repairs_delete_question, thing))
    }

    /** **Save** of the open form. */
    private val save by lazy { hasText(words(R.string.repairs_save)) and hasClickAction() }

    /** Scrolls the open form to its end, where Save is. */
    private fun scrollToSave() {
        compose.onNode(save).performScrollTo()
    }

    /** What [matcher] finds is on the screen from its top to its bottom. */
    private fun assertShowsWhole(matcher: SemanticsMatcher) {
        val node = compose.onNode(matcher).assertIsDisplayed().fetchSemanticsNode()
        assertEquals("Its height on the screen", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    /** All of [below] shows, and so does all of [above], which ends where it starts or before. */
    private fun assertIsUnder(below: SemanticsMatcher, above: SemanticsMatcher) {
        listOf(below, above).forEach(::assertShowsWhole)
        val top = compose.onNode(below).fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNode(above).fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("It starts at $top, and what is above it ends at $bottom", top >= bottom)
    }

    /** The entry [id], which is deleted, loses its words. */
    private fun waitUntilWiped(id: String) =
        compose.waitUntil(WAIT_MILLIS) { runBlocking { testApp.repairs.database.entries().find(id) }?.let { it.title.isEmpty() && it.note.isEmpty() } == true }

    private fun pressBack() = scenario.onActivity(::pressBackIn).also { compose.waitForIdle() }

    private fun pressBackIn(activity: RepairsActivity) = activity.onBackPressedDispatcher.onBackPressed()

    /** Nothing shows [text]. */
    private fun assertNoText(text: String) {
        compose.waitForIdle()
        assertTrue("$text shows", compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty())
    }

    /** A row whose tap, as TalkBack offers it, has the words of string [action]. */
    private fun hasAction(action: Int) = SemanticsMatcher("has the action ${words(action)}") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(action)
    }

    /** The field labelled [label] gets the focus, and asks the keyboard not to learn what is typed, and still lets it suggest. The newest window has it: a dialog's, not the form's behind it. */
    private fun assertTheKeyboardDoesNotLearn(label: Int) {
        val what = words(label)
        compose.onNode(field(label)).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNode(field(label)).assertIsFocused()
        compose.waitForIdle()
        val info = EditorInfo()
        compose.runOnUiThread { checkNotNull(rootViews().asReversed().firstNotNullOfOrNull(::textEditor)) { "no field has the focus" }.onCreateInputConnection(info) }
        assertTrue("$what: no learning", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
        assertEquals("$what: suggestions stay", 0, info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
    }

    /**
     * The root view of every window of the app: the screen's, and those of
     * a sheet or a dialog. Android keeps them in `WindowManagerGlobal`,
     * which it does not show to apps, so the test reads it by reflection.
     */
    @Suppress("UNCHECKED_CAST")
    private fun rootViews(): List<View> {
        val global = Class.forName("android.view.WindowManagerGlobal")
        val instance = global.getMethod("getInstance").invoke(null)
        val views = global.getDeclaredField("mViews").apply { isAccessible = true }.get(instance) as List<View>
        return views.toList()
    }

    /** The view that takes the keyboard's input: a Compose view, once one of its fields has the focus. */
    private fun textEditor(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) textEditor(view.getChildAt(index))?.let { return it }
        }
        return null
    }
}

/** A phone, close to the Pixel 9 Pro, as in the screenshots, in British English. */
internal const val PHONE = "en-rGB-w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
private const val SIDEWAYS_PHONE = "en-rGB-w800dp-h360dp-normal-long-notround-land-420dpi"

/** An expanded window, from 840dp: the Pixel Tablet. */
private const val TABLET = "en-rGB-w1280dp-h800dp-xlarge-long-notround-land-xhdpi"
