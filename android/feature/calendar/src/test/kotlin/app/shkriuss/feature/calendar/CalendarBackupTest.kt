package app.shkriuss.feature.calendar

import android.content.ComponentName
import android.content.Intent
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupRunner
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.fixtures.NotifyTestDevice
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.FakeSyncApp
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.calendar.data.CalendarDatabase
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What Calendar gives the shared backup and restore of `core/backup`: its
 * count, its wipe and its records, and what follows a restore
 * (docs/apps/calendar/spec.md, "Backup contents", point 3), all through
 * [CalendarServices.backups], with real keys on a stand-in for the
 * Keystore, with documents of a test's file picker, and with Android's
 * alarms and notifications. Every look at what follows a restore comes
 * right after [BackupStep.Restored], with no new start: a start would mend
 * what the restore left out. What the shared steps do for every app is
 * tested in `core/backup`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = RemindersTestApp::class)
class CalendarBackupTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val app: RemindersTestApp = ApplicationProvider.getApplicationContext()
    private val device = NotifyTestDevice(app)
    private val database = memoryDatabase()
    private val clock = clockAt()
    private val crypto = SoftwareKeysApp(File(app.filesDir, "shk-keys"), CalendarServices.APP_NAME).crypto
    private val syncApp = FakeSyncApp()
    private val services = CalendarServices(
        app,
        CalendarDatabase.file(app),
        database,
        clock,
        TestIdSource(),
        Intent().setComponent(ComponentName(app, "app.shkriuss.calendar.CalendarActivity")),
        notify = { app.notify },
        crypto,
        Dispatchers.Unconfined,
        zone = { TBILISI },
        syncApp = syncApp,
    )
    private val repository get() = services.repository
    private val snackbars get() = services.snackbars
    private val document = TestDocuments.uri(NAME)

    /** Another phone of the user. Its records have other IDs. */
    private val other = CalendarParts(IdSource.RandomUuid)

    @Before
    fun startThePhone() {
        pickerDocumentsIn(temporary.newFolder())
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
        device.allowNotifications(true)
        crypto.setup.storeDerivedKeys(crypto.setup.createRecoveryKey())
        val reminders = services.reminders
        app.notify = Notify(
            context = app,
            channels = listOf(EventReminders.CHANNEL),
            source = reminders,
            handler = reminders,
            clock = clock,
            hidesText = { false },
            worker = { it.run() },
            buttons = reminders,
            review = reminders,
            later = { _, step -> step() },
        )
        app.notify.start()
    }

    @After
    fun close() {
        TestDocuments.onOpen = {}
        other.close()
        val running = services.scope.coroutineContext.job
        runBlocking { withTimeout(LONGEST_MILLIS) { running.cancelAndJoin() } }
        database.close()
    }

    private fun write(): BackupStep = runBlocking { services.backups.write(document) {} }

    private fun look(): BackupStep = runBlocking { services.backups.look(document) {} }

    /** Checks the document, and restores it at the question. */
    private fun restore(): BackupStep = runBlocking { services.backups.restore(document, look() as BackupStep.Question) {} }

    /** Writes the document as Calendar on the [other] phone would, and restores it. */
    private fun restoreTheOtherPhone() {
        other.writeBackup(crypto, document)
        assertEquals(BackupStep.Restored, restore())
    }

    /** Writes the document with these [rows] as they are, as only a backup made outside Calendar can hold them, and restores it. */
    private fun restoreRows(vararg rows: Record<*>): BackupStep {
        writeBackup(crypto, CalendarServices.APP_NAME, OtherContent(CalendarBackupContent.DATA_VERSION, encoded(*rows)), clock, document)
        return restore()
    }

    private fun add(event: NewEvent): String = runBlocking {
        val before = database.events().every().map { it.record.id }
        check(repository.addEvent(event) is Saved.Added)
        database.events().every().map { it.record.id }.single { it !in before }
    }

    /** "Dentist": once, on Monday 16 November from 14:00 to 15:00, 15 minutes before. */
    private val dentist = newEvent("Dentist", once(timed(NOV_16, "14:00", "15:00")), reminders = listOf(15))

    /** Every 2 weeks on Mon and Thu at 14:00, 15 minutes before. */
    private val standup = newEvent("Standup", STANDUP, reminders = listOf(15))

    private fun event(id: String): EventEntity = runBlocking { checkNotNull(database.events().find(id)) }

    private fun occurrence(id: String): OccurrenceEntity = runBlocking { checkNotNull(database.occurrences().find(id)) }

    private fun setClock(time: String) {
        clock.nowMillis = millisOf(LocalDateTime.parse(time))
        other.clock.nowMillis = clock.nowMillis
    }

    /** Lets the time pass until [time], at which an alarm waits, and Android fires it. */
    private fun fireTheAlarmAt(time: String) {
        setClock(time)
        assertEquals("An alarm waits for $time", clock.nowMillis, device.waitingAlarms().first())
        device.fireTheAlarm()
    }

    private fun assertAlarms(vararg times: String) = assertEquals(times.map { LocalDateTime.parse(it) }, device.waitingAlarms().map { localTimeOf(it) })

    private fun localTimeOf(millis: Long): LocalDateTime = CalendarClock(millis, TBILISI).local

    // A backup.

    @Test
    fun aBackupCountsTheEventsAndHoldsWhatIsDeletedOnlyWiped() {
        val weekly = add(standup)
        runBlocking {
            repository.changeDate(weekly, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed"))
            repository.addCalendar("Work", CalendarColour.BLUE)
        }
        add(dentist)
        val gone = add(newEvent("Gone", STANDUP))
        runBlocking { repository.deleteEvent(gone) }

        assertEquals("calendar-2026-11-16.shkbackup", services.backups.suggestedName())
        assertEquals("two events, and neither the changed date nor the calendar nor the deleted one", BackupStep.Written(count = 2), write())

        assertEquals("the wipe came first", CalendarRules.wiped(event(gone)), event(gone))
    }

    @Test
    fun aWipeThatTheStorageRefusesStopsTheBackupBeforeTheFileIsOpened() {
        val gone = add(dentist)
        runBlocking { repository.deleteEvent(gone) }
        database.refuseWritesTo("event")
        val opened = CopyOnWriteArrayList<String>()
        TestDocuments.onOpen = { opened += it }

        assertEquals(BackupStep.NotWiped, write())
        assertEquals(emptyList<String>(), opened.toList())

        database.acceptWritesTo("event")
        assertEquals("the next one goes through", BackupStep.Written(count = 0), write())
    }

    /** What a backup holds is read from the records, not from the files of the database. */
    @Test
    fun aWriteAheadFileThatCannotBeCutDoesNotStopTheBackup() {
        val gone = add(dentist)
        runBlocking { repository.deleteEvent(gone) }
        var cuts = 0
        val held = CalendarRepository(database, clock, TestIdSource(), checkpoint = { cuts++; false })
        val runner = BackupRunner(
            app,
            crypto,
            CalendarServices.APP_NAME,
            CalendarBackup(held, CalendarSnackbars(held, services.scope, Dispatchers.Unconfined)),
            services.databaseFile,
            CalendarBackupContent(database, clock, TestIdSource()) { write -> write() },
            clock,
            { TBILISI },
            Dispatchers.Unconfined,
        )

        assertEquals(BackupStep.Written(count = 0), runBlocking { runner.write(document) {} })
        assertTrue("the sweep tried", cuts > 0)
    }

    /** Else the wipe would take what **Undo** offers back, or the backup would hold it. */
    @Test
    fun aDeletedEventWithItsUndoStillOpenStopsTheBackupAndKeepsItsContent() {
        val id = add(dentist)
        val shows = CompletableDeferred<Unit>()
        services.scope.launch {
            snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteEvent(id)?.let(CalendarMessage::Deleted).also { shows.await() } }
        }
        val backup = CoroutineScope(Dispatchers.IO).async { services.backups.write(document) {} }
        stays { !backup.isCompleted }
        shows.complete(Unit)

        assertEquals(BackupStep.NotWiped, runBlocking { withTimeout(LONGEST_MILLIS) { backup.await() } })
        assertEquals("Dentist", event(id).title)
        snackbars.undo()
        eventually { !event(id).record.isDeleted }
    }

    // A restore.

    @Test
    fun aBackupOfAnotherPhoneIsAskedAboutAndThenEverythingOfItIsThere() {
        val work = other.addCalendar("Work")
        val weekly = other.addStandup(work.id)
        other.add(dentist)
        runBlocking {
            other.repository.changeDate(weekly, day("2026-11-19"), EventEdit(wasAllDay = false, place = "Room 5"))
            other.repository.flipShown(ShownGroup.FEASTS)
        }
        other.writeBackup(crypto, document)
        val mine = add(newEvent("Mine", STANDUP))
        val before = database.everything()

        val question = look() as BackupStep.Question
        assertEquals("made at 09:30 in Tbilisi, with two events", THE_TIME to 2L, question.madeAt to question.count)
        assertEquals("nothing is taken before the answer", before, database.everything())

        assertEquals(BackupStep.Restored, restore())
        assertEquals("nothing lost, nothing twice", before + other.database.everything(), database.everything())
        assertEquals(other.opened(weekly, "2026-11-19"), runBlocking { repository.findOpened(EventRef(weekly, day("2026-11-19"))) })
        assertEquals("Mine", event(mine).title)
    }

    @Test
    fun aFileThatCalendarCannotReadIsRefusedBeforeTheQuestionAndChangesNothing() {
        add(dentist)
        val before = database.everything()
        val event = CalendarBackupCodec.encode(event(add(standup)).copy(record = fields(TestIdSource.idNumber(501))))
        val held = database.everything()
        val withAFile = OtherContent(1, listOf(event), files = listOf(TestIdSource.idNumber(502) to ByteArray(3)))

        listOf(
            OtherContent(dataVersion = 2, listOf(event)) to BackupStep.Refused(BackupAnswer.NewerVersion),
            OtherContent(dataVersion = 1, listOf(event, otherRecord("note"))) to BackupStep.Unreadable,
            withAFile to BackupStep.Unreadable,
        ).forEach { (content, answer) ->
            writeBackup(crypto, CalendarServices.APP_NAME, content, clock, document)
            assertEquals(answer, look())
            assertEquals(held, database.everything())
        }
        assertTrue(held.containsAll(before))
    }

    @Test
    fun aStartEmptiesWhatAStoppedRestoreLeftAside() {
        val left = File(app.noBackupFilesDir, "shk-restore/half-a-backup")
        checkNotNull(left.parentFile).mkdirs()
        left.writeText("left when Calendar was stopped")

        services.start()

        eventually { !left.exists() }
    }

    // What follows a restore: the sweep.

    @Test
    fun aRestoreWipesAtOnceWhatTheBackupHoldsDeletedWithItsContentAndADateThatLost() {
        val weekly = add(standup)
        runBlocking { repository.changeDate(weekly, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed")) }
        val changed = runBlocking { database.occurrences().every().single() }
        val later = changed.record.updatedAt + 1
        val cancelledElsewhere = CalendarRules.cancelled(changed).copy(record = fields(ID_1, updatedAt = later))
        val gone = event(weekly).copy(record = fields(ID_2, updatedAt = 2_000, deletedAt = 2_000), title = "Gone")

        assertEquals(BackupStep.Restored, restoreRows(gone, cancelledElsewhere))

        assertEquals("", event(ID_2).title)
        val lost = occurrence(changed.record.id)
        assertEquals("deleted at the time of the one that counts", later, lost.record.deletedAt)
        assertEquals("", lost.title)
    }

    @Test
    fun aSweepAfterARestoreThatTheStorageRefusesLosesNothingOfTheRestoreAndIsMendedAtTheNextStart() {
        aRestoreWhoseSweepIsRefused()
        services.start()
        eventually { event(ID_2).title == "" }
        assertEquals("Dentist", event(ID_1).title)
    }

    /** Which comes sooner than the next start, for who never closes Calendar. */
    @Test
    fun aSweepThatTheStorageRefusedAfterARestoreIsMendedAtTheEndOfTheNextUndoToo() {
        val another = add(standup)
        aRestoreWhoseSweepIsRefused()
        runBlocking { snackbars.offer(snackbars.leaveCount(), deleting = another) { repository.deleteEvent(another)?.let(CalendarMessage::Deleted) } }
        snackbars.endUndo()
        eventually { event(ID_2).title == "" }
        assertEquals("Dentist", event(ID_1).title)
    }

    /** Restores [ID_1], and [ID_2] deleted with its content, while the storage refuses the sweep. Then the storage takes every write again. */
    private fun aRestoreWhoseSweepIsRefused() {
        val row = event(add(dentist))
        runBlocking { checkNotNull(repository.deleteEvent(row.record.id)).let { repository.wipe(it) } }
        val alarms = device.waitingAlarms()
        // Only a change of a stored event is refused, so the restore goes through and its sweep does not.
        database.sql("CREATE TRIGGER no_update BEFORE UPDATE ON event BEGIN SELECT RAISE(ABORT, 'full'); END")

        val step = restoreRows(row.copy(record = fields(ID_1)), row.copy(record = fields(ID_2, updatedAt = 2_000, deletedAt = 2_000)))

        assertEquals("the records are written by then", BackupStep.Restored, step)
        assertEquals("Dentist", event(ID_2).title)
        assertEquals("the reminders follow all the same", (alarms + millisOf(LocalDateTime.parse("2026-11-16T13:45"))).sorted(), device.waitingAlarms())
        database.sql("DROP TRIGGER no_update")
    }

    /** What an **Undo** offers back stays, and comes back with it. */
    @Test
    fun aRestoreLeavesWhatAnOpenUndoOffersBack() {
        val id = add(dentist)
        runBlocking { snackbars.offer(snackbars.leaveCount(), deleting = id) { repository.deleteEvent(id)?.let(CalendarMessage::Deleted) } }
        other.add(standup)

        restoreTheOtherPhone()

        assertEquals("Dentist", event(id).title)
        assertAlarms("2026-11-16T13:45") // Of Standup alone, which starts at the same time.
        snackbars.undo()
        // The alarms follow the Undo on another thread.
        eventually { device.waitingAlarms().size == 2 }
        assertFalse(event(id).record.isDeleted)
    }

    // What follows a restore: the reminders.

    @Test
    fun rightAfterARestoreTheAlarmsOfWhatCameAreSet() {
        val weekly = other.add(newEvent("Standup", STANDUP, reminders = listOf(15, 1_440)))
        val moved = runBlocking {
            val to = Timing(timed(day("2026-11-20"), "10:00", "11:00"), repeat = null)
            other.repository.changeDate(weekly, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Moved", timing = to))
            other.database.occurrences().every().single().record.id
        }
        other.add(newEvent("No reminder", STANDUP))
        assertAlarms()

        restoreTheOtherPhone()

        // One alarm for each item: a day before Monday's has passed, and a day before Friday's comes.
        assertAlarms("2026-11-16T13:45", "2026-11-19T10:00")
        assertTrue("and the line about notifications knows it", services.reminders.anyToCome.value)
        fireTheAlarmAt("2026-11-16T13:45")
        assertEquals("Standup", device.shown(weekly)?.title)
        fireTheAlarmAt("2026-11-19T10:00")
        assertEquals("Moved", device.shown(moved)?.title)
    }

    /** Each item counts from the restore: what passed before does not show, however lately. */
    @Test
    fun aReminderThatPassedBeforeTheRestoreDoesNotShow() {
        val id = other.add(dentist)
        val weekly = other.add(standup)
        setClock("2026-11-16T13:50")

        restoreTheOtherPhone()

        assertEquals(0, device.shownCount())
        assertEquals("nothing is to come for the dentist", listOf(LocalDateTime.parse("2026-11-19T13:45")), device.waitingAlarms().map { localTimeOf(it) })
        // Nor after the next start, or once the clock moves on.
        setClock("2026-11-16T13:55")
        app.notify.sync()
        assertNull(device.shown(id))
        assertNull(device.shown(weekly))
    }

    /** As after hours with the phone off: the backup holds a newer edit of an event whose reminder is overdue here. */
    @Test
    fun aReminderThatIsOverdueHereDoesNotShowEitherOnceTheRestoreTookItsEvent() {
        val taken = add(dentist)
        val left = add(dentist)
        setClock("2026-11-16T13:50")
        val newer = event(taken).let { it.copy(record = it.record.copy(updatedAt = clock.nowMillis), title = "New title") }

        assertEquals(BackupStep.Restored, restoreRows(newer, event(left)))
        while (device.waitingAlarms().firstOrNull()?.let { it <= clock.nowMillis } == true) device.fireTheAlarm()

        assertNull(device.shown(taken))
        assertEquals("the one that was not taken shows late", "Dentist", device.shown(left)?.title)
    }

    /**
     * The same event on both phones, with the same reminders, and a newer
     * title in the backup. It is an item that the restore took, so it
     * counts anew here: its snooze ends and its notification goes, although
     * a new title alone would leave both (spec, "When it reminds", the
     * table).
     */
    @Test
    fun anEventThatTheRestoreTookLosesItsSnoozeAndItsNotification() {
        val snoozed = add(dentist)
        val showing = add(dentist)
        fireTheAlarmAt("2026-11-16T13:45")
        device.fireTheAlarm()
        device.press(snoozed, 0)
        assertNotNull(device.shown(showing))
        assertAlarms("2026-11-16T13:55")
        setClock("2026-11-16T13:46")
        val newer = listOf(snoozed, showing).map { id -> event(id).let { it.copy(record = it.record.copy(updatedAt = clock.nowMillis), title = "New title") } }

        assertEquals(BackupStep.Restored, restoreRows(*newer.toTypedArray()))

        assertEquals("New title", event(showing).title)
        assertNull(device.shown(showing))
        assertAlarms()
        setClock("2026-11-16T13:56")
        app.notify.sync()
        assertEquals("the reminder is dealt with", 0, device.shownCount())
    }

    /** docs/apps/calendar/spec.md, "Settings, pokes and the courier provider", point 2. */
    @Test
    fun aRestorePokesTheSyncAppOnceItsRecordsAreThere() {
        val here = event(add(dentist))
        runBlocking { services.sync.setOn(true) }
        assertEquals("When it was turned on", 1, syncApp.pokes.get())
        var storedAtThePoke = 0
        syncApp.beforePoke = { storedAtThePoke = runBlocking { database.events().every().size } }

        assertEquals(BackupStep.Restored, restoreRows(here.copy(record = here.record.copy(id = TestIdSource.idNumber(99)))))

        eventually { syncApp.pokes.get() == 2 }
        assertEquals(2, storedAtThePoke)
    }

    /** What the backup holds as it is here, or in an older form, goes on as it was. */
    @Test
    fun anEventThatTheRestoreDidNotTakeKeepsItsSnoozeAndItsNotification() {
        val snoozed = add(dentist)
        val showing = add(dentist)
        val older = add(dentist)
        assertEquals(BackupStep.Written(count = 3), write())
        setClock("2026-11-16T13:00")
        runBlocking { repository.changeEvent(older, EventEdit(wasAllDay = false, title = "Changed after the backup")) }
        fireTheAlarmAt("2026-11-16T13:45")
        repeat(2) { device.fireTheAlarm() }
        device.press(snoozed, 0)
        setClock("2026-11-16T13:46")

        assertEquals(BackupStep.Restored, restore())

        assertEquals("Dentist", device.shown(showing)?.title)
        assertEquals("Changed after the backup", device.shown(older)?.title)
        assertAlarms("2026-11-16T13:55")
        fireTheAlarmAt("2026-11-16T13:55")
        assertEquals("Dentist", device.shown(snoozed)?.title)
    }

    @Test
    fun whatTheBackupHoldsDeletedOrCancelledRemindsNoMore() {
        val gone = add(dentist)
        val weekly = add(standup)
        fireTheAlarmAt("2026-11-16T13:45")
        device.fireTheAlarm()
        assertEquals(2, device.shownCount())
        val deleted = CalendarRules.wiped(event(gone)).let { it.copy(record = it.record.copy(updatedAt = clock.nowMillis, deletedAt = clock.nowMillis)) }
        fun cancelled(id: String, day: String) = CalendarRules.cancelled(
            OccurrenceEntity(
                fields(id), 0, weekly, StoredDays.of(day(day)), cancelled = 1, "", "", "",
                allDay = 0, startDay = 0, startMinute = null, endDay = 0, endMinute = null, zone = "", remind1 = null, remind2 = null, remind3 = null,
            ),
        )

        assertEquals(BackupStep.Restored, restoreRows(deleted, cancelled(ID_1, "2026-11-16"), cancelled(ID_2, "2026-11-19")))

        assertEquals("both notifications go", 0, device.shownCount())
        assertAlarms("2026-11-30T13:45")
        assertFalse(gone in ReminderMemory.of(app).all())
    }

    /** With another timing in the backup, the old alarm goes and the new one comes. */
    @Test
    fun aNewTimingInTheBackupMovesTheAlarm() {
        val id = add(dentist)
        assertAlarms("2026-11-16T13:45")
        val moved = event(id).let { it.copy(record = it.record.copy(updatedAt = it.record.updatedAt + 1), startMinute = 1_020, endMinute = 1_080) }

        assertEquals(BackupStep.Restored, restoreRows(moved))

        assertAlarms("2026-11-16T16:45")
    }

    /** As with a full storage. The calendars come first, so what is written of them must go again. */
    @Test
    fun aRestoreThatTheStorageRefusesChangesNothingAndTheRemindersGoOn() {
        other.addCalendar("Work")
        other.add(standup)
        other.writeBackup(crypto, document)
        val mine = add(dentist)
        fireTheAlarmAt("2026-11-16T13:45")
        device.press(mine, 0)
        val before = database.everything()
        val remembered = ReminderMemory.of(app).all()
        database.refuseWritesTo("event")

        assertEquals(BackupStep.NoRoom, restore())
        assertEquals(before, database.everything())
        assertEquals(remembered, ReminderMemory.of(app).all())
        assertAlarms("2026-11-16T13:55")

        database.acceptWritesTo("event")
        assertEquals(BackupStep.Restored, restore())
        assertEquals(before + other.database.everything(), database.everything())
        assertAlarms("2026-11-16T13:55", "2026-11-19T13:45")
    }

    /**
     * A restore takes the turn of the snackbars first and that of the
     * reminders inside it, as an **Undo** does. The other way round, each
     * could hold what the other one waits for, and Calendar would hang.
     */
    @Test
    fun aRestoreThatWaitsForAnUndoDoesNotHoldTheReminders() {
        val mine = add(dentist)
        other.add(standup)
        other.writeBackup(crypto, document)
        val question = look() as BackupStep.Question
        val holds = CompletableDeferred<Unit>()
        val free = CompletableDeferred<Unit>()
        val elsewhere = CoroutineScope(Dispatchers.IO)
        elsewhere.launch {
            snackbars.inTurn {
                holds.complete(Unit)
                free.await()
            }
        }
        runBlocking { withTimeout(LONGEST_MILLIS) { holds.await() } }
        val restored = elsewhere.async { services.backups.restore(document, question) {} }
        stays { !restored.isCompleted }

        val alarm = elsewhere.async { services.reminders.alarms().map { it.id.value } }
        assertEquals("an alarm is dealt with meanwhile", listOf(mine), runBlocking { withTimeout(LONGEST_MILLIS) { alarm.await() } })
        free.complete(Unit)

        assertEquals(BackupStep.Restored, runBlocking { withTimeout(LONGEST_MILLIS) { restored.await() } })
        assertAlarms("2026-11-16T13:45", "2026-11-16T13:45")
    }

    private companion object {
        /** The name that Calendar suggests on the day of the tests. */
        const val NAME = "calendar-2026-11-16.shkbackup"
        val ID_1 = TestIdSource.idNumber(501)
        val ID_2 = TestIdSource.idNumber(502)
    }
}
