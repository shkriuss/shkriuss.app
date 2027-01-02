package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.room3.withReadTransaction
import androidx.room3.withWriteTransaction
import app.shkriuss.core.data.Clock
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.WriteAheadFile
import app.shkriuss.core.data.checkpoint
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.data.oweRewrite
import app.shkriuss.core.data.readEach
import app.shkriuss.core.data.startedAgain
import app.shkriuss.feature.calendar.data.CalendarDatabase
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * The calendars, events, single occurrences and settings of Calendar.
 * Every write goes through a `RecordWriter`, so it is stamped, gets a
 * change number and never removes a row (docs/architecture/data.md). Each
 * action is one transaction (docs/apps/calendar/spec.md, "Stopped between
 * two writes"), and never writes a value outside the limits
 * ([CalendarRules]).
 *
 * Once a write has begun, it runs to its end, also when its caller is
 * cancelled. A write the database refuses throws its
 * `android.database.SQLException`, and nothing of the action is written
 * (spec, "A write fails").
 *
 * After each write of Calendar's own that wrote, outside its transaction,
 * the reminders follow it ([ReminderFollower]). Then it calls [changed], so
 * that the Sync app can be poked (spec, "Settings, pokes and the courier
 * provider", point 2).
 */
class CalendarRepository(
    private val database: CalendarDatabase,
    clock: Clock,
    ids: IdSource,
    /** Where a checkpoint that could not finish is tried again, so that no caller waits for it. None: it waits for the next wipe or start. */
    background: CoroutineScope? = null,
    checkpoint: suspend () -> Boolean = { database.checkpoint() },
    wait: suspend (Long) -> Unit = { delay(it) },
    /** Follows each write of events and of single dates, before [changed] and before a checkpoint. */
    private val reminders: ReminderFollower = ReminderFollower.None,
    /** Called after each write of Calendar's own that wrote, outside its transaction. */
    private val changed: () -> Unit = {},
) {
    private val calendars = database.calendars()
    private val events = database.events()
    private val occurrences = database.occurrences()
    private val settings = database.settings()
    private val calendarWriter = RecordWriter(database, calendars, clock, ids)
    private val eventWriter = RecordWriter(database, events, clock, ids)
    private val occurrenceWriter = RecordWriter(database, occurrences, clock, ids)
    private val settingsWriter = RecordWriter(database, settings, clock, ids)

    /** Cuts the write-ahead file after each wipe and at every start: it holds what was wiped until then. */
    private val writeAhead = WriteAheadFile(background, checkpoint, wait)

    /** The failure of Room to start to watch the tables, once it happened: Calendar then cannot follow a write until it starts again ([startedAgain]). */
    private val cannotWatch = MutableStateFlow<SQLException?>(null)

    /**
     * What [read] gives, read again after each write to any of the four
     * tables. A read that fails gives its failure and is tried again until
     * it works ([readEach]). While a table cannot be read at all, the reads
     * start again too ([startedAgain]).
     *
     * It follows every table, also those that [read] does not need: so
     * Room starts to watch them all with the first screen, and a form or a
     * dialog that opens later cannot fail at that start.
     */
    private fun <T> reads(read: suspend () -> T): Flow<Result<T>> =
        database.invalidationTracker.createFlow(CalendarEntity.TABLE, EventEntity.TABLE, OccurrenceEntity.TABLE, SettingsEntity.TABLE)
            .readEach { read() }
            .startedAgain(cannotWatch) { settings.tryTables() }

    /**
     * Everything that can touch a day from [first] to [last] in any time
     * zone, all in one read transaction, and again after each write
     * ([reads]). So a write of several records, such as **Delete** of a
     * calendar, is seen whole.
     */
    fun records(first: LocalDate, last: LocalDate): Flow<Result<CalendarRecords>> {
        // An event's date in its own time zone and the phone's can differ (ADR 0055, "Consequences").
        val from = StoredDays.of(first.minusDays(Occurrences.DAYS_BETWEEN_ZONES))
        val to = StoredDays.of(last.plusDays(Occurrences.DAYS_BETWEEN_ZONES))
        return reads {
            database.withReadTransaction {
                CalendarRecords(
                    list = listNow(),
                    events = (events.liveOnceBetween(from, to) + events.liveRepeatingBetween(from, to)).map { it.toItem() },
                    changed = occurrences.changedBetween(from, to).map { it.occurrence.toItem(it.eventCalendarId) },
                    // An occurrence that touches these days can have started as many days before them as a repeating event is long.
                    daysOfTheirOwn = occurrences.daysOfTheirOwn(from - CalendarLimits.MOST_DAYS_OF_A_REPEAT.toInt(), to)
                        .groupBy({ it.eventId }, { StoredDays.dateOf(it.originalDay) })
                        .mapValues { (_, days) -> days.toSet() },
                )
            }
        }
    }

    /** The calendars and the groups that are shown, and again after each write ([reads]). */
    fun calendarList(): Flow<Result<CalendarList>> = reads { database.withReadTransaction { listNow() } }

    /**
     * What counts for [ref] now, and again after each write ([reads]). Null
     * once it is gone: the event is deleted, or the occurrence is cancelled
     * or no longer one. A sheet, a dialog or a form open on it then closes.
     */
    fun opened(ref: EventRef): Flow<Result<OpenedItem?>> = reads { findOpened(ref) }

    /** What counts for [ref] now, or null if it is gone. */
    suspend fun findOpened(ref: EventRef): OpenedItem? = database.withReadTransaction {
        val event = liveEvent(ref.eventId)?.toItem()
        val day = ref.originalDay ?: event?.timing?.span?.startDay ?: return@withReadTransaction null
        // An event that does not repeat, asked for as such, is itself, whatever records there are of its dates.
        val counting = if (ref.originalDay == null && event?.timing?.repeat == null) null else countingRecord(ref.eventId, day)
        val item = when {
            counting != null && counting.cancelled == 0 -> counting.toItem(event?.calendarId)
            event == null -> null
            // A cancelled record hides an occurrence of a repeating event, and nothing else.
            counting != null && event.timing.repeat != null -> null
            Repeats.isOriginalDay(event.timing, day) -> event
            else -> null
        }
        item?.let { OpenedItem(it, day, event, listNow().calendarOf(it)) }
    }

    /** The event [id] with all its dates, or null if it is deleted or not stored: what the form of all dates opens on. */
    suspend fun findEvent(id: String): Item? = liveEvent(id)?.toItem()

    /**
     * True while a form on [ref] can still be saved, and again after each
     * write ([reads]). False once the event is deleted, or the occurrence is
     * cancelled: the form closes (spec, "The event form", rule 13). An
     * occurrence that a new repeat leaves out stays: a Save then makes its
     * record all the same.
     */
    fun canBeSaved(ref: EventRef): Flow<Result<Boolean>> = reads {
        database.withReadTransaction {
            when (ref.originalDay?.let { countingRecord(ref.eventId, it) }?.cancelled) {
                null -> liveEvent(ref.eventId) != null
                0 -> true
                else -> false
            }
        }
    }

    /** False while [CalendarLimits.MOST_EVENTS] are kept: **Add an event** then opens no form. */
    suspend fun canAddAnEvent(): Boolean = events.liveCount() < CalendarLimits.MOST_EVENTS

    /** The `id`s of the events of the calendar [calendarId] that are not deleted: what the question before its **Delete** counts. */
    suspend fun eventIdsOf(calendarId: String): Set<String> = events.liveIdsOf(calendarId).toSet()

    /**
     * **New calendar**: adds a shown calendar, unless
     * [CalendarLimits.MOST_CALENDARS] are kept: then it adds none and
     * returns null.
     */
    suspend fun addCalendar(name: String, colour: CalendarColour): OwnCalendar? = writing {
        if (calendars.liveCount() >= CalendarLimits.MOST_CALENDARS) {
            null
        } else {
            calendarWriter.create { fields, number -> stored(CalendarEntity(fields, number, name, colour.code, shown = 1)) }.toCalendar()
        }
    }.also { if (it != null) changed() }

    /**
     * **Save** in the dialog of the calendar [id]: writes [name] and
     * [colour], each only if it is not null, so what did not change in the
     * dialog stays as it is stored now (spec, "The calendar dialog", rule 3).
     */
    suspend fun changeCalendar(id: String, name: String? = null, colour: CalendarColour? = null): Written =
        updateCalendar(id) { it.copy(name = name ?: it.name, colour = colour?.code ?: it.colour) }

    /** A press on the tick **Show** of the calendar [id]: shown becomes hidden, and hidden shown, as it is stored now. So each press counts. */
    suspend fun flipShown(id: String): Written = updateCalendar(id) { it.copy(shown = flag(it.shown == 0)) }

    private suspend fun updateCalendar(id: String, change: (CalendarEntity) -> CalendarEntity): Written = writing {
        val before = calendars.find(id)
        val after = calendarWriter.update(id) { stored(change(it)) }
        when {
            after == null -> Written.GONE
            after.changeNumber == before?.changeNumber -> Written.NOTHING
            else -> Written.WRITTEN
        }
    }.also { if (it == Written.WRITTEN) changed() }

    /**
     * A press on the tick **Show** of [group], as [flipShown]. The first
     * change makes the settings record, and every later one updates the
     * record in use (spec, "Table `settings`"). Without a record all three
     * are shown.
     */
    suspend fun flipShown(group: ShownGroup) {
        writing {
            val inUse = CalendarRules.settingsInUse(settings.live())
            if (inUse == null) {
                settingsWriter.create { fields, number -> stored(SettingsEntity(fields, number, 1, 1, 1).flipped(group)) }
            } else {
                settingsWriter.update(inUse.record.id) { stored(it.flipped(group)) }
            }
        }
        changed()
    }

    /**
     * **Delete** of the calendar [id]: marks it deleted, with the events in
     * [counted], which its question counted, that are still in it, and the
     * records of their changed occurrences (spec, "The calendar dialog",
     * rule 4). An event that sync brought into it meanwhile stays, and shows
     * in My calendar. Their content stays until the Undo ends. Null if the
     * calendar was deleted or not stored.
     */
    suspend fun deleteCalendar(id: String, counted: Set<String>): Undo? = writingItems({ it != null }) {
        calendarWriter.markDeleted(id)?.let { calendar ->
            Undo(
                Undo.Action.CALENDAR_DELETED,
                listOf(UndoStep.Deleted(UndoTable.CALENDAR, id, calendar.changeNumber)) +
                    events.liveIdsOf(id).filter { it in counted }.flatMap { deleteWithChangedDates(it) },
            )
        }
    }.also { if (it != null) changed() }

    /**
     * Adds [event], unless [CalendarLimits.MOST_EVENTS] are kept or its
     * repeat has no date to show ([Saved.NoDateLeft]). Its
     * calendar is written as the form chose it, also one that was deleted
     * in that moment: the event then shows in My calendar.
     */
    suspend fun addEvent(event: NewEvent): Saved = writingItems<Saved>({ it is Saved.Added }) {
        if (events.liveCount() >= CalendarLimits.MOST_EVENTS) {
            Saved.TooMany
        } else if (event.timing.repeat != null && Repeats.daysToShow(event.timing).none()) {
            Saved.NoDateLeft
        } else {
            val added = eventWriter.create { fields, number -> stored(event.toRow(fields, number)) }
            val list = listNow()
            val calendar = list.calendarOf(added.toItem())
            Saved.Added(hiddenIn = if (list.isShown(calendar)) null else calendar?.let(HiddenCalendar::Own) ?: HiddenCalendar.Mine)
        }
    }.also { if (it is Saved.Added) changed() }

    /**
     * **Save** of the event [id], of all its dates: changes what [edit]
     * says and keeps every other part as it is stored now (spec, "The event
     * form", rule 8).
     *
     * A new timing can leave out the original days of changed occurrences
     * (rule 9). With [agreed] null it then writes nothing and gives the
     * dates to ask about ([Saved.AsksFirst]). With the dates the user
     * agreed to, it deletes and wipes their records in the same
     * transaction, each only if it is as it was when the question was
     * asked. A cancelled record always stays. A new repeat with no date to
     * show is not written ([Saved.NoDateLeft], rule 14).
     */
    suspend fun changeEvent(id: String, edit: EventEdit, agreed: List<LeftOutDate>? = null): Saved {
        val saved = writingItems<Saved>({ it == Saved.Stored }) {
            val before = liveEvent(id) ?: return@writingItems Saved.Gone
            if (edit.changedElsewhere(before.timing.span)) return@writingItems Saved.ChangedElsewhere(before.timing, before.toItem().reminders)
            val after = stored(before.edited(edit))
            if (after == before) return@writingItems Saved.NoChange
            val newTiming = after.timing != before.timing
            if (newTiming && !hasADateToShow(after)) return@writingItems Saved.NoDateLeft
            val leftOut = if (newTiming) leftOutBy(after) else emptyList()
            if (leftOut.isNotEmpty() && agreed == null) return@writingItems Saved.AsksFirst(leftOut)
            eventWriter.update(id) { after }
            deleteForGood(leftOut, agreed.orEmpty())
            Saved.Stored
        }
        if (saved == Saved.Stored) {
            changed()
            if (!agreed.isNullOrEmpty()) checkpoint()
        }
        return saved
    }

    /**
     * **Save** of one occurrence, the one of the event [eventId] whose
     * original day is [day] (spec, "The event form", rule 11). If the
     * record that counts is a changed one, it changes that, as
     * [changeEvent] does. If the event does not repeat any more and [day]
     * is its one day, it changes the event: a record beside it would show
     * that day twice. Otherwise it makes a record with what the event has
     * now and [edit], unless [CalendarLimits.MOST_SINGLE_DATES] are kept.
     */
    suspend fun changeDate(eventId: String, day: LocalDate, edit: EventEdit): Saved = writingItems<Saved>({ it == Saved.Stored }) {
        val counting = countingRecord(eventId, day)
        if (counting != null && counting.cancelled == 0) return@writingItems changeRecord(counting, edit)
        val event = liveEvent(eventId)
        if (counting != null || event == null) return@writingItems Saved.Gone
        if (edit.changedElsewhere(event.timing.span)) return@writingItems Saved.ChangedElsewhere(Timing(event.spanOn(day), null), event.toItem().reminders)
        if (event.repeat == CalendarRules.ONCE && event.timing.span.startDay == day) return@writingItems changeRecord(event, edit)
        // With the fields of any record: only the content is compared.
        val asItIs = cancelledRecord(event.record, 0, eventId, day).asOccurrenceOf(event)
        when {
            asItIs.edited(edit) == asItIs -> Saved.NoChange
            occurrences.liveCountOfLiveEvents() >= CalendarLimits.MOST_SINGLE_DATES -> Saved.TooMany
            else -> {
                occurrenceWriter.create { fields, number -> stored(cancelledRecord(fields, number, eventId, day).asOccurrenceOf(event).edited(edit)) }
                Saved.Stored
            }
        }
    }.also { if (it == Saved.Stored) changed() }

    private suspend fun changeRecord(before: OccurrenceEntity, edit: EventEdit): Saved {
        val item = before.toItem(eventCalendarId = null)
        if (edit.changedElsewhere(item.timing.span)) return Saved.ChangedElsewhere(item.timing, item.reminders)
        val after = stored(before.edited(edit))
        if (after == before) return Saved.NoChange
        occurrenceWriter.update(before.record.id) { after }
        return Saved.Stored
    }

    private suspend fun changeRecord(before: EventEntity, edit: EventEdit): Saved {
        val after = stored(before.edited(edit))
        if (after == before) return Saved.NoChange
        eventWriter.update(before.record.id) { after }
        return Saved.Stored
    }

    /**
     * **Delete** of an event that does not repeat, or of all dates: marks
     * the event [id] deleted, with the records of its changed occurrences,
     * in one transaction. Cancelled records stay: if a later edit on
     * another phone brings the event back, the dates that were deleted stay
     * away (spec, "One occurrence alone", point 5). Their content stays
     * until the Undo ends. Null if it was deleted or not stored.
     */
    suspend fun deleteEvent(id: String): Undo? = writingItems({ it != null }) {
        deleteWithChangedDates(id).takeIf { it.isNotEmpty() }?.let { Undo(Undo.Action.EVENT_DELETED, it) }
    }.also { if (it != null) changed() }

    /**
     * **Delete** of only one date: the occurrence of the event [eventId]
     * whose original day is [day] (spec, "One occurrence alone", point 6).
     *
     * - A changed occurrence whose event is not here: its records are
     *   marked deleted, "Event deleted".
     * - If nothing of the event would be left to show, the event is deleted
     *   instead, with its changed occurrences, "Event deleted".
     * - Otherwise its record becomes cancelled, which clears its words in
     *   the same write, or a cancelled record is made, "Date deleted". What
     *   the record held is only in the [Undo] then, in memory.
     */
    suspend fun deleteDate(eventId: String, day: LocalDate): DateDelete = writingItems<DateDelete>({ it is DateDelete.Deleted }) {
        val counting = countingRecord(eventId, day)
        val changedOne = counting?.takeIf { it.cancelled == 0 }
        val event = liveEvent(eventId)
        when {
            event == null -> deletedOrGone(Undo.Action.EVENT_DELETED, if (changedOne == null) emptyList() else deleteChanged(occurrences.allOf(eventId, StoredDays.of(day))))
            changedOne == null && !Repeats.isOriginalDay(event.timing, day) -> DateDelete.Gone
            changedOne == null && counting != null && event.repeat != CalendarRules.ONCE -> DateDelete.Gone
            !isAnythingLeft(event, without = day, isChanged = changedOne != null) -> deletedOrGone(Undo.Action.EVENT_DELETED, deleteWithChangedDates(eventId))
            changedOne != null -> {
                // Not a wipe, so nothing else notes that words were cleared.
                database.oweRewrite()
                val cancelled = checkNotNull(occurrenceWriter.update(changedOne.record.id) { stored(CalendarRules.cancelled(it)) })
                deletedOrGone(Undo.Action.DATE_DELETED, listOf(UndoStep.Cancelled(cancelled.record.id, cancelled.changeNumber, before = changedOne)))
            }
            occurrences.liveCountOfLiveEvents() >= CalendarLimits.MOST_SINGLE_DATES -> DateDelete.TooMany
            else -> {
                val made = occurrenceWriter.create { fields, number -> stored(cancelledRecord(fields, number, eventId, day)) }
                deletedOrGone(Undo.Action.DATE_DELETED, listOf(UndoStep.Made(made.record.id, made.changeNumber)))
            }
        }
    }.also { if (it is DateDelete.Deleted) changed() }

    private fun deletedOrGone(action: Undo.Action, steps: List<UndoStep>): DateDelete =
        if (steps.isEmpty()) DateDelete.Gone else DateDelete.Deleted(Undo(action, steps))

    /**
     * True if something of [event] still shows once its occurrence
     * [without] is deleted, [isChanged] if that one has a record of its
     * own: another changed occurrence, or another original day that has no
     * record, up to the last day that Calendar shows.
     */
    private suspend fun isAnythingLeft(event: EventEntity, without: LocalDate, isChanged: Boolean): Boolean {
        val timing = event.timing
        // An event that does not repeat is itself. Only a changed occurrence can go from beside it.
        if (timing.repeat == null) return isChanged
        val records = occurrences.liveOf(event.record.id).groupBy { StoredDays.dateOf(it.originalDay) }
        return records.any { (day, ofOneDay) -> day != without && CalendarRules.theOneThatCounts(ofOneDay)?.cancelled == 0 } ||
            Repeats.daysToShow(timing).any { it != without && it !in records }
    }

    /** True if [event], or a changed occurrence on one of its original days, shows on some day. Only the cancelled ones do not. */
    private suspend fun hasADateToShow(event: EventEntity): Boolean {
        if (event.repeat == CalendarRules.ONCE) return true
        val records = occurrences.liveOf(event.record.id).groupBy { StoredDays.dateOf(it.originalDay) }
        return Repeats.daysToShow(event.timing).any { CalendarRules.theOneThatCounts(records[it].orEmpty())?.cancelled != 1 }
    }

    /**
     * **Undo**. It acts only on the records of [undo] whose change number is
     * still the one the action gave them, in one transaction: a deleted one
     * comes back, a cancelled occurrence gets back what it held, and a
     * cancelled record that the delete made is deleted and wiped. Undo may
     * bring a count past its limit. True if it wrote anything.
     *
     * What comes back reminds from now on. That is written first (spec,
     * "Stopped between two writes").
     */
    suspend fun undo(undo: Undo): Boolean = writingItems({ it }, comingBack = { comingBackWith(undo) }) {
        undo.steps.count { step ->
            when (step) {
                is UndoStep.Deleted -> step.comesBack && isAsTheActionLeftIt(step) && restore(step)
                is UndoStep.Cancelled -> isAsTheActionLeftIt(step) && occurrenceWriter.update(step.id) { it.withContentOf(step.before) } != null
                is UndoStep.Made -> isAsTheActionLeftIt(step) &&
                    occurrenceWriter.markDeleted(step.id) != null &&
                    occurrenceWriter.wipe(step.id, CalendarRules::wiped) != null
            }
        } > 0
    }.also { if (it) changed() }

    /**
     * Wipes the records of [undo] that are still deleted, as its action
     * left them, in one transaction, once its Undo has ended (spec,
     * "Deleting and the wipe", point 3). A record that changed since, such
     * as one brought back and deleted again, is left to its own Undo, or to
     * the sweep at the next start. Then the write-ahead file is
     * checkpointed, also for a date that was cancelled: its old words leave
     * that file too (point 2). A wipe or a checkpoint that fails is tried
     * again at the next end of an Undo or the next start.
     *
     * [whenWiped] runs last in the transaction: from then on no Undo can
     * bring the records back.
     */
    suspend fun wipe(undo: Undo, whenWiped: () -> Unit = {}) {
        val wiped = writing {
            undo.steps.filterIsInstance<UndoStep.Deleted>().count { isAsTheActionLeftIt(it) && wipe(it.table, it.id) }.also { whenWiped() }
        }
        // The deletions wait on this phone until they are wiped: now they can go.
        if (wiped > 0) changed()
        checkpoint()
    }

    /**
     * Wipes every deleted record that is not wiped yet, and deletes the
     * changed occurrences that lost ([deleteLost]), but leaves alone the
     * records of an Undo that is still open, [openUndo], in one
     * transaction. Then it checkpoints the write-ahead file (spec, "Deleting
     * and the wipe", points 4 and 6). It runs at every start, before a
     * backup and after a restore, so a stop before a wipe or its checkpoint
     * is mended. Returns false if the checkpoint could not finish now. If
     * the database refuses the wipe, it still checkpoints, then throws the
     * refusal.
     */
    suspend fun sweep(openUndo: Set<String> = emptySet()): Boolean {
        val wrote = try {
            writing {
                val lost = deleteLostNow(openUndo)
                lost + calendars.deletedNotWipedIds().count { it !in openUndo && wipe(UndoTable.CALENDAR, it) } +
                    events.deletedNotWipedIds().count { it !in openUndo && wipe(UndoTable.EVENT, it) } +
                    occurrences.deletedNotWipedIds().count { it !in openUndo && wipe(UndoTable.OCCURRENCE, it) }
            }
        } catch (refused: SQLException) {
            // The content of an earlier wipe may still be in the write-ahead file.
            checkpoint()
            throw refused
        }
        if (wrote > 0) changed()
        return checkpoint()
    }

    /**
     * Deletes and wipes each changed occurrence that lost: another phone
     * made a record for the same occurrence, and that one is newer and
     * counts (spec, "Deleting and the wipe", point 6). It gets the
     * `updatedAt` of the one that counts, so every phone that has both
     * writes the same record, and a later edit of the lost one still wins
     * (ADR 0046). One whose occurrence an open Undo, [openUndo], is about
     * waits. It runs after a page of sync and when an Undo ended; the sweep
     * does the same.
     */
    suspend fun deleteLost(openUndo: Set<String> = emptySet()) {
        if (writing { deleteLostNow(openUndo) } == 0) return
        changed()
        checkpoint()
    }

    private suspend fun deleteLostNow(openUndo: Set<String>): Int = occurrences.lost().count { lost ->
        val records = occurrences.allOf(lost.eventId, lost.originalDay)
        val counting = CalendarRules.theOneThatCounts(records)
        counting != null && records.none { it.record.id in openUndo } &&
            occurrenceWriter.deleteAndWipeAt(lost.record.id, counting.record.updatedAt, CalendarRules::wiped) != null
    }

    /**
     * After a page of sync that took a deletion, or a cancelled date in
     * place of a changed one: those words are gone from the tables, so the
     * write-ahead file is checkpointed, as after every wipe (spec,
     * "Deleting and the wipe", point 4). It pokes nothing: sync wrote, not
     * Calendar. False if the checkpoint could not finish now: it is tried
     * again as after a wipe.
     */
    internal suspend fun checkpointAfterSync(): Boolean = checkpoint()

    private suspend fun checkpoint(): Boolean = withContext(NonCancellable) { writeAhead.checkpointOrRetry() }

    /** The items that [undo] brings back, as they are then. For an event of which only one date comes back, not the event. */
    private suspend fun comingBackWith(undo: Undo): List<Item> = database.withReadTransaction {
        undo.steps.filter { isAsTheActionLeftIt(it) }.mapNotNull { step ->
            when (step) {
                is UndoStep.Deleted -> when {
                    !step.comesBack || step.table == UndoTable.CALENDAR -> null
                    step.table == UndoTable.EVENT -> events.find(step.id)?.toItem()
                    else -> occurrences.find(step.id)?.toItem(eventCalendarId = null)
                }
                is UndoStep.Cancelled -> step.before.toItem(eventCalendarId = null)
                is UndoStep.Made -> null
            }
        }
    }

    /** Runs [write] in one write transaction, to its end also when the caller is cancelled. */
    private suspend fun <T> writing(write: suspend () -> T): T = withContext(NonCancellable) { database.withWriteTransaction<T> { write() } }

    /** As [writing], for a write of events or of single dates: the reminders follow it once it is done ([ReminderFollower.following]). */
    private suspend fun <T> writingItems(wrote: (T) -> Boolean, comingBack: suspend () -> List<Item> = { emptyList() }, write: suspend () -> T): T =
        withContext(NonCancellable) { reminders.following(wrote, comingBack) { writing(write) } }

    private suspend fun listNow(): CalendarList =
        CalendarList(calendars.live().map { it.toCalendar() }, CalendarRules.settingsInUse(settings.live()).groups())

    private suspend fun liveEvent(id: String): EventEntity? = events.find(id)?.takeUnless { it.record.isDeleted }

    private suspend fun countingRecord(eventId: String, day: LocalDate): OccurrenceEntity? =
        CalendarRules.theOneThatCounts(occurrences.allOf(eventId, StoredDays.of(day)))

    /** Marks the event [id] and its changed occurrences deleted. Nothing if the event was deleted or not stored. */
    private suspend fun deleteWithChangedDates(id: String): List<UndoStep> {
        val event = eventWriter.markDeleted(id) ?: return emptyList()
        return listOf(UndoStep.Deleted(UndoTable.EVENT, id, event.changeNumber)) +
            occurrences.liveOf(id).groupBy { it.originalDay }.values.flatMap { deleteChanged(it) }
    }

    /** Marks the changed ones of [records], all of one occurrence, deleted. Only the one that counts comes back with an Undo. */
    private suspend fun deleteChanged(records: List<OccurrenceEntity>): List<UndoStep> {
        val counting = CalendarRules.theOneThatCounts(records)
        return records.filter { it.cancelled == 0 }.mapNotNull { row ->
            occurrenceWriter.markDeleted(row.record.id)?.let { UndoStep.Deleted(UndoTable.OCCURRENCE, row.record.id, it.changeNumber, comesBack = row == counting) }
        }
    }

    /** The changed occurrences of [event] whose original day its timing leaves out, by their original day. */
    private suspend fun leftOutBy(event: EventEntity): List<LeftOutDate> = occurrences.liveOf(event.record.id)
        .groupBy { it.originalDay }
        .toSortedMap()
        .values
        .mapNotNull { records ->
            val counting = CalendarRules.theOneThatCounts(records)?.takeIf { it.cancelled == 0 } ?: return@mapNotNull null
            // With no repeat there is no occurrence left to change alone.
            val isLeftOut = event.repeat == CalendarRules.ONCE || !Repeats.isOriginalDay(event.timing, StoredDays.dateOf(counting.originalDay))
            if (isLeftOut) LeftOutDate(counting.toItem(event.calendarId), records.filter { it.cancelled == 0 }.associate { it.record.id to it.changeNumber }) else null
        }

    /** Deletes and wipes the records of [leftOut] that are in [agreed], as they were then. */
    private suspend fun deleteForGood(leftOut: List<LeftOutDate>, agreed: List<LeftOutDate>) {
        val asAgreed = agreed.flatMap { it.records.entries }.associate { it.toPair() }
        leftOut.flatMap { it.records.entries }.filter { (id, changeNumber) -> asAgreed[id] == changeNumber }.forEach { (id, _) ->
            occurrenceWriter.markDeleted(id)
            occurrenceWriter.wipe(id, CalendarRules::wiped)
        }
    }

    private suspend fun isAsTheActionLeftIt(step: UndoStep): Boolean {
        val table = if (step is UndoStep.Deleted) step.table else UndoTable.OCCURRENCE
        return when (table) {
            UndoTable.CALENDAR -> calendars.find(step.id)?.changeNumber
            UndoTable.EVENT -> events.find(step.id)?.changeNumber
            UndoTable.OCCURRENCE -> occurrences.find(step.id)?.changeNumber
        } == step.changeNumber
    }

    private suspend fun restore(step: UndoStep.Deleted): Boolean = when (step.table) {
        UndoTable.CALENDAR -> calendarWriter.restore(step.id)
        UndoTable.EVENT -> eventWriter.restore(step.id)
        UndoTable.OCCURRENCE -> occurrenceWriter.restore(step.id)
    } != null

    private suspend fun wipe(table: UndoTable, id: String): Boolean = when (table) {
        UndoTable.CALENDAR -> calendarWriter.wipe(id, CalendarRules::wiped)
        UndoTable.EVENT -> eventWriter.wipe(id, CalendarRules::wiped)
        UndoTable.OCCURRENCE -> occurrenceWriter.wipe(id, CalendarRules::wiped)
    } != null

    private companion object {
        fun flag(on: Boolean): Int = if (on) 1 else 0

        /** The groups that the settings record in use shows. With none, all. */
        fun SettingsEntity?.groups(): ShownGroups =
            if (this == null) ShownGroups() else ShownGroups(mine = showMine != 0, holidays = showHolidays != 0, feasts = showFeasts != 0)

        fun SettingsEntity.flipped(group: ShownGroup): SettingsEntity = when (group) {
            ShownGroup.MINE -> copy(showMine = flag(showMine == 0))
            ShownGroup.HOLIDAYS -> copy(showHolidays = flag(showHolidays == 0))
            ShownGroup.FEASTS -> copy(showFeasts = flag(showFeasts == 0))
        }

        /**
         * True if the stored [span] became all day, or no longer all day,
         * since the form opened, and this edit has the timing or the
         * reminders but not both: together they would join two kinds that
         * the form never showed together (spec, "The event form", rule 8).
         */
        fun EventEdit.changedElsewhere(span: Span): Boolean = span.allDay != wasAllDay && (timing == null) != (reminders == null)

        /** When this event takes place on its original day [day]. */
        fun EventEntity.spanOn(day: LocalDate): Span = timing.span.startingOn(day)

        /** A cancelled record of one occurrence: it holds nothing but which one it is. */
        fun cancelledRecord(fields: RecordFields, changeNumber: Long, eventId: String, day: LocalDate): OccurrenceEntity = OccurrenceEntity(
            record = fields,
            changeNumber = changeNumber,
            eventId = eventId,
            originalDay = StoredDays.of(day),
            cancelled = 1,
            title = "",
            place = "",
            note = "",
            allDay = 0,
            startDay = 0,
            startMinute = null,
            endDay = 0,
            endMinute = null,
            zone = "",
            remind1 = null,
            remind2 = null,
            remind3 = null,
        )

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: CalendarEntity): CalendarEntity = row.also { require(CalendarRules.isStored(it)) { "A calendar outside its limits" } }

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: EventEntity): EventEntity = row.also { require(CalendarRules.isStored(it)) { "An event outside its limits" } }

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: OccurrenceEntity): OccurrenceEntity = row.also { require(CalendarRules.isStored(it)) { "An occurrence outside its limits" } }

        /** [row], checked against the limits: the repository never writes a value outside them. */
        fun stored(row: SettingsEntity): SettingsEntity = row.also { require(CalendarRules.isStored(it)) { "A settings record outside its limits" } }
    }
}
