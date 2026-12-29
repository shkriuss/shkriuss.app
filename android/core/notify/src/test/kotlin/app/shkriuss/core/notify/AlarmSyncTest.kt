package app.shkriuss.core.notify

import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabaseCorruptException
import app.shkriuss.core.testing.TestClock
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The rules of "How alarms are kept right" in
 * docs/architecture/notifications.md, with a clock the test moves and a
 * stand-in for Android's alarms: what is registered, when the app's
 * handler runs, and what happens after a reboot, an update and a change
 * of the time or the time zone.
 *
 * The clock starts at 2026-01-01T00:00:00Z.
 */
@RunWith(RobolectricTestRunner::class)
class AlarmSyncTest {
    private val clock = TestClock()
    private val android = FakeAlarmScheduler()
    private val app = TestReminders(clock)
    private lateinit var sync: AlarmSync

    /** Every alarm whose handler failed, for which the user was shown the notice. */
    private val failures = mutableListOf<Alarm>()

    /** Runs once the user has the notice of a handler that failed: where a stop of the app would come. */
    private var afterTheNotice: () -> Unit = {}

    private val start = TestClock.START_MILLIS
    private val a = AlarmId("a")
    private val b = AlarmId("b")

    @Before
    fun anAppWithNoAlarms() {
        sync = newSync()
    }

    /** What a new start of the app builds: the same file, [store], nothing kept in memory. */
    private fun newSync(store: SharedPreferences = RuntimeEnvironment.getApplication().notifyStore()): AlarmSync {
        val context = RuntimeEnvironment.getApplication()
        return AlarmSync(app, app, Notifications(context, hidesText = { false }, clock, later = { _, step -> step() }), android, AlarmRegistry(store), clock) {
            failures += it
            afterTheNotice()
        }
    }

    /** The app changed its reminders and says so. */
    private fun appChanged() = sync.sync(setAll = false)

    /** A new start of the app, or one of Android's four broadcasts: every alarm is set again. */
    private fun androidMayHaveDroppedTheAlarms() = sync.sync(setAll = true)

    /** The app starts again, in a new process, as [Notify.start] does it. */
    private fun appStarts() {
        sync = newSync()
        sync.catchUp()
        androidMayHaveDroppedTheAlarms()
    }

    /** What the file of `core/notify` holds. */
    private fun stored() = AlarmRegistry(RuntimeEnvironment.getApplication().notifyStore()).read()

    /** Time passes: the clock moves, and Android fires what is due. */
    private fun advanceBy(millis: Long) {
        clock.advanceBy(millis)
        android.fireDue(clock, sync::fired)
    }

    @Test
    fun theAlarmsTheAppWantsAreRegistered() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + 2 * HOUR)

        appChanged()

        assertEquals(mapOf(a to start + HOUR, b to start + 2 * HOUR), android.waiting)
    }

    @Test
    fun anAlarmFiresOnceAtItsTime() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        advanceBy(HOUR - 1)
        assertEquals(emptyList<Alarm>(), app.handled)

        advanceBy(1)
        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)

        advanceBy(DAY)
        appChanged()
        advanceBy(DAY)
        assertEquals(1, app.handled.size)
        assertTrue(android.waiting.isEmpty())
    }

    @Test
    fun aBroadcastBeforeTheTimeIsDroppedAndTheAlarmStays() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        sync.fired(a)

        assertEquals(emptyList<Alarm>(), app.handled)
        assertEquals(mapOf(a to start + HOUR), android.waiting)
        advanceBy(HOUR)
        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
    }

    @Test
    fun aBroadcastThatComesTwiceRunsTheHandlerOnce() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        clock.advanceBy(HOUR)

        sync.fired(a)
        sync.fired(a)

        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
    }

    @Test
    fun aBroadcastForAnAlarmNobodyKnowsIsDropped() {
        appChanged()

        sync.fired(AlarmId("unknown"))

        assertEquals(emptyList<Alarm>(), app.handled)
    }

    @Test
    fun aChangedTimeReplacesTheAlarm() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        app.reminders[0] = TestReminder.Once(a, start + 3 * HOUR)
        appChanged()

        assertEquals(mapOf(a to start + 3 * HOUR), android.waiting)
        advanceBy(2 * HOUR)
        assertEquals(emptyList<Alarm>(), app.handled)
        advanceBy(HOUR)
        assertEquals(listOf(Alarm(a, start + 3 * HOUR)), app.handled)
    }

    @Test
    fun anAlarmTheAppNoLongerWantsIsRemoved() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + HOUR)
        appChanged()

        app.reminders.removeAt(0)
        appChanged()

        assertEquals(mapOf(b to start + HOUR), android.waiting)
        assertTrue("cancel a" in android.calls)
        advanceBy(HOUR)
        assertEquals(listOf(Alarm(b, start + HOUR)), app.handled)
    }

    @Test
    fun aReminderThatRepeatsGetsItsNextTimeWhenItFired() {
        app.reminders += TestReminder.Daily(a, LocalTime.of(9, 0))
        appChanged()
        assertEquals(mapOf(a to start + 9 * HOUR), android.waiting)

        advanceBy(9 * HOUR)

        assertEquals(listOf(Alarm(a, start + 9 * HOUR)), app.handled)
        assertEquals(mapOf(a to start + DAY + 9 * HOUR), android.waiting)

        advanceBy(3 * DAY)
        // Android fires a missed alarm when the device wakes. Three days passed at once, so one more fired.
        assertEquals(2, app.handled.size)
    }

    @Test
    fun anAlarmTheAppStillNamesAfterItFiredDoesNotFireAgain() {
        app.keepsNamingDoneReminders = true
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        advanceBy(HOUR)

        repeat(3) { appChanged() }
        advanceBy(DAY)

        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
        assertTrue(android.waiting.isEmpty())
    }

    @Test
    fun afterARebootEveryAlarmIsRegisteredAgain() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Daily(b, LocalTime.of(9, 0))
        appChanged()

        android.forgetEverything()
        appStarts()

        assertEquals(mapOf(a to start + HOUR, b to start + 9 * HOUR), android.waiting)
    }

    @Test
    fun anAlarmMissedWhileTheDeviceWasOffFiresLateAndOnce() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        // The device is off from before the alarm until three hours after it.
        android.forgetEverything()
        clock.advanceBy(4 * HOUR)
        assertEquals(emptyList<Alarm>(), app.handled)

        // It starts and is unlocked: the alarms are registered again.
        appStarts()
        android.fireDue(clock, sync::fired)

        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
        appChanged()
        android.fireDue(clock, sync::fired)
        assertEquals(1, app.handled.size)
    }

    @Test
    fun anAlarmThatFiredBeforeARebootDoesNotFireAgainAfterIt() {
        app.keepsNamingDoneReminders = true
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        advanceBy(HOUR)

        android.forgetEverything()
        appStarts()
        advanceBy(HOUR)

        assertEquals(1, app.handled.size)
    }

    @Test
    fun afterTheClockIsSetForwardTheAlarmsThatAreNowDueFire() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + 5 * HOUR)
        appChanged()

        // The user sets the clock two hours ahead. Android tells the app, and fires what is due.
        clock.advanceBy(2 * HOUR)
        androidMayHaveDroppedTheAlarms()
        android.fireDue(clock, sync::fired)

        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
        assertEquals(mapOf(b to start + 5 * HOUR), android.waiting)
    }

    @Test
    fun afterTheClockIsSetBackAnAlarmThatFiredIsDueAgain() {
        app.keepsNamingDoneReminders = true
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        advanceBy(HOUR)
        assertEquals(1, app.handled.size)

        // The clock goes back to half an hour before the alarm.
        clock.advanceBy(-30 * MINUTE)
        androidMayHaveDroppedTheAlarms()

        assertEquals(mapOf(a to start + HOUR), android.waiting)
        advanceBy(30 * MINUTE)
        assertEquals(listOf(Alarm(a, start + HOUR), Alarm(a, start + HOUR)), app.handled)
    }

    @Test
    fun aDailyReminderFollowsANewTimeZone() {
        app.reminders += TestReminder.Daily(a, LocalTime.of(9, 0))
        appChanged()
        assertEquals(mapOf(a to start + 9 * HOUR), android.waiting)

        // Tbilisi is four hours ahead of UTC: 09:00 there is 05:00 UTC.
        app.zone = ZoneId.of("Asia/Tbilisi")
        androidMayHaveDroppedTheAlarms()

        assertEquals(mapOf(a to start + 5 * HOUR), android.waiting)
        advanceBy(5 * HOUR)
        assertEquals(listOf(Alarm(a, start + 5 * HOUR)), app.handled)
        assertEquals(mapOf(a to start + DAY + 5 * HOUR), android.waiting)
    }

    @Test
    fun aNewTimeZoneThatPutsTheReminderInThePastFiresItAtOnce() {
        app.reminders += TestReminder.Daily(a, LocalTime.of(9, 0))
        appChanged()
        clock.advanceBy(6 * HOUR)

        // 06:00 UTC is 10:00 in Tbilisi: today's 09:00 has passed there.
        app.zone = ZoneId.of("Asia/Tbilisi")
        androidMayHaveDroppedTheAlarms()
        android.fireDue(clock, sync::fired)

        assertEquals(listOf(Alarm(a, start + 5 * HOUR)), app.handled)
        assertEquals(mapOf(a to start + DAY + 5 * HOUR), android.waiting)
    }

    @Test
    fun onlyTheSoonestHundredWaitAtAndroidAndTheRestFollowInOrder() {
        // 150 reminders, one a minute, named in the wrong order.
        repeat(150) { number -> app.reminders += TestReminder.Once(AlarmId("r$number"), start + (150 - number) * MINUTE) }
        appChanged()

        assertEquals(100, android.waiting.size)
        assertEquals(start + 100 * MINUTE, android.waiting.values.max())

        advanceBy(MINUTE)
        assertEquals(100, android.waiting.size)
        assertEquals(start + 101 * MINUTE, android.waiting.values.max())

        advanceBy(DAY)
        assertEquals(150, app.handled.size)
        assertEquals(app.handled.sortedBy { it.atMillis }, app.handled)
        assertTrue(android.waiting.isEmpty())
    }

    @Test
    fun anAppThatNamesAnIdTwiceIsRefused() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(a, start + 2 * HOUR)

        assertThrows(IllegalArgumentException::class.java) { appChanged() }
    }

    @Test
    fun anAlarmCountsAsFiredOnlyAfterItsHandler() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        val stored = mutableListOf<AlarmState>()
        app.duringHandler = { stored += AlarmRegistry(RuntimeEnvironment.getApplication().notifyStore()).read() }

        advanceBy(HOUR)

        // A stop of the app inside the handler leaves this on file: the alarm is still due, so it fires again.
        assertEquals(listOf(AlarmState(registered = mapOf(a to start + HOUR), fired = emptyMap())), stored)
    }

    @Test
    fun aHandlerThatFailsDoesNotFailAgainForTheSameAlarm() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        clock.advanceBy(HOUR)
        app.failure = IllegalStateException("the record cannot be read")

        android.fireDue(clock, sync::fired)

        // The app starts again. The alarm is still named, and is done.
        appStarts()
        android.fireDue(clock, sync::fired)
        assertEquals(1, app.handled.size)
        assertEquals(listOf(Alarm(a, start + HOUR)), failures)
    }

    @Test
    fun whenTheHandlerFailsTheUserIsToldAndTheAlarmsAreRegisteredAgain() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + 2 * HOUR)
        appChanged()
        app.failure = IllegalStateException("the record cannot be read")
        val askedBefore = app.asked

        // The failure does not leave fired(): the sync after it runs.
        advanceBy(HOUR)

        assertEquals(listOf(Alarm(a, start + HOUR)), failures)
        assertEquals(askedBefore + 1, app.asked)
        assertEquals(mapOf(b to start + 2 * HOUR), android.waiting)

        app.failure = null
        advanceBy(HOUR)
        assertEquals(listOf(Alarm(a, start + HOUR), Alarm(b, start + 2 * HOUR)), app.handled)
        assertEquals(1, failures.size)
    }

    @Test
    fun theUserHasTheNoticeBeforeTheAlarmCountsAsFired() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        app.failure = IllegalStateException("the record cannot be read")
        val stored = mutableListOf<AlarmState>()
        afterTheNotice = { stored += stored() }

        advanceBy(HOUR)

        assertEquals("a stop here fires it again", listOf(AlarmState(registered = mapOf(a to start + HOUR))), stored)
        assertEquals(1, failures.size)
        assertEquals(mapOf(a to start + HOUR), stored().fired)
    }

    @Test
    fun anAppThatCannotNameItsAlarmsKeepsThoseRegisteredAndTheNextSyncAsksAgain() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + 2 * HOUR)
        appChanged()
        app.alarmsFailure = IllegalStateException("the database cannot be read")
        val askedBefore = app.asked

        // A change, and a start after a reboot: neither fails, and the alarms stay.
        app.reminders.removeAll { it.id == b }
        appChanged()
        android.forgetEverything()
        appStarts()

        assertEquals(askedBefore + 2, app.asked)
        assertEquals(
            "set again after the reboot, as registered, with the alarm that asks again",
            mapOf(a to start + HOUR, b to start + 2 * HOUR, AlarmSync.ASK_AGAIN to start + 15 * MINUTE),
            android.waiting,
        )
        assertEquals(emptyList<Alarm>(), failures)

        // The alarm fires as registered, and the sync after it fails quietly too.
        advanceBy(HOUR)
        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
        assertEquals(mapOf(b to start + 2 * HOUR, AlarmSync.ASK_AGAIN to start + HOUR + 15 * MINUTE), android.waiting)

        // Once the app can name its alarms again, the next sync makes them match.
        app.alarmsFailure = null
        appChanged()
        assertEquals(emptyMap<AlarmId, Long>(), android.waiting)
    }

    @Test
    fun aReminderThatCameDueWhileNothingCouldBeReadGetsItsNextTimeOnceTheAppCanBeAskedAgain() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        // The database cannot be read when the reminder is due. The app moves the reminder on all the same.
        app.duringHandler = { app.reminders[0] = TestReminder.Once(a, start + 25 * HOUR) }
        app.failure = IllegalStateException("the record cannot be read")
        app.alarmsFailure = IllegalStateException("the database cannot be read")

        advanceBy(HOUR)

        assertEquals(listOf(Alarm(a, start + HOUR)), failures)
        assertEquals("only the alarm that asks again waits", mapOf(AlarmSync.ASK_AGAIN to start + HOUR + 15 * MINUTE), android.waiting)

        // Still not. It asks once more, and tells the user nothing more.
        advanceBy(15 * MINUTE)
        assertEquals(mapOf(AlarmSync.ASK_AGAIN to start + HOUR + 30 * MINUTE), android.waiting)

        // The database can be read again. Nobody opens the app or changes anything.
        app.failure = null
        app.alarmsFailure = null
        advanceBy(15 * MINUTE)

        assertEquals(mapOf(a to start + 25 * HOUR), android.waiting)
        assertEquals("the app never gets the alarm that asks again", listOf(Alarm(a, start + HOUR)), app.handled)
        assertEquals(1, failures.size)
        advanceBy(DAY)
        assertEquals(listOf(Alarm(a, start + HOUR), Alarm(a, start + 25 * HOUR)), app.handled)
    }

    @Test
    fun theAlarmThatAsksAgainGoesWithTheFirstSyncThatWorks() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.alarmsFailure = IllegalStateException("the database cannot be read")
        appChanged()
        assertEquals(mapOf(AlarmSync.ASK_AGAIN to start + 15 * MINUTE), android.waiting)

        app.alarmsFailure = null
        appChanged()

        assertEquals(mapOf(a to start + HOUR), android.waiting)
    }

    @Test
    fun aDamagedDatabaseIsNotAskedAgainByItself() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        // It stays damaged until the user answers the question, and each answer starts the app anew.
        app.alarmsFailure = SQLiteDatabaseCorruptException("file is not a database")
        appChanged()
        appStarts()

        assertEquals(mapOf(a to start + HOUR), android.waiting)
    }

    @Test
    fun anAppCannotUseTheIdOfTheAlarmThatAsksAgain() {
        app.reminders += TestReminder.Once(AlarmSync.ASK_AGAIN, start + HOUR)

        assertThrows(IllegalArgumentException::class.java) { appChanged() }
    }

    @Test
    fun aFileTheDiskRefusesStopsNeitherTheNoticeNorTheSyncAndTheAlarmsStaySet() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + 2 * HOUR)
        appChanged()
        val disk = RefusingStore(RuntimeEnvironment.getApplication().notifyStore())
        sync = newSync(disk)
        disk.refuse = true
        app.failure = IllegalStateException("the record cannot be read")

        // The write of "fired" is refused: the notice still shows, and the sync after it still runs.
        advanceBy(HOUR)

        assertEquals(listOf(Alarm(a, start + HOUR)), failures)
        assertEquals(mapOf(b to start + 2 * HOUR), android.waiting)

        // A change: the sync sets the new alarm, though the disk refuses its write too.
        app.failure = null
        val c = AlarmId("c")
        app.reminders += TestReminder.Once(c, start + 3 * HOUR)
        appChanged()
        assertEquals(mapOf(b to start + 2 * HOUR, c to start + 3 * HOUR), android.waiting)

        // The app stops before the disk takes a write, so the file is as it was. At the next start the alarm fires again,
        // as after a stop inside the handler, and the others are set.
        disk.refuse = false
        appStarts()
        android.fireDue(clock, sync::fired)
        assertEquals(listOf(Alarm(a, start + HOUR), Alarm(a, start + HOUR)), app.handled)
        assertEquals(mapOf(b to start + 2 * HOUR, c to start + 3 * HOUR), android.waiting)
        assertEquals(1, failures.size)
    }

    /**
     * The reminder [a] fires. The disk refuses what the app's handler
     * writes and takes the file of `core/notify`, the database cannot be
     * read right after, and Android stops the app.
     */
    private fun firesAndTheAppForgetsIt(reminder: TestReminder, at: Long) {
        app.reminders += reminder
        appChanged()
        app.duringHandler = { app.alarmsFailure = IllegalStateException("the database cannot be read") }
        advanceBy(at - clock.nowMillis())
        assertEquals(listOf(Alarm(a, at)), app.handled)
        app.duringHandler = {}
        app.forgets(a)
    }

    @Test
    fun anAppThatForgotAnAlarmThatFiredGetsItAgainAndItsNextTimeIsSet() {
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)

        app.alarmsFailure = null
        clock.advanceBy(MINUTE)
        appStarts()

        assertEquals("it shows nothing", listOf(Alarm(a, start + 9 * HOUR)), app.handledAgain)
        assertEquals(start + DAY + 9 * HOUR, android.waiting[a])
        advanceBy(DAY)
        assertEquals("each time once", listOf(Alarm(a, start + 9 * HOUR), Alarm(a, start + DAY + 9 * HOUR)), app.handled)
        assertEquals(1, app.handledAgain.size)
        assertEquals(mapOf(a to start + 2 * DAY + 9 * HOUR), android.waiting)
    }

    @Test
    fun anAlarmIsHandedToTheAppAgainAlsoOnceTheAppCanBeAskedLater() {
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)

        // At the next start the database still cannot be read. A quarter of an hour later it can.
        appStarts()
        assertEquals(emptyList<Alarm>(), app.handledAgain)
        app.alarmsFailure = null
        advanceBy(15 * MINUTE)

        assertEquals(listOf(Alarm(a, start + 9 * HOUR)), app.handledAgain)
        assertEquals(mapOf(a to start + DAY + 9 * HOUR), android.waiting)
        assertEquals(1, app.handled.size)
    }

    @Test
    fun aDiskThatStillRefusesTheAppAtTheNextStartsShowsNoReminderTwice() {
        listOf(TestReminder.Daily(a, LocalTime.of(9, 0)), TestReminder.Once(a, start + DAY + 9 * HOUR)).forEachIndexed { day, reminder ->
            app.reminders.clear()
            app.handled.clear()
            app.handledAgain.clear()
            val at = start + day * DAY + 9 * HOUR
            firesAndTheAppForgetsIt(reminder, at)
            app.alarmsFailure = null

            // Each time, the disk refuses the app's file again and takes the one of core/notify.
            repeat(3) {
                appStarts()
                appChanged()
                advanceBy(MINUTE)
                app.forgets(a)
            }

            assertEquals(listOf(Alarm(a, at)), app.handled)
            assertEquals(List(3) { Alarm(a, at) }, app.handledAgain)
        }
    }

    @Test
    fun onceTheAppKnowsAgainTheNextStartForgetsTheAlarmThatFired() {
        firesAndTheAppForgetsIt(TestReminder.Once(a, start + HOUR), at = start + HOUR)
        app.alarmsFailure = null
        appStarts()
        assertEquals("while this process runs", mapOf(a to start + HOUR), stored().fired)

        appStarts()

        assertEquals(AlarmState(), stored())
        assertEquals(1, app.handledAgain.size)
    }

    @Test
    fun aHandlerThatFailsAgainForAnAlarmThatFiredTellsTheUserNothingMore() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + 2 * HOUR)
        appChanged()
        app.failure = IllegalStateException("the record cannot be read")
        advanceBy(HOUR)
        assertEquals(listOf(Alarm(a, start + HOUR)), failures)

        // This handler fails before it writes anything, so the app names the alarm for ever.
        appStarts()

        assertEquals(listOf(Alarm(a, start + HOUR)), app.handledAgain)
        assertEquals(1, failures.size)
        assertEquals("the alarm that fired is not set again", mapOf(b to start + 2 * HOUR), android.waiting)
    }

    @Test
    fun anAlarmThatFiredIsHandedToTheAppAgainOnlyInAnotherProcessAndOnceInEach() {
        app.keepsNamingDoneReminders = true
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()
        advanceBy(HOUR)
        repeat(3) { appChanged() }
        assertEquals("the app knows of it in this process", emptyList<Alarm>(), app.handledAgain)

        repeat(2) {
            appStarts()
            repeat(3) { appChanged() }
        }

        assertEquals(List(2) { Alarm(a, start + HOUR) }, app.handledAgain)
        assertEquals(1, app.handled.size)
        assertTrue(android.waiting.isEmpty())
    }

    @Test
    fun anAlarmTheAppNamesAgainAfterALaterTimeShowsAgain() {
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)
        app.alarmsFailure = null
        appStarts()
        assertEquals(start + DAY + 9 * HOUR, android.waiting[a])

        // The app's own mark went back with the clock.
        app.forgets(a)
        androidMayHaveDroppedTheAlarms()
        android.fireDue(clock, sync::fired)

        assertEquals("as without the fault", List(2) { Alarm(a, start + 9 * HOUR) }, app.handled)
        assertEquals("the next one still comes", start + DAY + 9 * HOUR, android.waiting[a])
        assertEquals("only the start handed it over in silence", 1, app.handledAgain.size)
    }

    /** The fault, a start, a snooze of ten minutes, and [backHome]: the phone is back from a zone further west. */
    private fun aSnoozeOutlasts(backHome: () -> Unit) {
        firesAndTheAppForgetsIt(TestReminder.Once(a, start + HOUR), at = start + HOUR)
        app.alarmsFailure = null
        appStarts()
        app.snooze(a, start + HOUR + 10 * MINUTE)
        appChanged()
        assertEquals(start + HOUR + 10 * MINUTE, android.waiting[a])

        app.forgets(a)
        backHome()
        advanceBy(DAY)

        // The app names it only this once more. In silence, it would never come again.
        assertEquals(List(2) { Alarm(a, start + HOUR) }, app.handled)
        assertEquals(1, app.handledAgain.size)
    }

    @Test
    fun aReminderTheAppForgotAndTheUserSnoozedComesAfterATripWestAndBack() = aSnoozeOutlasts(::androidMayHaveDroppedTheAlarms)

    @Test
    fun aReminderTheAppForgotAndTheUserSnoozedComesAlsoIfTheAppStartsAgainOnTheTrip() = aSnoozeOutlasts(::appStarts)

    @Test
    fun aReminderTheAppForgotComesAsNewAfterATripAlsoIfTheAppStartsAgainOnIt() {
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)
        app.alarmsFailure = null
        appStarts()

        // One hour further west it is not nine yet.
        app.zone = ZoneId.of("UTC-1")
        androidMayHaveDroppedTheAlarms()
        assertEquals(start + 10 * HOUR, android.waiting[a])
        app.zone = ZoneId.of("UTC")
        app.forgets(a)
        appStarts()
        android.fireDue(clock, sync::fired)

        assertEquals(List(2) { Alarm(a, start + 9 * HOUR) }, app.handled)
        assertEquals(1, app.handledAgain.size)
        assertEquals(start + DAY + 9 * HOUR, android.waiting[a])
    }

    @Test
    fun theNextAlarmOfAReminderTheAppForgotShowsOnceIfTheDiskStillRefuses() {
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)
        app.alarmsFailure = null
        appStarts()
        advanceBy(DAY)
        appChanged()

        app.forgets(a)
        appStarts()
        android.fireDue(clock, sync::fired)

        assertEquals(listOf(Alarm(a, start + 9 * HOUR), Alarm(a, start + DAY + 9 * HOUR)), app.handled)
        assertEquals(start + 2 * DAY + 9 * HOUR, android.waiting[a])
    }

    @Test
    fun aLaterAlarmOfAReminderTheAppForgotShowsOnceAlsoAfterTwoTimeZones() {
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)
        app.alarmsFailure = null
        appStarts()
        listOf("UTC-1", "UTC-5").forEach { zone ->
            app.zone = ZoneId.of(zone)
            androidMayHaveDroppedTheAlarms()
        }
        advanceBy(5 * HOUR)
        val both = listOf(Alarm(a, start + 9 * HOUR), Alarm(a, start + 14 * HOUR))
        assertEquals(both, app.handled)

        // The disk still refuses what the app writes, and the app stops.
        app.forgets(a)
        appStarts()
        android.fireDue(clock, sync::fired)

        assertEquals(both, app.handled)
        assertEquals(start + DAY + 14 * HOUR, android.waiting[a])
    }

    @Test
    fun anAlarmTheAppStillNamesFiresOnceAlsoIfItsReminderWasHandedOverAgainAndThenMovedTwice() {
        firesAndTheAppForgetsIt(TestReminder.Once(a, start + HOUR), at = start + HOUR)
        app.alarmsFailure = null
        appStarts()
        app.keepsNamingDoneReminders = true
        listOf(5, 6, 7).forEach { hour ->
            app.reminders[0] = TestReminder.Once(a, start + hour * HOUR)
            appChanged()
        }
        advanceBy(DAY)

        assertEquals(listOf(Alarm(a, start + HOUR), Alarm(a, start + 7 * HOUR)), app.handled)
    }

    @Test
    fun aReminderThatComesAsNewAndFailsTellsTheUserOnce() {
        firesAndTheAppForgetsIt(TestReminder.Once(a, start + HOUR), at = start + HOUR)
        app.alarmsFailure = null
        appStarts()
        app.forgets(a)
        app.failure = IllegalStateException("the record cannot be read")
        androidMayHaveDroppedTheAlarms()
        android.fireDue(clock) { id ->
            assertTrue("it fires for ever", failures.size < 2)
            sync.fired(id)
        }

        repeat(2) { appChanged() }

        assertEquals(listOf(Alarm(a, start + HOUR)), failures)
        assertEquals(null, android.waiting[a])
    }

    @Test
    fun anAlarmThatIsDueAgainAfterTheClockWasSetBackIsHandedToTheAppAsNew() {
        firesAndTheAppForgetsIt(TestReminder.Once(a, start + HOUR), at = start + HOUR)
        app.alarmsFailure = null
        clock.advanceBy(-30 * MINUTE)
        appStarts()
        assertEquals("it is due again", start + HOUR, android.waiting[a])

        // It is due, and the app says that something changed before Android fires it.
        clock.advanceBy(30 * MINUTE)
        appChanged()
        android.fireDue(clock, sync::fired)

        assertEquals(List(2) { Alarm(a, start + HOUR) }, app.handled)
        assertEquals(emptyList<Alarm>(), app.handledAgain)
    }

    @Test
    fun anAlarmHandedToTheAppAgainIsDueAgainOnceTheClockIsSetBack() {
        firesAndTheAppForgetsIt(TestReminder.Once(a, start + HOUR), at = start + HOUR)
        app.alarmsFailure = null
        app.keepsNamingDoneReminders = true
        appStarts()
        assertEquals(1, app.handledAgain.size)

        clock.advanceBy(-30 * MINUTE)
        androidMayHaveDroppedTheAlarms()

        assertEquals(start + HOUR, android.waiting[a])
    }

    @Test
    fun everyAlarmTheAppForgotIsHandedToItAgainAlsoIfTheHandlerFailsForOne() {
        app.reminders += TestReminder.Daily(b, LocalTime.of(10, 0))
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)
        advanceBy(HOUR)
        app.forgets(b)
        assertEquals(setOf(a, b), stored().fired.keys)

        // At the next start the database still cannot be read. A quarter of an hour later one sync does it all.
        appStarts()
        app.alarmsFailure = null
        app.duringHandler = { if (it.id == a) throw IllegalStateException("the record cannot be read") }
        advanceBy(15 * MINUTE)

        assertEquals(setOf(Alarm(a, start + 9 * HOUR), Alarm(b, start + 10 * HOUR)), app.handledAgain.toSet())
        assertEquals("the other one goes on", mapOf(b to start + DAY + 10 * HOUR), android.waiting)
        assertEquals(emptyList<Alarm>(), failures)
    }

    @Test
    fun anAppThatCannotBeAskedASecondTimeIsAskedLater() {
        firesAndTheAppForgetsIt(TestReminder.Daily(a, LocalTime.of(9, 0)), at = start + 9 * HOUR)
        app.alarmsFailure = null
        app.duringHandler = { app.alarmsFailure = IllegalStateException("the database cannot be read") }
        android.forgetEverything()

        appStarts()

        assertEquals(mapOf(AlarmSync.ASK_AGAIN to start + 9 * HOUR + 15 * MINUTE), android.waiting)
        app.duringHandler = {}
        app.alarmsFailure = null
        advanceBy(15 * MINUTE)
        assertEquals(mapOf(a to start + DAY + 9 * HOUR), android.waiting)
        assertEquals(1, app.handled.size)
    }

    @Test
    fun aStartAsksTheAppOnlyOnceUnlessTheFileListsAnAlarmThatFired() {
        app.reminders += TestReminder.Daily(a, LocalTime.of(9, 0))
        appChanged()
        advanceBy(9 * HOUR)
        val askedBefore = app.asked

        appStarts()

        assertEquals(askedBefore + 1, app.asked)
        assertEquals(emptyList<Alarm>(), app.handledAgain)
    }

    @Test
    fun aHandlerThatWorksShowsNoNotice() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        advanceBy(HOUR)

        assertEquals(emptyList<Alarm>(), failures)
    }

    @Test
    fun theHandlerGetsTheTimeTheAlarmWasSetFor() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        // The device slept through the time and fires 20 minutes late.
        advanceBy(HOUR + 20 * MINUTE)

        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
    }

    @Test
    fun aStartOfTheAppSetsEveryAlarmAgainBecauseAndroidMayHaveDroppedThem() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        // "Force stop": Android drops the alarms and tells nobody. Later the user opens the app.
        android.forgetEverything()
        appStarts()

        assertEquals(mapOf(a to start + HOUR), android.waiting)
    }

    @Test
    fun aChangeInTheAppLeavesTheOtherAlarmsAlone() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        // Another reminder is added, one second before the first one is due.
        clock.advanceBy(HOUR - 1_000)
        app.reminders += TestReminder.Once(b, start + 2 * HOUR)
        appChanged()

        // Setting an alarm again that is almost due would make it late: Android waits five seconds after a set.
        assertEquals(listOf("set a ${start + HOUR}", "set b ${start + 2 * HOUR}"), android.calls)
    }

    @Test
    fun anAlarmThatFiredDoesNotSetTheOthersAgain() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        app.reminders += TestReminder.Once(b, start + HOUR + 1_000)
        appChanged()
        android.calls.clear()

        advanceBy(HOUR)

        assertEquals(listOf(Alarm(a, start + HOUR)), app.handled)
        assertEquals(emptyList<String>(), android.calls)
        assertEquals(mapOf(b to start + HOUR + 1_000), android.waiting)
    }

    @Test
    fun aBroadcastThatIsDroppedSetsEveryAlarmAgain() {
        app.reminders += TestReminder.Once(a, start + HOUR)
        appChanged()

        // Android fired the alarm, so it is gone there. On the app's clock it is not due: the clock went back in between.
        android.forgetEverything()
        sync.fired(a)

        assertEquals(emptyList<Alarm>(), app.handled)
        assertEquals(mapOf(a to start + HOUR), android.waiting)
    }

    @Test
    fun anAlarmIdIsShortAndPlain() {
        AlarmId("0b9f6c1e-5d1c-4a57-9d0e-0f4f3c1f2a10")
        AlarmId("next-drink")
        listOf("", "a b", "a/b", "a:b", "é", "x".repeat(65)).forEach { value ->
            assertThrows(IllegalArgumentException::class.java) { AlarmId(value) }
        }
    }
}

/** The file of [store] on a disk that can refuse writes, as when it is full. While [refuse] is true, a commit fails and changes nothing. */
private class RefusingStore(private val store: SharedPreferences) : SharedPreferences by store {
    var refuse = false

    override fun edit(): SharedPreferences.Editor = Editor(store.edit())

    private inner class Editor(private val editor: SharedPreferences.Editor) : SharedPreferences.Editor by editor {
        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { editor.putLong(key, value) }

        override fun remove(key: String?): SharedPreferences.Editor = apply { editor.remove(key) }

        override fun commit(): Boolean = !refuse && editor.commit()

        override fun apply() = error("The registry is written with commit")
    }
}
