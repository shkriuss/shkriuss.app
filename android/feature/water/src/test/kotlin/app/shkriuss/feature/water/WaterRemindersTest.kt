package app.shkriuss.feature.water

import android.content.Intent
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.notify.Alarm
import app.shkriuss.core.notify.ButtonPress
import app.shkriuss.core.notify.ChannelImportance
import app.shkriuss.core.notify.NotifyState
import app.shkriuss.core.notify.OnScreen
import app.shkriuss.core.testing.TestIdSource
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.Config

/**
 * Water's reminders (docs/apps/water/spec.md, "Reminders"): the alarm
 * Water names, the reminder its handler shows, the buttons Drank and
 * Later, and when a reminder is removed. On a real database in memory and
 * Robolectric's Android, with reminders every hour from 08:00 until 22:00
 * on Friday, 13 November 2026, in UTC.
 *
 * The handler and the buttons are called as `core/notify` calls them.
 * The way in through Android's alarms and the buttons' pending intents is
 * in the app's `WaterRemindersTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class WaterRemindersTest {
    private val clock = clockAt(at(8, 0))
    private val water = RemindersSetup(clock)
    private val repository get() = water.repository
    private val reminders get() = water.reminders

    @After
    fun closeTheDatabase() = water.database.close()

    private fun remindersOn(change: (WaterSettings) -> WaterSettings = { it }) =
        runBlocking { repository.changeSettings { change(it.copy(remindersOn = true)) } }

    private fun drink(hour: Int, minute: Int, amountMl: Int, on: java.time.LocalDate = THE_DAY) =
        runBlocking { repository.addDrink(on, hour * 60 + minute, amountMl) }

    private fun named(): List<Alarm> = reminders.alarms()

    /** A drink one hour before [hour]:00, so that Water sets its alarm for [hour]:00. */
    private fun dueAt(hour: Int) {
        clock.setTo(at(hour - 1, 0))
        drink(hour - 1, 0, 100)
        assertEquals(listOf(alarm(at(hour, 0))), named())
    }

    private fun alarm(time: LocalDateTime) = Alarm(WaterReminders.ALARM, water.millisOf(time))

    /**
     * The alarm of [time] reaches the handler at [arrives], as `core/notify`
     * hands it over, and the sync after it runs.
     */
    private fun alarmComes(time: LocalDateTime, arrives: LocalDateTime = time) {
        clock.setTo(arrives)
        reminders.onAlarm(alarm(time), water.app.notify.notifications)
        water.app.notify.sync()
    }

    /** A press of [action] on the reminder shown for [time], with the value its button carries, at [pressedAt]. */
    private fun press(action: String, time: LocalDateTime, pressedAt: LocalDateTime, value: Long = 0) {
        clock.setTo(pressedAt)
        reminders.onButton(ButtonPress(WaterReminders.KEY, action, water.millisOf(time), value), water.app.notify.notifications)
    }

    private fun drinksToday(): List<Drink> = runBlocking { repository.drinksOf(THE_DAY).first().getOrThrow() }

    /** Turns reminders off in the database, with no word to [reminders]. */
    private fun turnRemindersOffPastWater() = runBlocking {
        WaterRepository(water.database, clock, TestIdSource()).changeSettings { it.copy(remindersOn = false) }
    }

    // The alarm Water names.

    @Test
    fun withRemindersOffWaterNamesNoAlarm() {
        assertEquals(emptyList<Alarm>(), named())
        assertEquals(emptyList<Long>(), water.waiting())
    }

    @Test
    fun turningRemindersOnSetsTheAlarmForTheNextReminder() {
        remindersOn()

        assertEquals(listOf(alarm(at(9, 0))), named())
        assertEquals(listOf(water.millisOf(at(9, 0))), water.waiting())
    }

    @Test
    fun aDrinkMovesTheAlarm() {
        remindersOn()
        clock.setTo(at(8, 30))

        drink(8, 30, 300)

        assertEquals(listOf(water.millisOf(at(9, 30))), water.waiting())
    }

    @Test
    fun turningRemindersOffRemovesTheAlarm() {
        remindersOn()

        runBlocking { repository.changeSettings { it.copy(remindersOn = false) } }

        assertEquals(emptyList<Long>(), water.waiting())
    }

    // The reminder.

    @Test
    fun atItsTimeTheReminderShowsTodaysNumbersAndTheTwoButtons() {
        remindersOn()
        clock.setTo(at(8, 30))
        drink(8, 30, 300)

        alarmComes(at(9, 30))

        val shown = checkNotNull(water.reminder())
        assertEquals("Time for some water", shown.title)
        assertEquals("300 of 2,000 ml today", shown.text)
        assertEquals(listOf("Drank 150 ml", "Later"), shown.buttons)
        assertEquals("drink-reminders", shown.channelId)
        assertEquals(water.millisOf(at(9, 30)), shown.atMillis)
        assertTrue("every button asks for the unlock", shown.buttonsNeedUnlock)
        assertEquals("the tap opens Today", water.open.component, shown.tap?.component)
        // Android removes it at midnight, so yesterday's numbers never show as today's.
        assertEquals(water.millisOf(THE_DAY.plusDays(1).atStartOfDay()) - clock.nowMillis, shown.timeoutAfterMillis)
        // The next one comes one interval after it.
        assertEquals(listOf(water.millisOf(at(10, 30))), water.waiting())
    }

    @Test
    fun inFluidOuncesTheReminderShowsFluidOunces() {
        remindersOn { SettingsRules.withUnit(it, WaterUnit.US_FLUID_OUNCES) }
        clock.setTo(at(8, 30))
        drink(8, 30, 296)

        alarmComes(at(9, 30))

        val shown = checkNotNull(water.reminder())
        assertEquals("10 of 68 fl oz today", shown.text)
        assertEquals(listOf("Drank 5 fl oz", "Later"), shown.buttons)
    }

    @Test
    fun theChannelIsDrinkRemindersWithSound() {
        val channel = checkNotNull(water.device.channel("drink-reminders"))

        assertEquals("Drink reminders", channel.name)
        assertEquals("Reminds you to drink during the hours you choose.", channel.description)
        assertEquals(ChannelImportance.Normal, channel.importance)
    }

    @Test
    fun whileTheAppLockHidesTheTextTheReminderHasNoButtons() {
        remindersOn()
        water.hidesText = true

        alarmComes(at(9, 0))

        val shown = checkNotNull(water.reminder())
        assertEquals("Drink reminders", shown.title)
        assertEquals(emptyList<String>(), shown.buttons)
    }

    @Test
    fun anAlarmThatTheRuleNoLongerGivesShowsNothing() {
        remindersOn()
        // A drink logged in the very minute the alarm is due, before the alarm reaches the handler.
        clock.setTo(at(9, 0))
        drink(9, 0, 250)

        alarmComes(at(9, 0), arrives = at(9, 0, 1))

        assertNull(water.reminder())
        assertEquals(listOf(water.millisOf(at(10, 0))), water.waiting())
    }

    @Test
    fun withTheGoalMetOrRemindersOffOrOutsideTheHoursTheHandlerShowsNothing() {
        remindersOn()
        drink(7, 0, 2_000)
        alarmComes(at(9, 0))
        assertNull("goal met", water.reminder())

        runBlocking { repository.setGoal(THE_DAY, 5_000) }
        runBlocking { repository.changeSettings { it.copy(remindersOn = false) } }
        alarmComes(at(10, 0))
        assertNull("reminders off", water.reminder())

        remindersOn { it.copy(untilMinute = 10 * 60) }
        alarmComes(at(10, 30))
        assertNull("after Until", water.reminder())
    }

    @Test
    fun anAlarmThatComesMoreThanAMinuteLateIsSkipped() {
        remindersOn()

        alarmComes(at(9, 0), arrives = at(9, 1))

        assertNull(water.reminder())
        assertEquals(listOf(water.millisOf(at(10, 0))), water.waiting())
    }

    @Test
    fun anAlarmThatComesWithinTheMinuteShows() {
        remindersOn()

        alarmComes(at(9, 0), arrives = at(9, 0, 59))

        checkNotNull(water.reminder())
    }

    @Test
    fun doingItTwiceGivesTheSameResult() {
        remindersOn()
        alarmComes(at(9, 0))
        val first = checkNotNull(water.reminder())

        alarmComes(at(9, 0), arrives = at(9, 0, 5))

        assertEquals(1, water.device.shownCount())
        assertEquals(first.atMillis, checkNotNull(water.reminder()).atMillis)
        assertEquals(water.millisOf(at(9, 0)), water.reminders.entries.value.lastShown)
    }

    @Test
    fun anAlarmThatReachesTheHandlerBeforeItsTimeShowsNothingAndComesAtItsTime() {
        remindersOn()

        // The clock was set back to 08:55 after core/notify found 09:00 due.
        alarmComes(at(9, 0), arrives = at(8, 55))

        assertNull(water.reminder())
        assertNull("nothing is written", reminders.entries.value.lastAlarm)
        assertEquals(listOf(water.millisOf(at(9, 0))), water.waiting())
        alarmComes(at(9, 0))
        assertEquals(water.millisOf(at(9, 0)), checkNotNull(water.reminder()).atMillis)
    }

    @Test
    fun whenReadingFailsAnOlderPressNoLongerCounts() {
        remindersOn()
        alarmComes(at(9, 0))
        val later = water.device.keepButton(WaterReminders.KEY, 1)
        val nine = checkNotNull(water.reminder())
        // The 10:00 reminder cannot read the settings. core/notify then puts its notice in the reminder's place.
        water.database.close()
        clock.setTo(at(10, 0))
        assertThrows(Exception::class.java) { reminders.onAlarm(alarm(at(10, 0)), water.app.notify.notifications) }
        assertEquals(water.millisOf(at(10, 0)), reminders.entries.value.showing)

        // The press of Later on the 09:00 reminder arrives now.
        later()

        assertEquals("the press is not current, so it removes nothing", nine, water.reminder())
        assertEquals(water.millisOf(at(10, 0)), reminders.entries.value.showing)
        assertNull(reminders.entries.value.snooze)
    }

    @Test
    fun aReminderOfAnEarlierDayGoesWhenTheClockMovesPastMidnight() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))
        checkNotNull(water.reminder())

        clock.setTo(THE_DAY.plusDays(1).atTime(0, 5))
        water.device.send("android.intent.action.TIME_SET")

        assertNull("yesterday's total no longer shows", water.reminder())
        assertNull(reminders.entries.value.showing)
    }

    @Test
    fun afterANewTimeZoneAReminderOfTodayEndsAtTheNewMidnightWithNoNewSound() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))
        val shownAt = water.millisOf(at(21, 0))
        clock.setTo(at(21, 5))

        // A trip west: it is 19:05 there, the same day, and midnight comes two hours later.
        val west = ZoneOffset.ofHours(-2)
        water.zone = west
        water.device.send("android.intent.action.TIMEZONE_CHANGED")

        val shown = checkNotNull(water.reminder())
        assertEquals(shownAt, shown.atMillis)
        val newMidnight = THE_DAY.plusDays(1).atStartOfDay(west).toInstant().toEpochMilli()
        assertEquals(newMidnight - clock.nowMillis, shown.timeoutAfterMillis)
        assertTrue("shown again with no new sound", shown.alertsOnlyOnce)
    }

    @Test
    fun aReminderShownAgainAfterAChangeOfTheTimeKeepsItsDrankAmount() {
        remindersOn()
        alarmComes(at(9, 0))
        assertEquals("Drank 150 ml", checkNotNull(water.reminder()).buttons.first())
        runBlocking { repository.changeSettings { it.copy(cup1Ml = 400) } }
        clock.setTo(at(9, 5))

        water.zone = ZoneOffset.ofHours(-2)
        water.device.send("android.intent.action.TIMEZONE_CHANGED")

        val shown = checkNotNull(water.reminder())
        assertTrue("shown again", shown.alertsOnlyOnce)
        assertEquals("the amount of the moment it was first shown", "Drank 150 ml", shown.buttons.first())
        water.device.press(WaterReminders.KEY, 0)
        assertEquals(listOf(150), drinksToday().map { it.amountMl })
    }

    @Test
    fun aReminderWhoseAmountCannotBeReadBackIsNotShownAgainWithAnother() {
        remindersOn()
        alarmComes(at(9, 0))
        val nine = checkNotNull(water.reminder())
        runBlocking { repository.changeSettings { it.copy(cup1Ml = 400) } }
        clock.setTo(at(9, 5))

        // What the review sees after an update: a reminder that an older Water posted, with no amount kept.
        val olderForm = OnScreen(WaterReminders.KEY, water.millisOf(at(9, 0)), water.millisOf(THE_DAY.plusDays(1).atStartOfDay()))
        reminders.review(listOf(olderForm), water.app.notify.notifications, timeChanged = true)

        assertEquals("it keeps Drank 150 ml", nine, water.reminder())
    }

    @Test
    fun aHiddenReminderStaysHiddenAfterTheAppLockIsOffAndTheTimeChanges() {
        remindersOn()
        alarmComes(at(9, 0))
        water.hidesText = true
        water.app.notify.hideShownText()
        val hidden = checkNotNull(water.reminder())
        assertEquals("Drink reminders", hidden.title)

        // The app lock is turned off, then the time zone changes.
        water.hidesText = false
        clock.setTo(at(9, 5))
        water.zone = ZoneOffset.ofHours(-2)
        water.device.send("android.intent.action.TIMEZONE_CHANGED")

        assertEquals("it keeps the hidden form, with no total and no buttons", hidden, water.reminder())
    }

    @Test
    fun afterTheClockMovesWithinTheDayTheReminderStillEndsAtMidnight() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))
        clock.setTo(at(21, 5))

        // The clock is set forward within the day. Android counts the end from the post, in real time.
        clock.setTo(at(22, 30))
        water.device.send(Intent.ACTION_TIME_CHANGED)

        val shown = checkNotNull(water.reminder())
        assertEquals(water.millisOf(THE_DAY.plusDays(1).atStartOfDay()) - clock.nowMillis, shown.timeoutAfterMillis)
        assertTrue("shown again with no new sound", shown.alertsOnlyOnce)
    }

    @Test
    fun theNoticeOfAFailedReminderStaysAfterMidnightUntilTheNextReminder() {
        remindersOn()
        dueAt(21)
        clock.setTo(at(21, 0))
        water.nextZoneReadFails = true
        water.device.fireTheAlarm()
        val notice = checkNotNull(water.reminder())
        assertEquals("the notice has no buttons", emptyList<String>(), notice.buttons)
        assertEquals(water.millisOf(at(21, 0)), reminders.entries.value.showing)

        clock.setTo(THE_DAY.plusDays(1).atTime(0, 5))
        water.device.send(Intent.ACTION_TIME_CHANGED)
        water.startTheApp()

        assertEquals("the notice stays", notice, water.reminder())
    }

    @Test
    fun atAStartAReminderThatIsNoLongerTheOneShowingGoes() {
        remindersOn()
        alarmComes(at(9, 0))
        checkNotNull(water.reminder())
        // The 10:00 handler stored its reminder as the one showing, and Water stopped before it showed it.
        val ten = water.millisOf(at(10, 0))
        ReminderBook.of(water.app).update { it.copy(lastAlarm = ten, lastShown = ten, showing = ten, snooze = null) }
        clock.setTo(at(10, 0, 30))

        water.startTheApp()

        assertNull("the 09:00 reminder, with its old total, goes", water.reminder())
        assertEquals(ten, reminders.entries.value.showing)
    }

    @Test
    fun atAStartAReminderOfAnEarlierDayGoes() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))
        checkNotNull(water.reminder())

        clock.setTo(THE_DAY.plusDays(1).atTime(7, 30))
        water.startTheApp()

        assertNull("yesterday's total no longer shows", water.reminder())
        assertNull(reminders.entries.value.showing)
    }

    @Test
    fun atAStartAReminderThatNoReminderShowingNamesGoes() {
        remindersOn()
        alarmComes(at(9, 0))
        checkNotNull(water.reminder())
        // A press took the reminder and Water stopped before it removed it.
        ReminderBook.of(water.app).update { it.copy(showing = null) }

        water.startTheApp()

        assertNull(water.reminder())
    }

    /** As after **Start empty**: the drinks and the settings are new, and the reminder and what Water keeps of it are not. */
    @Test
    fun atAStartAReminderGoesWhenRemindersAreOffByThen() {
        remindersOn()
        alarmComes(at(9, 0))
        checkNotNull(water.reminder())
        turnRemindersOffPastWater()

        water.startTheApp()

        assertNull(water.reminder())
        press(WaterReminders.DRANK, at(9, 0), pressedAt = at(9, 5), value = 150)
        assertEquals("a press that was on its way logs nothing", emptyList<Drink>(), drinksToday())
    }

    /** As before the choice of **Start empty** or **Try again**: the file may be fine again, and then its reminder still counts. */
    @Test
    fun atAStartTheReminderStaysWhileTheSettingsCannotBeRead() {
        remindersOn()
        alarmComes(at(9, 0))
        val nine = checkNotNull(water.reminder())
        water.database.close()

        water.startTheApp()

        assertEquals(nine, water.reminder())
        assertEquals(water.millisOf(at(9, 0)), reminders.entries.value.showing)
    }

    @Test
    fun atAStartTheReminderShowingStaysAsItIs() {
        remindersOn()
        alarmComes(at(9, 0))
        val nine = checkNotNull(water.reminder())
        assertFalse("a reminder comes with its sound", nine.alertsOnlyOnce)

        clock.setTo(at(9, 10))
        water.startTheApp()

        assertEquals("not removed and not posted again", nine, water.reminder())
        assertEquals(water.millisOf(at(9, 0)), reminders.entries.value.showing)
    }

    @Test
    fun inTheHourThatComesTwiceTheAlarmIsSetForATimeStillToCome() {
        // Berlin, Sunday 31 October 2027: at 03:00 summer time the clocks go back to 02:00.
        water.zone = ZoneId.of("Europe/Berlin")
        val turnedOn = LocalDate.of(2027, 10, 31).atTime(2, 5).atZone(water.zone).withLaterOffsetAtOverlap()
        clock.nowMillis = turnedOn.toInstant().toEpochMilli()

        remindersOn { it.copy(intervalMinutes = 30, fromMinute = 2 * 60, untilMinute = 5 * 60) }

        assertEquals("the second 02:30, 25 real minutes later", listOf(turnedOn.plusMinutes(25).toInstant().toEpochMilli()), water.waiting())
    }

    @Test
    fun aReminderNotAnsweredIsReplacedByTheNextOne() {
        remindersOn()
        alarmComes(at(9, 0))

        alarmComes(at(10, 0))

        assertEquals(1, water.device.shownCount())
        assertEquals(water.millisOf(at(10, 0)), checkNotNull(water.reminder()).atMillis)
    }

    @Test
    fun alarmsFireAlsoWhileNotificationsAreNotAllowedAndTheCountMovesOn() {
        water.device.allowNotifications(false)
        remindersOn()
        assertEquals(NotifyState.NotAsked, reminders.state())

        alarmComes(at(9, 0))

        assertEquals(water.millisOf(at(9, 0)), reminders.entries.value.lastShown)
        assertEquals(listOf(water.millisOf(at(10, 0))), water.waiting())
    }

    // The grace of one minute (the owner's decision).

    @Test
    fun whenTheAppStartsInTheMinuteOfTheAlarmTheAlarmStays() {
        remindersOn()
        assertEquals(listOf(alarm(at(9, 0))), named())

        // Android starts Water's process for the alarm. The start runs a sync before the alarm comes.
        clock.setTo(at(9, 0, 1))
        water.startTheApp()

        assertEquals(listOf(water.millisOf(at(9, 0))), water.waiting())
        alarmComes(at(9, 0), arrives = at(9, 0, 2))
        checkNotNull(water.reminder())
    }

    @Test
    fun aChangeInTheMinuteOfTheAlarmLeavesTheAlarm() {
        remindersOn()
        clock.setTo(at(9, 0, 2))

        // A change that does not answer the reminder: "Every" stays, the quick amounts change.
        runBlocking { repository.changeSettings { it.copy(cup2Ml = 300) } }

        assertEquals(listOf(alarm(at(9, 0))), named())
        alarmComes(at(9, 0), arrives = at(9, 0, 3))
        checkNotNull(water.reminder())
    }

    @Test
    fun afterAHandlerThatFailedTheAlarmIsNotNamedAgain() {
        remindersOn()
        water.database.close()

        clock.setTo(at(9, 0))
        assertThrows(Exception::class.java) {
            reminders.onAlarm(alarm(at(9, 0)), water.app.notify.notifications)
        }

        // Written before anything could fail: the next sync names the reminder after it.
        assertEquals(water.millisOf(at(9, 0)), reminders.entries.value.lastAlarm)
        assertNull(reminders.entries.value.pending)
    }

    @Test
    fun afterTheClockIsSetBackPastTheLastAlarmTheNextReminderStillShows() {
        remindersOn()
        alarmComes(at(9, 0))
        assertEquals(water.millisOf(at(9, 0)), reminders.entries.value.lastAlarm)

        // The phone's date goes back one day. Android tells the app, and core/notify registers the alarms again.
        val dayBefore = THE_DAY.minusDays(1)
        clock.setTo(dayBefore.atTime(8, 30))
        water.device.send(Intent.ACTION_TIME_CHANGED)
        assertEquals(listOf(water.millisOf(dayBefore.atTime(9, 0))), water.waiting())
        assertNull("the last alarm lies later than now: it is forgotten", reminders.entries.value.lastAlarm)
        assertEquals("so the alarm Water set is pending", water.millisOf(dayBefore.atTime(9, 0)), reminders.entries.value.pending)

        alarmComes(dayBefore.atTime(9, 0))

        assertEquals(water.millisOf(dayBefore.atTime(9, 0)), checkNotNull(water.reminder()).atMillis)
    }

    // Drank.

    @Test
    fun drankLogsTheAmountOnTheButtonNowAndRemovesTheReminder() {
        remindersOn()
        alarmComes(at(9, 0))

        press(WaterReminders.DRANK, at(9, 0), pressedAt = at(9, 3), value = 150)

        assertEquals(listOf(Drink(drinksToday().single().id, THE_DAY, 9 * 60 + 3, 150)), drinksToday())
        assertNull(water.reminder())
        assertEquals(listOf(water.millisOf(at(10, 3))), water.waiting())
    }

    @Test
    fun drankLogsWhatItsLabelSaysAlsoAfterTheQuickAmountsChanged() {
        remindersOn()
        alarmComes(at(9, 0))
        assertEquals("Drank 150 ml", checkNotNull(water.reminder()).buttons.first())
        runBlocking { repository.changeSettings { it.copy(cup1Ml = 400) } }

        press(WaterReminders.DRANK, at(9, 0), pressedAt = at(9, 3), value = 150)

        assertEquals(listOf(150), drinksToday().map { it.amountMl })
    }

    @Test
    fun theNextReminderShowsTheNewFirstAmount() {
        remindersOn()
        runBlocking { repository.changeSettings { it.copy(cup1Ml = 400) } }

        alarmComes(at(9, 0))

        assertEquals("Drank 400 ml", checkNotNull(water.reminder()).buttons.first())
    }

    @Test
    fun drankThatMeetsTheGoalEndsTheRemindersOfToday() {
        remindersOn()
        drink(8, 30, 1_900)
        alarmComes(at(9, 30))

        press(WaterReminders.DRANK, at(9, 30), pressedAt = at(9, 31), value = 150)

        assertNull(water.reminder())
        assertEquals(listOf(water.millisOf(THE_DAY.plusDays(1).atTime(9, 0))), water.waiting())
    }

    @Test
    fun aButtonWorksOnce() {
        remindersOn()
        alarmComes(at(9, 0))

        press(WaterReminders.DRANK, at(9, 0), pressedAt = at(9, 3), value = 150)
        press(WaterReminders.DRANK, at(9, 0), pressedAt = at(9, 3), value = 150)

        assertEquals(1, drinksToday().size)
    }

    @Test
    fun aDrankThatCannotBeSavedLeavesTheReminderAndTheNextPressSavesTheDrink() {
        remindersOn()
        alarmComes(at(9, 0))
        water.savingFails = true
        clock.setTo(at(9, 3))

        // Through the button's pending intent and core/notify, which holds the failure back.
        water.device.press(WaterReminders.KEY, 0)

        assertEquals(emptyList<Drink>(), drinksToday())
        assertEquals("the reminder stays, with its buttons", listOf("Drank 150 ml", "Later"), checkNotNull(water.reminder()).buttons)
        assertEquals(water.millisOf(at(9, 0)), reminders.entries.value.showing)

        water.savingFails = false
        water.device.press(WaterReminders.KEY, 0)

        assertEquals(listOf(150), drinksToday().map { it.amountMl })
        assertNull(water.reminder())
    }

    @Test
    fun aSecondPressOfTheSameDrankButtonDoesNothing() {
        remindersOn()
        alarmComes(at(9, 0))
        val drank = water.device.keepButton(WaterReminders.KEY, 0)
        clock.setTo(at(9, 3))

        drank()
        drank()

        assertEquals(1, drinksToday().size)
        assertNull(water.reminder())
    }

    @Test
    fun aPressOnAnOlderReminderDoesNothingAndLeavesTheNewerOne() {
        remindersOn()
        alarmComes(at(9, 0))
        alarmComes(at(10, 0))

        press(WaterReminders.DRANK, at(9, 0), pressedAt = at(10, 1), value = 150)

        assertEquals(emptyList<Drink>(), drinksToday())
        assertEquals(water.millisOf(at(10, 0)), checkNotNull(water.reminder()).atMillis)
    }

    @Test
    fun aPressWhenNoReminderIsShowingOnlyRemovesIt() {
        remindersOn()
        alarmComes(at(9, 0))
        // A drink logged in the app answered it.
        clock.setTo(at(9, 2))
        drink(9, 2, 250)

        press(WaterReminders.LATER, at(9, 0), pressedAt = at(9, 3))

        assertNull(water.reminder())
        assertNull(reminders.entries.value.snooze)
    }

    @Test
    fun aDrankThatComesAfterMidnightLogsNothingAndTakesTheReminder() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))
        checkNotNull(water.reminder())

        // Android removed the reminder at midnight. A watch hands the press over later.
        press(WaterReminders.DRANK, at(21, 0), pressedAt = THE_DAY.plusDays(1).atTime(0, 10), value = 150)

        assertEquals(emptyList<Drink>(), runBlocking { repository.drinksOf(THE_DAY.plusDays(1)).first().getOrThrow() })
        assertNull(reminders.entries.value.showing)
        assertNull(water.reminder())
    }

    @Test
    fun aLaterThatComesAfterMidnightSetsNoSnooze() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))

        press(WaterReminders.LATER, at(21, 0), pressedAt = THE_DAY.plusDays(1).atTime(0, 10))

        assertNull(reminders.entries.value.snooze)
        assertNull(reminders.entries.value.showing)
    }

    @Test
    fun withTheClockBefore1970DrankSavesTheDrinkOnTheFirstOfJanuary1970() {
        // The clock was reset to its start, 00:00 on 1 January 1970 in UTC: 19:00 on 31 December 1969 five hours west.
        water.zone = ZoneOffset.ofHours(-5)
        clock.nowMillis = 0
        remindersOn()
        val due = named().single()
        assertEquals("20:00 on the clock", water.millisOf(LocalDateTime.of(1969, 12, 31, 20, 0)), due.atMillis)
        clock.nowMillis = due.atMillis
        reminders.onAlarm(due, water.app.notify.notifications)
        water.app.notify.sync()
        checkNotNull(water.reminder())

        clock.nowMillis = due.atMillis + 3 * 60_000
        reminders.onButton(ButtonPress(WaterReminders.KEY, WaterReminders.DRANK, due.atMillis, 150), water.app.notify.notifications)

        val drinks = runBlocking { repository.drinksOf(LocalDate.of(1970, 1, 1)).first().getOrThrow() }
        assertEquals(listOf(20 * 60 + 3 to 150), drinks.map { it.minuteOfDay to it.amountMl })
        assertNull(water.reminder())
        assertEquals("one hour after the drink", listOf(water.millisOf(LocalDateTime.of(1969, 12, 31, 21, 3))), water.waiting())
    }

    @Test
    fun withTheClockBefore1970AReminderStaysAfterAChangeOfASettingAndOfTheTime() {
        // The clock was reset to its start, 00:00 on 1 January 1970 in UTC: 19:00 on 31 December 1969 five hours west.
        water.zone = ZoneOffset.ofHours(-5)
        clock.nowMillis = 0
        remindersOn()
        val due = named().single()
        clock.nowMillis = due.atMillis
        reminders.onAlarm(due, water.app.notify.notifications)
        water.app.notify.sync()
        // It stays until 1 January 1970 ends: 28 hours, to 00:00 on 2 January on the clock.
        assertEquals(28 * 3_600_000L, checkNotNull(water.reminder()).timeoutAfterMillis)
        clock.nowMillis = due.atMillis + 5 * 60_000

        runBlocking { repository.changeSettings { it.copy(cup1Ml = 400) } }
        assertEquals("of the same day Water keeps", due.atMillis, checkNotNull(water.reminder()).atMillis)

        water.device.send("android.intent.action.TIME_SET")
        val shown = checkNotNull(water.reminder())
        assertEquals(due.atMillis, shown.atMillis)
        assertTrue("shown again with no new sound", shown.alertsOnlyOnce)
    }

    @Test
    fun withTheClockBefore1970TheReminderAfterADrinkShowsWithTheTotalOfTheFirstOfJanuary1970() {
        // 19:10 on 31 December 1969 five hours west: ten minutes after the clock's start in UTC.
        water.zone = ZoneOffset.ofHours(-5)
        clock.nowMillis = 10 * 60_000L
        remindersOn()
        drink(19, 10, 300, on = LocalDate.of(1970, 1, 1))
        val due = named().single()
        assertEquals("one hour after the drink", water.millisOf(LocalDateTime.of(1969, 12, 31, 20, 10)), due.atMillis)

        clock.nowMillis = due.atMillis
        reminders.onAlarm(due, water.app.notify.notifications)
        water.app.notify.sync()

        val shown = checkNotNull(water.reminder()) { "the reminder of 20:10 shows" }
        assertEquals(due.atMillis, shown.atMillis)
        assertEquals("300 of 2,000 ml today", shown.text)
    }

    @Test
    fun aDrankWithAnAmountOutsideTheLimitsLogsNothing() {
        remindersOn()
        alarmComes(at(9, 0))

        press(WaterReminders.DRANK, at(9, 0), pressedAt = at(9, 3), value = 3_001)

        assertEquals(emptyList<Drink>(), drinksToday())
        assertNull(water.reminder())
    }

    // Later.

    @Test
    fun laterSetsASnoozeOfFifteenMinutesAndRemovesTheReminder() {
        remindersOn()
        alarmComes(at(9, 0))

        press(WaterReminders.LATER, at(9, 0), pressedAt = at(9, 2, 40))

        assertNull(water.reminder())
        assertEquals(water.millisOf(at(9, 17)), reminders.entries.value.snooze)
        assertEquals(listOf(water.millisOf(at(9, 17))), water.waiting())
    }

    @Test
    fun aLaterWhoseSettingsCannotBeReadLeavesTheReminderAsItWas() {
        remindersOn()
        alarmComes(at(9, 0))
        clock.setTo(at(9, 2))
        // The settings cannot be read when Later is pressed. Nothing may be lost: not the reminder, and not the snooze.
        water.database.close()

        // Through the button's pending intent and core/notify, which holds the failure back.
        water.device.press(WaterReminders.KEY, 1)

        assertEquals("the reminder stays, with its buttons", listOf("Drank 150 ml", "Later"), checkNotNull(water.reminder()).buttons)
        assertEquals(water.millisOf(at(9, 0)), reminders.entries.value.showing)
        assertNull(reminders.entries.value.snooze)
    }

    @Test
    fun theSnoozedReminderComesAgainWithTheNumbersOfThatMoment() {
        remindersOn()
        alarmComes(at(9, 0))
        press(WaterReminders.LATER, at(9, 0), pressedAt = at(9, 2))
        // A drink entered with an earlier time leaves the snooze.
        clock.setTo(at(9, 5))
        drink(8, 30, 400)
        assertEquals(listOf(water.millisOf(at(9, 17))), water.waiting())

        alarmComes(at(9, 17))

        val shown = checkNotNull(water.reminder())
        assertEquals("400 of 2,000 ml today", shown.text)
        assertNull(reminders.entries.value.snooze)
        assertEquals(listOf(water.millisOf(at(10, 17))), water.waiting())
    }

    @Test
    fun laterWhenTheSnoozeWouldBeAfterUntilEndsTheRemindersOfToday() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))
        checkNotNull(water.reminder())

        press(WaterReminders.LATER, at(21, 0), pressedAt = at(21, 50))

        assertNull(reminders.entries.value.snooze)
        assertEquals(listOf(water.millisOf(THE_DAY.plusDays(1).atTime(9, 0))), water.waiting())
    }

    // When the reminder is removed.

    @Test
    fun aDrinkLoggedInTheAppRemovesTheReminder() {
        remindersOn()
        alarmComes(at(9, 0))

        clock.setTo(at(9, 10))
        // Also a drink entered with an earlier time, or on another day.
        drink(7, 0, 100, on = THE_DAY.minusDays(1))

        assertNull(water.reminder())
    }

    @Test
    fun turningRemindersOffRemovesTheReminder() {
        remindersOn()
        alarmComes(at(9, 0))

        runBlocking { repository.changeSettings { it.copy(remindersOn = false) } }

        assertNull(water.reminder())
    }

    @Test
    fun aLowerGoalThatIsMetRemovesTheReminder() {
        remindersOn()
        drink(8, 30, 600)
        alarmComes(at(9, 30))

        runBlocking { repository.setGoal(THE_DAY, 500) }

        assertNull(water.reminder())
    }

    @Test
    fun anEditThatDoesNotMeetTheGoalLeavesTheReminder() {
        remindersOn()
        val earlier = drink(8, 30, 600)
        alarmComes(at(9, 30))

        runBlocking { repository.changeDrink(earlier.id, 8 * 60 + 30, 700) }

        checkNotNull(water.reminder())
    }

    @Test
    fun aReminderOfAnotherDayIsRemovedAtTheNextChange() {
        remindersOn()
        dueAt(21)
        alarmComes(at(21, 0))
        checkNotNull(water.reminder())

        clock.setTo(THE_DAY.plusDays(1).atTime(7, 0))
        runBlocking { repository.changeSettings { it.copy(cup3Ml = 600) } }

        assertNull(water.reminder())
        assertNull(reminders.entries.value.showing)
    }

    @Test
    fun theReminderLineKnowsTheNextTime() {
        remindersOn()

        assertEquals(at(9, 0), runBlocking { reminders.next() })
        assertTrue(water.reminders.state() == NotifyState.Ready)
    }

    // After a restore (spec, "After a restore").

    /**
     * Writes as a restore does: past the repository of the app, so that the
     * reminders are not told of each write, and then tells them once that
     * a backup was restored.
     */
    private fun restored(write: suspend WaterRepository.() -> Unit) = runBlocking {
        WaterRepository(water.database, clock, IdSource.RandomUuid).write()
        reminders.afterRestore()
    }

    @Test
    fun afterARestoreThatTurnsRemindersOffTheReminderGoesAndNoAlarmWaits() {
        remindersOn()
        alarmComes(at(9, 0))
        assertNotNull(water.reminder())
        assertEquals(listOf(water.millisOf(at(10, 0))), water.waiting())

        clock.setTo(at(9, 10))
        restored { changeSettings { it.copy(remindersOn = false) } }

        assertNull("a reminder that no longer fits is removed", water.reminder())
        assertEquals(emptyList<Long>(), water.waiting())
    }

    @Test
    fun afterARestoreThatMeetsTheGoalTheReminderGoesAndTheAlarmMovesToTomorrow() {
        remindersOn()
        alarmComes(at(9, 0))

        clock.setTo(at(9, 10))
        restored { addDrink(THE_DAY, 8 * 60 + 30, 2_000) }

        assertNull(water.reminder())
        assertEquals(listOf(water.millisOf(THE_DAY.plusDays(1).atTime(9, 0))), water.waiting())
    }

    @Test
    fun afterARestoreTheAlarmMovesToTheTimeOfTheRestoredSettingsAndAReminderThatStillFitsStays() {
        remindersOn()
        alarmComes(at(9, 0))
        assertEquals(listOf(water.millisOf(at(10, 0))), water.waiting())

        clock.setTo(at(9, 10))
        // A restored drink was not logged now: it does not answer the reminder by itself.
        restored {
            changeSettings { it.copy(intervalMinutes = 30) }
            addDrink(THE_DAY, 7 * 60, 100)
        }

        assertNotNull("the goal is not met and reminders are on", water.reminder())
        assertEquals("every 30 minutes now, counted from the reminder at 09:00", listOf(water.millisOf(at(9, 30))), water.waiting())
    }

    @Test
    fun afterARestoreThatTurnsRemindersOnTheAlarmIsSet() {
        assertEquals(emptyList<Long>(), water.waiting())

        clock.setTo(at(9, 10))
        restored { changeSettings { it.copy(remindersOn = true) } }

        assertEquals(listOf(water.millisOf(at(10, 0))), water.waiting())
    }
}
