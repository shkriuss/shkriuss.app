package app.shkriuss.feature.calendar

import androidx.lifecycle.ViewModel
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * What the ViewModels of one test work on: a database in memory, the
 * repository on it, the snackbars, and a clock at the time of the spec's
 * examples that moves only when the test reads it again (`now.check()`).
 * A second phone needs other [ids]: two [TestIdSource] give the same ones.
 * Call [close] at the end of the test.
 */
internal class CalendarParts(val ids: IdSource = TestIdSource()) {
    val clock: TestClock = clockAt()

    /** The phone's time zone. */
    var zone: ZoneId = TBILISI
    val database: CalendarDatabase = memoryDatabase()
    val repository: CalendarRepository = CalendarRepository(database, clock, ids, checkpoint = { true })
    val work: CoroutineContext = Dispatchers.Unconfined
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + work)
    val snackbars: CalendarSnackbars = CalendarSnackbars(repository, scope, work)
    val now: CalendarNow = CalendarNow(clock, scope, { zone }) { awaitCancellation() }
    val chosenDay: ChosenDay = ChosenDay(now)
    private val models = StartedModels()

    fun month(locale: Locale = Locale.UK): MonthViewModel = started(MonthViewModel(repository, chosenDay, now, work) { locale })

    fun upcoming(): UpcomingViewModel = started(UpcomingViewModel(repository, now, work))

    fun form(): EventFormViewModel = started(EventFormViewModel(repository, snackbars, now, work) { Locale.UK })

    fun sheet(openForm: (FormTarget) -> Unit = {}): EventSheetViewModel = started(EventSheetViewModel(repository, snackbars, now, openForm, deletes = scope, work))

    fun settings(): SettingsViewModel = started(SettingsViewModel(repository, snackbars, now, work) { Locale.UK })

    fun dialog(): CalendarDialogViewModel = started(CalendarDialogViewModel(repository, snackbars, deletes = scope, work))

    fun <T : ViewModel> started(model: T): T = models.started(model)

    /** Adds [event] and returns its `id`. */
    fun add(event: NewEvent): String = runBlocking {
        val before = database.events().every().map { it.record.id }
        check(repository.addEvent(event) is Saved.Added)
        database.events().every().map { it.record.id }.single { it !in before }
    }

    fun addStandup(calendarId: String = MY_CALENDAR): String = add(newEvent("Standup", STANDUP, calendarId, place = "Room 2", reminders = listOf(15)))

    fun addCalendar(name: String, colour: CalendarColour = CalendarColour.BLUE): OwnCalendar = runBlocking { checkNotNull(repository.addCalendar(name, colour)) }

    /** The event [id] as it is stored, or null once it is deleted. */
    fun event(id: String): Item? = runBlocking { repository.findEvent(id) }

    /** What counts for one date, or null. */
    fun opened(eventId: String, originalDay: String?): OpenedItem? = runBlocking { repository.findOpened(EventRef(eventId, originalDay?.let(::day))) }

    /** Runs [press] while another write has its turn, so that what [press] starts waits. Then the turn is free. */
    fun whileAnotherWriteHasItsTurn(press: () -> Unit) {
        val free = CompletableDeferred<Unit>()
        scope.launch { snackbars.inTurn { free.await() } }
        press()
        free.complete(Unit)
    }

    fun close() {
        models.end()
        scope.cancel()
        database.close()
    }
}
