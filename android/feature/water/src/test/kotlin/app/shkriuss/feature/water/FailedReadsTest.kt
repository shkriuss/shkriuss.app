package app.shkriuss.feature.water

import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.acceptReadsOfShown
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.whileRoomCannotStartToWatch
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.water.data.GoalEntity
import app.shkriuss.feature.water.data.IntakeEntity
import app.shkriuss.feature.water.data.SettingsEntity
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the screens do when the database cannot be read for a moment: each
 * says that it could not open the drinks, and shows its data again once
 * it can be read, with a write or without one. An open sheet and the
 * settings of an open dialog stay as they are. On a real database in
 * memory, whose column or table has another name while its reads must
 * fail.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class FailedReadsTest {
    private val water = RemindersSetup(clockAt(at(14, 5)))
    private val database = water.database
    private val time = water.time
    private val repository = WaterRepository(database, water.clock, TestIdSource())
    private val work = Dispatchers.Unconfined
    private val scope = CoroutineScope(work)
    private val date = WaterToday(time, scope) { awaitCancellation() }
    private val yesterday = THE_DAY.minusDays(1)

    private val models = StartedModels()

    @After
    fun close() {
        models.end()
        scope.cancel()
        database.close()
    }

    private fun today() = models.started(DayViewModel(repository, time, date, work = work))

    private fun openDay(day: LocalDate) = models.started(DayViewModel(repository, time, date, day, work))

    private fun history() = models.started(HistoryViewModel(repository, date, work))

    private fun settings() = models.started(SettingsViewModel(repository, date, work))

    private fun reminderLine() = models.started(RemindersViewModel(repository, water.reminders, date, work))

    private fun drink(amountMl: Int, day: LocalDate = THE_DAY): Drink = runBlocking { repository.addDrink(day, 9 * 60, amountMl) }

    private fun setGoal(amountMl: Int) = runBlocking { repository.setGoal(THE_DAY, amountMl) }

    private fun change(change: (WaterSettings) -> WaterSettings) = runBlocking { repository.changeSettings(change) }

    /** The reads of the shown rows of [table] fail, and one is asked for. */
    private fun readsFail(table: String) {
        database.refuseReadsOfShown(table)
        database.writeTo(table)
    }

    @Test
    fun todayShowsItsDrinksAgainAfterTheyCouldNotBeRead() {
        val morning = drink(250)
        val today = today()
        today.state.await { it.loaded }
        readsFail(IntakeEntity.TABLE)
        val failed = today.state.await { it.failed }
        assertFalse("No total and no quick amount shows while the drinks are not known", failed.loaded)
        today.addQuick(1)

        database.acceptReadsOfShown(IntakeEntity.TABLE)
        setGoal(1_800)

        val screen = today.state.await { it.loaded && it.goalMl == 1_800 }
        assertFalse(screen.failed)
        assertEquals("A tap while the error showed added nothing", listOf(morning), screen.drinks)
    }

    @Test
    fun anOpenDayShowsItsDrinksAgainAfterTheyCouldNotBeReadAndAnotherDayOpensMeanwhile() {
        val before = drink(500, yesterday)
        drink(250)
        val day = openDay(THE_DAY)
        day.state.await { it.loaded }
        readsFail(IntakeEntity.TABLE)
        day.state.await { it.failed }

        day.show(yesterday)
        assertEquals(yesterday, day.state.await { it.failed }.day)
        database.acceptReadsOfShown(IntakeEntity.TABLE)
        setGoal(1_800)

        assertEquals(listOf(before), day.state.await { it.loaded }.drinks)
    }

    @Test
    fun historyShowsItsDaysAgainAfterTheyCouldNotBeReadAndTheOpenDayStaysOpen() {
        drink(500, yesterday)
        val history = history()
        history.state.await { it.days.size == 2 }
        history.open(yesterday)
        readsFail(IntakeEntity.TABLE)
        val failed = history.state.await { it.failed }
        assertEquals(yesterday, failed.openDay)
        assertFalse("It must not say that there is no history yet", failed.isEmpty)

        database.acceptReadsOfShown(IntakeEntity.TABLE)
        setGoal(1_800)

        assertEquals(listOf(0, 500), history.state.await { it.loaded }.days.map { it.totalMl })
        assertEquals(yesterday, history.state.value.openDay)
    }

    @Test
    fun settingsShowThemselvesAgainAfterTheyCouldNotBeRead() {
        change { it.copy(unit = WaterUnit.US_FLUID_OUNCES) }
        setGoal(1_800)
        val settings = settings()
        settings.state.await { it.goalMl == 1_800 }
        readsFail(GoalEntity.TABLE)
        settings.state.await { it.failed }

        database.acceptReadsOfShown(GoalEntity.TABLE)
        drink(250)

        assertEquals(SettingsScreen(loaded = true, settings = WaterSettings(unit = WaterUnit.US_FLUID_OUNCES), goalMl = 1_800), settings.state.await { !it.failed })
    }

    /** While a screen shows the error, it offers hardly a way to write, so none of them may need a write. */
    @Test
    fun whatCouldNotBeReadShowsItselfAgainWithoutAWrite() {
        change { it.copy(remindersOn = true) }
        val morning = drink(250)
        val today = today()
        val day = openDay(THE_DAY)
        val history = history()
        val settings = settings()
        val line = reminderLine()
        today.state.await { it.loaded }
        day.state.await { it.loaded }
        history.state.await { it.loaded }
        settings.state.await { it.loaded }
        val shown = line.state.await { it.line != null }.line
        readsFail(SettingsEntity.TABLE)
        today.state.await { it.failed }
        day.state.await { it.failed }
        history.state.await { it.failed }
        settings.state.await { it.failed }
        line.state.await { it.line == null }

        database.acceptReadsOfShown(SettingsEntity.TABLE)

        assertEquals(listOf(morning), today.state.await { it.loaded }.drinks)
        assertEquals(listOf(morning), day.state.await { it.loaded }.drinks)
        assertEquals(250, history.state.await { it.loaded }.days.single().totalMl)
        assertTrue(settings.state.await { !it.failed }.settings.remindersOn)
        assertEquals(shown, line.state.await { it.line != null }.line)
    }

    @Test
    fun anOpenSheetGoesOnInItsUnitAndUndoStillCountsWhileTheDatabaseCannotBeRead() {
        change { it.copy(unit = WaterUnit.US_FLUID_OUNCES) }
        val today = today()
        today.state.await { it.loaded }
        today.addQuick(0)
        val added = today.state.await { it.snackbar != null && it.drinks.size == 1 }
        today.openAdd()
        today.onAmountChange("12")
        today.state.await { it.sheet?.amountText == "12" }
        readsFail(GoalEntity.TABLE.also { setGoal(1_800) })

        val failed = today.state.await { it.failed }
        assertEquals(added.snackbar, failed.snackbar)
        assertEquals("12", failed.sheet?.amountText)
        assertEquals("12 is fluid ounces, not millilitres", WaterUnit.US_FLUID_OUNCES, failed.unit)
        today.save()
        today.state.await { it.sheet == null }
        today.undo(added.snackbar as DrinkSnackbar)

        database.acceptReadsOfShown(GoalEntity.TABLE)

        assertEquals(355, today.state.await { it.loaded && it.drinks.size == 1 }.drinks.single().amountMl)
    }

    /** A dialog of Settings that is open keeps the settings it reads its fields with. */
    @Test
    fun theSettingsReadLastStayWhileTheDatabaseCannotBeRead() {
        change { it.copy(unit = WaterUnit.US_FLUID_OUNCES) }
        setGoal(1_800)
        val settings = settings()
        val before = settings.state.await { it.goalMl == 1_800 }
        readsFail(SettingsEntity.TABLE)

        assertEquals(before.copy(failed = true), settings.state.await { it.failed })
        assertTrue(settings.setGoal("68", before.goalMl, WaterUnit.US_FLUID_OUNCES))

        database.acceptReadsOfShown(SettingsEntity.TABLE)

        assertEquals("68 fluid ounces", 2_011, settings.state.await { !it.failed && it.goalMl != 1_800 }.goalMl)
    }

    /** A read of the line that fails alone, right after those of the screen worked, is tried again too. */
    @Test
    fun theReminderLineComesBackByItself() {
        change { it.copy(remindersOn = true) }
        drink(250)
        val line = reminderLine()
        val shown = line.state.await { it.line != null }.line
        // No write follows, so only the line reads.
        database.refuseReadsOfShown(IntakeEntity.TABLE)
        line.refresh()
        line.state.await { it.line == null }

        database.acceptReadsOfShown(IntakeEntity.TABLE)

        assertEquals(shown, line.state.await { it.line != null }.line)
    }

    /**
     * Room cannot watch a table that it cannot find, so no read starts.
     * Nothing is written when the database can be read again, so the
     * screens find it by themselves, and then follow each write.
     */
    @Test
    fun screensThatStartWhileTheDatabaseCannotBeReadShowTheirDataOnceItCanAndFollowItsWrites() {
        drink(250)
        database.rename("goal RENAME TO goal_away")
        val today = today()
        val history = history()
        val settings = settings()
        val line = reminderLine()
        today.state.await { it.failed }
        history.state.await { it.failed }
        assertFalse("Nothing was read yet", settings.state.await { it.failed }.loaded)
        assertNull(line.state.value.line)

        database.rename("goal_away RENAME TO goal")

        assertEquals(250, today.state.await { it.loaded }.totalMl)
        assertEquals(250, history.state.await { it.loaded }.days.single().totalMl)
        settings.state.await { it.loaded && !it.failed }

        drink(500)
        setGoal(1_800)
        change { it.copy(remindersOn = true) }

        assertEquals(1_800, today.state.await { it.totalMl == 750 && it.goalMl == 1_800 }.goalMl)
        history.state.await { it.days.single().totalMl == 750 && it.days.single().goalMl == 1_800 }
        settings.state.await { it.goalMl == 1_800 && it.settings.remindersOn }
        line.state.await { it.line != null }
    }

    /**
     * Room never begins again to watch a table that it once could not.
     * Only the first read runs into that failure. The others would show
     * drinks once and follow no write: one that starts with it, and one of
     * a later screen.
     */
    @Test
    fun onceRoomCannotWatchEveryScreenKeepsTheErrorAlsoOneThatOpensLater() {
        drink(250)
        val (today, history) = database.whileRoomCannotStartToWatch {
            Pair(today(), history()).also { (today, history) ->
                today.state.await { it.failed }
                history.state.await { it.failed }
            }
        }
        val settings = settings()
        val day = openDay(THE_DAY)

        drink(500)

        settings.state.await { it.failed }
        day.state.await { it.failed }
        stays(LONGER_THAN_A_NEW_START) {
            today.state.value.failed && history.state.value.failed && settings.state.value.failed && day.state.value.failed
        }
    }

    private companion object {
        /** While the tables cannot be read, the reads start again after two seconds. */
        const val LONGER_THAN_A_NEW_START = 3_000L
    }
}
