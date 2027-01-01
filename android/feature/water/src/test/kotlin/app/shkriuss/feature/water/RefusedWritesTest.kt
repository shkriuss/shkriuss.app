package app.shkriuss.feature.water

import app.shkriuss.core.notify.Alarm
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.rename
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import java.time.LocalDate
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the screens do when the database refuses a write, as on a full
 * disk, or cannot be read just then: nothing changes, the screen says so,
 * and what was typed stays. A write that was stored is never called
 * refused, also when the reminders cannot read the database after it. On a
 * real database in memory, whose tables refuse each write, or have another
 * name, while a write must fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class RefusedWritesTest {
    private val water = RemindersSetup(clockAt(at(14, 5)))
    private val database = water.database
    private val repository = water.repository
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val date = WaterToday(water.time, scope) { awaitCancellation() }
    private val yesterday = THE_DAY.minusDays(1)
    private val models = StartedModels()

    @After
    fun close() {
        models.end()
        scope.cancel()
        database.close()
    }

    private fun today(stored: WaterRepository = repository, work: CoroutineContext = Dispatchers.Unconfined): DayViewModel =
        models.started(DayViewModel(stored, water.time, date, work = work)).also { model -> model.state.await { it.loaded } }

    private fun openDay(day: LocalDate, stored: WaterRepository, work: CoroutineContext): DayViewModel =
        models.started(DayViewModel(stored, water.time, date, day, work)).also { model -> model.state.await { it.loaded } }

    private fun settings(): SettingsViewModel =
        models.started(SettingsViewModel(repository, date, Dispatchers.Unconfined)).also { model -> model.state.await { it.loaded } }

    private fun drink(amountMl: Int): Drink = runBlocking { repository.addDrink(THE_DAY, 9 * 60, amountMl) }

    private fun storedDrinks(): List<Drink> = runBlocking { repository.drinksOf(THE_DAY).first().getOrThrow() }

    private fun storedSettings(): WaterSettings = runBlocking { repository.settingsNow() }

    /** Waits for the snackbar "Could not change your drinks. Try again.", and returns it. */
    private fun DayViewModel.couldNotChange(): DaySnackbar =
        checkNotNull(state.await { it.snackbar is DaySnackbar.CouldNotChange }.snackbar)

    // Today and Day.

    @Test
    fun aNewDrinkThatIsRefusedOpensTheSheetAgainWithWhatWasTyped() {
        val today = today()
        today.openAdd()
        today.onAmountChange("330")
        today.onTimeChange(13 * 60)
        database.refuseWritesTo(IntakeEntity.TABLE)
        today.save()

        val refused = checkNotNull(today.state.await { it.sheet?.saveFailed == true }.sheet)
        assertEquals("330" to 13 * 60, refused.amountText to refused.minuteOfDay)
        assertFalse(refused.isEdit)
        assertNull("The sheet says it, not a snackbar under it", today.state.value.snackbar)
        assertEquals(emptyList<Drink>(), storedDrinks())

        database.acceptWritesTo(IntakeEntity.TABLE)
        today.save()

        val saved = today.state.await { it.sheet == null && it.drinks.isNotEmpty() && it.snackbar != null }
        assertEquals(listOf(330 to 13 * 60), saved.drinks.map { it.amountMl to it.minuteOfDay })
        assertEquals(DrinkSnackbar.Kind.ADDED, (saved.snackbar as DrinkSnackbar).kind)
    }

    @Test
    fun aRefusedDrinkIsSavedInTheUnitItWasTypedInAlsoWhenTheUnitChangedMeanwhile() {
        runBlocking { repository.changeSettings { it.copy(unit = WaterUnit.US_FLUID_OUNCES) } }
        val today = today()
        today.state.await { it.unit == WaterUnit.US_FLUID_OUNCES }
        today.openAdd()
        today.onAmountChange("8")
        database.refuseWritesTo(IntakeEntity.TABLE)
        today.save()
        today.state.await { it.sheet?.saveFailed == true }

        runBlocking { repository.changeSettings { it.copy(unit = WaterUnit.MILLILITRES) } }
        today.state.await { it.unit == WaterUnit.MILLILITRES }
        database.acceptWritesTo(IntakeEntity.TABLE)
        today.save()

        assertEquals(listOf(237), today.state.await { it.sheet == null && it.drinks.isNotEmpty() }.drinks.map { it.amountMl })
    }

    @Test
    fun anEditThatIsRefusedKeepsTheDrinkAndOpensTheSheetAgainUntilASaveWorks() {
        val drink = drink(250)
        val today = today()
        today.openEdit(drink)
        today.onAmountChange("400")
        database.refuseWritesTo(IntakeEntity.TABLE)
        today.save()

        val refused = checkNotNull(today.state.await { it.sheet?.saveFailed == true }.sheet)
        assertEquals(drink.id to "400", refused.drinkId to refused.amountText)
        assertEquals(listOf(drink), storedDrinks())
        // The words stay while something is typed, and go with the next Save, also one that a field refuses.
        today.onAmountChange("")
        assertTrue(checkNotNull(today.state.await { it.sheet?.amountText == "" }.sheet).saveFailed)
        today.save()
        assertFalse(checkNotNull(today.state.await { it.sheet?.amountError == true }.sheet).saveFailed)

        database.acceptWritesTo(IntakeEntity.TABLE)
        today.onAmountChange("400")
        today.save()

        assertEquals(listOf(400), today.state.await { it.sheet == null && it.drinks.single().amountMl == 400 }.drinks.map { it.amountMl })
    }

    @Test
    fun aQuickAmountThatIsRefusedAddsNothingAndEachRefusalSaysSo() {
        val today = today()
        database.refuseWritesTo(IntakeEntity.TABLE)
        today.addQuick(1)

        val first = today.couldNotChange()
        today.addQuick(1)
        val second = checkNotNull(today.state.await { it.snackbar != first }.snackbar)

        assertTrue(second is DaySnackbar.CouldNotChange)
        assertNotEquals("A second refusal shows its own snackbar", first, second)
        today.snackbarDismissed(first)
        assertEquals(second, today.state.value.snackbar)
        today.snackbarDismissed(second)
        assertNull(today.state.await { it.snackbar == null }.snackbar)
        assertEquals(emptyList<Drink>(), storedDrinks())
    }

    @Test
    fun aDeleteThatIsRefusedKeepsTheDrink() {
        val drink = drink(250)
        val today = today()
        today.openEdit(drink)
        database.refuseWritesTo(IntakeEntity.TABLE)
        today.delete()

        today.couldNotChange()
        assertNull(today.state.value.sheet)
        assertEquals(listOf(drink), storedDrinks())
    }

    @Test
    fun anUndoThatIsRefusedChangesNothing() {
        val today = today()
        today.addQuick(1)
        val added = today.state.await { it.snackbar != null && it.drinks.size == 1 }
        today.openEdit(added.drinks.single())
        database.refuseWritesTo(IntakeEntity.TABLE)
        today.undo(added.snackbar as DrinkSnackbar)

        today.couldNotChange()
        assertEquals("The drink stays", added.drinks, storedDrinks())
        assertEquals("And so does its sheet", added.drinks.single().id, today.state.value.sheet?.drinkId)

        database.acceptWritesTo(IntakeEntity.TABLE)
        today.delete()
        val deleted = today.state.await { it.snackbar is DrinkSnackbar && it.drinks.isEmpty() }
        database.refuseWritesTo(IntakeEntity.TABLE)
        today.undo(deleted.snackbar as DrinkSnackbar)

        today.couldNotChange()
        assertEquals("The drink stays deleted", emptyList<Drink>(), storedDrinks())
    }

    @Test
    fun aSaveThatIsRefusedLeavesASheetThatOpenedMeanwhile() = onABusyPhone { stored, work ->
        val today = today(stored, work)
        today.openAdd()
        today.onAmountChange("330")
        work.hold()
        today.save()
        today.openAdd()
        today.onAmountChange("5")
        work.letGo()
        work.awaitIdle()

        today.couldNotChange()
        val open = checkNotNull(today.state.value.sheet)
        assertEquals("5", open.amountText)
        assertFalse(open.saveFailed)
    }

    @Test
    fun aSaveThatIsRefusedOpensNoSheetOnAnotherDay() = onABusyPhone { stored, work ->
        val day = openDay(THE_DAY, stored, work)
        day.openAdd()
        day.onAmountChange("330")
        work.hold()
        day.save()
        day.show(yesterday)
        work.letGo()
        work.awaitIdle()

        day.couldNotChange()
        assertEquals(yesterday, day.state.value.day)
        assertNull(day.state.value.sheet)
    }

    /** The sheet opened again on a day that the user had left, where nobody sees it. */
    @Test
    fun aSaveThatIsRefusedAfterItsDayWasLeftSaysSoOnTheNextDay() = onABusyPhone { stored, work ->
        val day = openDay(THE_DAY, stored, work)
        day.openAdd()
        day.onAmountChange("330")
        day.save()
        day.state.await { it.sheet?.saveFailed == true }
        day.show(yesterday)
        work.awaitIdle()

        day.couldNotChange()
        assertEquals(yesterday, day.state.value.day)
        assertNull(day.state.value.sheet)
    }

    @Test
    fun aDeleteThatIsRefusedAfterItsDayWasLeftSaysSoOnTheNextDay() {
        val drink = drink(250)
        val day = openDay(THE_DAY, repository, Dispatchers.Unconfined)
        day.openEdit(drink)
        database.refuseWritesTo(IntakeEntity.TABLE)
        day.delete()
        val refusal = day.couldNotChange()
        day.show(yesterday)

        assertEquals(refusal, day.state.await { it.loaded && it.day == yesterday }.snackbar)
        day.snackbarDismissed(refusal)
        assertNull(day.state.await { it.snackbar == null }.snackbar)
    }

    /**
     * Runs [test] with a screen and its database on one thread that the
     * test holds ([NewestFirstWork]), and with every write of a drink
     * refused, so that something else happens before the refusal comes.
     */
    private fun onABusyPhone(test: (WaterRepository, NewestFirstWork) -> Unit) {
        val work = NewestFirstWork()
        val busy = memoryDatabaseOn(work)
        try {
            busy.refuseWritesTo(IntakeEntity.TABLE)
            test(WaterRepository(busy, water.clock, TestIdSource()), work)
        } finally {
            models.end()
            busy.close()
            work.close()
        }
    }

    @Test
    fun whileTheDrinksCannotBeReadASaveKeepsTheSheetAndAnUndoSaysThatNothingChanged() {
        val today = today()
        today.addQuick(1)
        val added = today.state.await { it.snackbar != null && it.drinks.size == 1 }
        today.openAdd()
        today.onAmountChange("330")
        database.rename("${IntakeEntity.TABLE} RENAME TO intake_away")
        // A write to another table makes the screen read again.
        runBlocking { repository.setGoal(THE_DAY, 1_800) }
        today.state.await { it.failed }

        today.save()
        assertEquals("330", checkNotNull(today.state.await { it.sheet?.saveFailed == true }.sheet).amountText)
        today.undo(added.snackbar as DrinkSnackbar)
        today.couldNotChange()

        database.rename("intake_away RENAME TO ${IntakeEntity.TABLE}")
        today.save()

        assertEquals(listOf(250, 330), today.state.await { it.loaded && it.drinks.size == 2 }.drinks.map { it.amountMl }.sorted())
        assertNull(today.state.await { it.sheet == null }.sheet)
    }

    // Settings.

    @Test
    fun aSettingThatIsRefusedKeepsItsOldValueAndTheNextOneIsSaved() {
        val settings = settings()
        database.refuseWritesTo(SettingsEntity.TABLE)
        settings.setInterval(30)
        val first = checkNotNull(settings.state.await { it.notSaved != null }.notSaved)
        settings.setUnit(WaterUnit.US_FLUID_OUNCES)
        val second = checkNotNull(settings.state.await { it.notSaved != first }.notSaved)

        settings.notSavedDismissed(first)
        assertEquals("The newer snackbar stays", second, settings.state.value.notSaved)
        settings.notSavedDismissed(second)
        assertNull(settings.state.await { it.notSaved == null }.notSaved)
        assertEquals(WaterSettings(), settings.state.value.settings)
        assertEquals(WaterSettings(), storedSettings())

        database.acceptWritesTo(SettingsEntity.TABLE)
        settings.setInterval(30)

        assertNull(settings.state.await { it.settings.intervalMinutes == 30 }.notSaved)
    }

    @Test
    fun whileTheSettingsCannotBeReadAnOpenDialogChangesNothingAndSaysSo() {
        val settings = settings()
        settings.setInterval(90)
        settings.state.await { it.settings.intervalMinutes == 90 }
        database.rename("${SettingsEntity.TABLE} RENAME TO settings_away")
        // A write to another table makes the screen read again.
        runBlocking { repository.setGoal(THE_DAY, 1_800) }
        settings.state.await { it.failed }

        settings.setInterval(30)

        settings.state.await { it.notSaved != null }
        database.rename("settings_away RENAME TO ${SettingsEntity.TABLE}")
        assertEquals(90, settings.state.await { it.loaded && !it.failed }.settings.intervalMinutes)
        assertEquals(90, storedSettings().intervalMinutes)
    }

    @Test
    fun aGoalThatIsRefusedKeepsTheOldGoal() {
        val settings = settings()
        database.refuseWritesTo(GoalEntity.TABLE)

        assertTrue("The dialog closes", settings.setGoal("2500", settings.state.value.goalMl, WaterUnit.MILLILITRES))

        assertEquals(GoalRules.DEFAULT_GOAL_ML, settings.state.await { it.notSaved != null }.goalMl)
    }

    @Test
    fun remindersAskForNotificationsOnlyOnceTheSwitchIsStored() {
        val settings = settings()
        // The switch can show as on a moment before the question starts.
        val stored = MutableStateFlow(0)
        database.refuseWritesTo(SettingsEntity.TABLE)
        settings.setRemindersOn(true) { stored.value++ }

        settings.state.await { it.notSaved != null }
        assertEquals("Nothing to ask for: reminders are still off", 0, stored.value)
        assertFalse(storedSettings().remindersOn)

        database.acceptWritesTo(SettingsEntity.TABLE)
        settings.setRemindersOn(true) { stored.value++ }

        assertEquals(1, stored.await { it > 0 })
        assertTrue(storedSettings().remindersOn)
    }

    // A write that is stored.

    @Test
    fun aChangeThatIsStoredIsNotCalledRefusedWhenTheRemindersCannotReadAfterIt() {
        val drink = drink(250)
        runBlocking { repository.changeSettings { it.copy(remindersOn = true) } }
        // A reminder shows, so after each change the reminders read today's goal to see whether it still fits.
        water.clock.setTo(at(15, 0))
        water.reminders.onAlarm(Alarm(WaterReminders.ALARM, water.millisOf(at(15, 0))), water.app.notify.notifications)
        assertNotNull(water.reminder())
        val today = today()
        today.openEdit(drink)
        database.refuseReadsOf(GoalEntity.TABLE)
        today.delete()

        val said = today.state.await { it.snackbar != null }.snackbar
        assertEquals(DrinkSnackbar(DrinkSnackbar.Kind.DELETED, drink.id, 250), said)
        assertNotNull("The reminder stays until the next change", water.reminder())
    }
}
