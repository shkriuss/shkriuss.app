package app.shkriuss.feature.calendar

import android.content.Context
import android.content.Intent
import app.shkriuss.core.notify.Alarm
import app.shkriuss.core.notify.AlarmHandler
import app.shkriuss.core.notify.AlarmId
import app.shkriuss.core.notify.AlarmSource
import app.shkriuss.core.notify.ButtonHandler
import app.shkriuss.core.notify.ButtonPress
import app.shkriuss.core.notify.ChannelImportance
import app.shkriuss.core.notify.Notifications
import app.shkriuss.core.notify.Notify
import app.shkriuss.core.notify.NotifyChannel
import app.shkriuss.core.notify.OnScreen
import app.shkriuss.core.notify.PermissionQuestion
import app.shkriuss.core.notify.ShkNotification
import app.shkriuss.core.notify.ShkNotificationButton
import app.shkriuss.core.notify.ShownReview
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Follows each write of events and of single dates on this phone
 * ([CalendarRepository]). After it, what this phone remembers of them, their
 * notifications and the alarms fit them again (docs/apps/calendar/spec.md,
 * "When it reminds", the table of changes).
 */
interface ReminderFollower {
    /**
     * Runs [write], with no alarm, press or start of the reminders in the
     * middle of it, and follows it if it [wrote] or failed. What it adds or
     * changes counts from the moment this was called.
     *
     * [comingBack] are the items that an **Undo** is about to bring back.
     * From when they count is written before [write], so that a stop after it
     * leaves nothing to do (spec, "Stopped between two writes").
     */
    suspend fun <T> following(wrote: (T) -> Boolean, comingBack: suspend () -> List<Item> = { emptyList() }, write: suspend () -> T): T

    /**
     * Runs [restore], a restore and the sweep after it, as [following] runs
     * a write, and follows it. It gives the timing key ([Item.timingKey]) of
     * each item with a reminder that it took, by `id`. Each of them counts
     * from the moment [restore] is done, also one that was here before with
     * the same timing: its snooze ends, its notification goes, and a
     * reminder that passed before then does not show (spec, "Backup
     * contents", point 3).
     */
    suspend fun followingARestore(restore: suspend () -> Map<String, String>)

    /**
     * Follows a page of sync that is written. Each of the items that [came]
     * counts from the moment this was called, also one that was here before
     * with the same timing: its snooze ends, and its notification goes
     * (spec, "Every phone reminds"). One that is not stored as it came any
     * more, or that a write on this phone moved since, is left alone. The
     * alarms and everything else follow by themselves, as after any write.
     *
     * It throws if the database cannot be read now. Nothing of [came] is
     * followed then, and the caller gives them again.
     */
    suspend fun followingAPage(came: List<ItemFromSync>)

    /** A phone without reminders, as in tests of the records alone. */
    object None : ReminderFollower {
        override suspend fun <T> following(wrote: (T) -> Boolean, comingBack: suspend () -> List<Item>, write: suspend () -> T): T = write()

        override suspend fun followingARestore(restore: suspend () -> Map<String, String>) {
            restore()
        }

        override suspend fun followingAPage(came: List<ItemFromSync>) = Unit
    }
}

/**
 * An item that a page of sync brought to this phone: new, back after a
 * delete, with another timing or other reminders, or a changed occurrence
 * that counts now in place of another record (docs/apps/calendar/spec.md,
 * "Every phone reminds"). It has at least one reminder.
 */
class ItemFromSync(
    /** The `id` of the event or of the changed occurrence. */
    val id: String,
    /** The timing key it came with ([Item.timingKey]). */
    val timingKey: String,
    /** The `updatedAt` it came with. */
    val updatedAt: Long,
    /** When sync took it, on this phone's clock. */
    val takenAt: Long,
)

/**
 * The reminders of the events and of the changed occurrences
 * (docs/apps/calendar/spec.md, "Reminders"). It names their alarms to
 * `core/notify`, shows the notification when one fires, takes the press of
 * **Snooze 10 min**, and removes at each start what no longer fits. When
 * something shows is the rule of [RemindingItem]; what was dealt with and
 * what is on screen is in [ReminderMemory], on this phone alone.
 *
 * The database is the truth. [follow] is the one place that brings the
 * memory and the notifications in line with it: after each write
 * ([ReminderFollower]), after each alarm, at every start, and when the
 * clock or the time zone changes. So a stop between a write and its alarms
 * needs no repair of its own.
 *
 * `core/notify` calls [alarms], [onAlarm], [onButton] and [review] on its
 * one worker thread, and the repository calls [following] on any other. All
 * of them take turns, so none sees half of what another writes. A tap does
 * not wait for them ([occurrenceOf]).
 */
class EventReminders internal constructor(
    private val context: Context,
    private val reads: ReminderReads,
    private val memory: ReminderMemory,
    private val now: () -> CalendarClock,
    /** Opens Calendar anew. The `id` of the item goes with it, and no text. */
    private val open: Intent,
    /** The app's one `Notify`, which is made with this. */
    private val notify: () -> Notify,
) : AlarmSource, AlarmHandler, ButtonHandler, ShownReview, ReminderFollower {
    /** Who has it may use [memory] and [newOnesCountFrom]. Nobody asks `core/notify` for a sync while holding it. */
    private val turns = Mutex()

    /**
     * From when an item counts that this phone remembers nothing of, or null
     * for now: from when the first write began that [follow] has not come to
     * yet. So a reminder that comes due while its event is being saved
     * shows, also if the database could not be read right after.
     *
     * At a start it is a moment before it. Android may have started Calendar
     * for the very reminder of an item whose values the disk refused.
     */
    private var newOnesCountFrom: Long? = now().millis - A_MINUTE

    /**
     * What this phone remembered when Calendar started. Null until [follow]
     * writes for the first time: [memory] still holds it then. `core/notify`
     * can ask for the alarms before the [review] of the start, which has to
     * know what the disk held.
     */
    private var rememberedAtTheStart: Map<String, Remembered>? = null

    /**
     * True once the [review] of the start has begun. Until then [follow]
     * removes no notification: it knows only that an item shows something,
     * not of which time, so it could remove one that the review keeps.
     */
    private var isReviewed = false

    private val toCome = MutableStateFlow(false)

    /** True while a reminder is to come. Month and Upcoming then say so if notifications cannot show. */
    val anyToCome: StateFlow<Boolean> = toCome.asStateFlow()

    override suspend fun <T> following(wrote: (T) -> Boolean, comingBack: suspend () -> List<Item>, write: suspend () -> T): T {
        // Before the turn, which it may have to wait for.
        val began = now().millis
        var follows = true
        try {
            return turns.withLock {
                followTheWritesBefore()
                val before = newOnesCountFrom
                newOnesCountFrom = minOf(before ?: began, began)
                countFrom(began, comingBack())
                write().also {
                    follows = wrote(it)
                    if (!follows) newOnesCountFrom = before
                }
            }
        } finally {
            if (follows) notify().sync()
        }
    }

    override suspend fun followingARestore(restore: suspend () -> Map<String, String>) =
        following(wrote = { _: Unit -> true }) { countAnew(restore()) }

    override suspend fun followingAPage(came: List<ItemFromSync>) {
        val began = now().millis
        if (came.isNotEmpty()) {
            turns.withLock {
                val remembered = memory.all()
                val stillAsTheyCame = reads.storedAsTheyCame(came).filterNot { isMovedSince(it, remembered[it.id]) }
                settle(remembered, stillAsTheyCame.associate { it.id to Remembered(it.timingKey, mark = began) })
            }
        }
        notify().sync()
    }

    /**
     * True if something that came after the page counts for [item] already: an
     * **Undo**, a restore, a timing that was changed and changed back, a
     * reminder that showed, or a press of **Snooze 10 min**. Each of them
     * counts from its own moment.
     */
    private fun isMovedSince(item: ItemFromSync, remembered: Remembered?): Boolean {
        if (remembered?.writtenFor != item.timingKey) return false
        val snoozedAt = remembered.snoozedUntil?.let { it - SNOOZE_MINUTES * A_MINUTE }
        return listOfNotNull(remembered.mark, snoozedAt).any { it >= item.takenAt }
    }

    /** Each of the items [taken] counts from now, also one that this phone does not remember. [follow] drops the values that are not needed. */
    private fun countAnew(taken: Map<String, String>) {
        val clock = now()
        settle(memory.all(), taken.mapValues { (_, timingKey) -> Remembered(timingKey, mark = clock.millis) })
    }

    /**
     * Follows the last write now if the thread of `core/notify` has not come
     * to it yet, so that what the next one adds does not count from the
     * moment of the last. If the database cannot be read, both count from
     * the earlier moment: that can show a reminder too many, but loses none.
     */
    private suspend fun followTheWritesBefore() {
        if (newOnesCountFrom == null) return
        try {
            follow()
        } catch (stopped: CancellationException) {
            throw stopped
        } catch (_: Exception) {
            // The sync after this write tries again, and core/notify says so if it cannot.
        }
    }

    /** The items that come back count from [began]. Their snooze ends and their notification goes, also if nothing has followed their delete yet. */
    private fun countFrom(began: Long, comingBack: List<Item>) {
        if (comingBack.isEmpty()) return
        settle(memory.all(), comingBack.filter { it.reminders.isNotEmpty() }.associate { it.id to Remembered(it.timingKey, mark = began) })
    }

    /** Writes what changes from [before] to [after], and, if it [removes], the notification of each item that shows none any more goes. */
    private fun settle(before: Map<String, Remembered>, after: Map<String, Remembered?>, removes: Boolean = true) {
        memory.keep(after.filter { (id, item) -> item != before[id] })
        if (!removes) return
        for ((id, item) in after) {
            if (before[id]?.showing != null && item?.showing == null) notify().notifications.cancel(id)
        }
    }

    private fun <T> inTurn(work: suspend () -> T): T = runBlocking { turns.withLock { work() } }

    override fun alarms(): List<Alarm> = inTurn { follow() }

    /**
     * One alarm for each item that has something to come, or something due
     * that did not show yet. On the way it writes what this phone remembers
     * of the items that are new, changed or gone, and removes the
     * notifications that no longer fit, once the start was [isReviewed].
     */
    private suspend fun follow(): List<Alarm> {
        val clock = now()
        val remembered = memory.all()
        if (rememberedAtTheStart == null) rememberedAtTheStart = remembered
        val items = reads.all(clock.local.toLocalDate(), remembered.keys)

        val alarms = ArrayList<Alarm>()
        val after = LinkedHashMap<String, Remembered?>()
        for ((id, item) in items) {
            val counting = countingFor(item, remembered[id], clock)
            val next = item.next(counting.mark, counting.snooze, clock)
            if (next != null) alarms += Alarm(AlarmId(id), next.atMillis)
            val isNeeded = next != null || counting.showing != null || couldRemindAgain(item, clock)
            after[id] = if (isNeeded) counting.asRemembered(item) else null
        }
        remembered.keys.filter { it !in items }.forEach { after[it] = null }
        settle(remembered, after, removes = isReviewed)

        newOnesCountFrom = null
        toCome.value = alarms.isNotEmpty()
        return alarms
    }

    /**
     * True while [item], with nothing remembered of it, could show what is
     * dealt with, or lose what is not: a start within a minute counts it
     * from before a reminder of this minute, and an **Undo** can bring back
     * a date that is to come or came due in this moment.
     */
    private fun couldRemindAgain(item: RemindingItem, clock: CalendarClock): Boolean =
        item.firstOfAnyDate(after = clock.millis - A_MINUTE, clock.zone) != null

    /**
     * The alarm of an item fired (docs/apps/reminders/spec.md, "The rule",
     * the three steps and their cases). An error of the database or of the
     * notification goes on to `core/notify`, which shows its notice in
     * place of the reminder.
     */
    override fun onAlarm(alarm: Alarm, notifications: Notifications) = inTurn {
        val id = alarm.id.value
        val clock = now()
        // The clock was set back in this moment: the alarm is set again.
        if (alarm.atMillis > clock.millis) return@inTurn
        val item = try {
            reads.find(id)
        } catch (failure: Exception) {
            // The time counts as dealt with, also for an item that nothing is remembered of: core/notify had this alarm, and
            // never sets it again while it is named. The notice is what shows now. With no timing key nobody can tell what it
            // is about, and the next pass would remove it.
            val before = memory.of(id) ?: Remembered(ReminderMemory.NO_KEY)
            val showing = alarm.atMillis.takeIf { before.writtenFor != ReminderMemory.NO_KEY }
            memory.keep(mapOf(id to Remembered(before.writtenFor, mark = maxOf(before.mark ?: 0, alarm.atMillis), showing = showing)))
            throw failure
        } ?: return@inTurn
        val counting = countingFor(item, memory.of(id), clock)
        val due = item.next(counting.mark, counting.snooze, clock)?.takeIf { it.atMillis == alarm.atMillis } ?: return@inTurn
        // A press on the notification counts from the moment it shows.
        val shows = counting.copy(showing = due.atMillis, about = due.day)
        memory.keep(mapOf(id to shows.asRemembered(item)))
        try {
            notifications.show(notificationOf(item, due, clock))
        } finally {
            memory.keep(mapOf(id to shows.copy(mark = maxOf(counting.mark, due.atMillis), snoozedUntil = null).asRemembered(item)))
        }
    }

    /** **Snooze 10 min**. A press on an older notification only removes that one, and never a newer one. */
    override fun onButton(press: ButtonPress, notifications: Notifications) {
        if (press.action != SNOOZE || press.value != SNOOZE_MINUTES.toLong()) return
        val snoozed = inTurn {
            val clock = now()
            val item = reads.find(press.key)
            val counting = item?.let { countingFor(it, memory.of(press.key), clock) }
            if (item == null || counting?.showing == null) {
                notifications.cancel(press.key)
                false
            } else {
                // If the disk refuses it, the notification stays with its button, so that the press can come again.
                val written = counting.showing == press.atMillis && memory.keepIfWritten(press.key, counting.snoozedBy(press, clock).asRemembered(item))
                if (written) notifications.cancel(press.key)
                written
            }
        }
        if (snoozed) notify().sync()
    }

    /**
     * Removes each notification that is not the one its item shows now
     * (spec, "The notification", point 4). Android removes them all when
     * the phone restarts, and the user can swipe one away: a start forgets
     * what is not on screen any more once it was due a day ago. Not before:
     * Android's own snooze takes a notification away and brings the same
     * one back up to some hours later. Its button has to work then, and
     * the next start has to keep it.
     *
     * With no mark of the item on this phone, a time that is one of its
     * reminders counts as the one it shows: the disk may have refused the
     * values of its save and what [onAlarm] wrote. They are then written
     * ([unwrittenOf]), so the button works and that time does not show again.
     */
    override fun review(onScreen: List<OnScreen>, notifications: Notifications, timeChanged: Boolean) = inTurn {
        isReviewed = true
        val clock = now()
        for (shown in onScreen) {
            val item = reads.find(shown.key)
            val counting = item?.let { countingFor(it, memory.of(shown.key), clock) }
            if (counting?.showing == shown.atMillis) continue
            val unwritten = if (item == null || timeChanged) null else unwrittenOf(item, shown.atMillis, clock)
            if (unwritten == null) notifications.cancel(shown.key) else memory.keep(mapOf(shown.key to unwritten))
        }
        if (timeChanged) return@inTurn
        val stillThere = onScreen.mapTo(HashSet()) { it.key }
        val isOver = memory.all().filter { (id, item) -> id !in stillThere && item.showing != null && item.showing < clock.millis - A_DAY }
        memory.keep(isOver.mapValues { (_, item) -> item.copy(showing = null) })
    }

    /**
     * What [onAlarm] had to leave of [item] for its notification of
     * [atMillis]: if this phone had no mark for its timing key when Calendar
     * started, and that is the moment of one of its reminders. Null for any
     * other notification, also for one that this phone remembered under an
     * older timing key.
     */
    private fun unwrittenOf(item: RemindingItem, atMillis: Long, clock: CalendarClock): Remembered? {
        val before = (rememberedAtTheStart ?: memory.all())[item.id]
        if (before?.showing == atMillis || (before?.writtenFor == item.timingKey && before.mark != null)) return null
        val reminder = item.latest(after = atMillis - 1, upTo = atMillis, clock.zone) ?: return null
        return Counting(mark = atMillis, showing = atMillis, about = reminder.day).asRemembered(item)
    }

    /**
     * Which occurrence the notification of the item [id] was about, for a
     * tap on it, or null if that is gone, changed or cancelled (spec, "The
     * notification", point 3). It is the one this phone remembers, or else
     * the one of the latest reminder that passed: also for the notice of
     * `core/notify`, which stands in for a reminder that could not show.
     *
     * It waits for no turn: what the notification is about was written
     * before it showed, and a restore that has the turn forgets it
     * ([countAnew]).
     */
    internal suspend fun occurrenceOf(id: String): Occurrence? {
        val clock = now()
        val about = memory.of(id)?.about
        val item = reads.find(id) ?: return null
        val day = if (about == null) item.latest(RemindingItem.BEFORE_EVERY_REMINDER, clock.millis, clock.zone)?.day else about.takeIf(item::takesPlaceOn)
        return day?.let { Occurrences.of(item.item, it, calendar = null, clock.zone) }
    }

    /** The question for notifications, and what Android allows now, for the screens. */
    internal fun question(): PermissionQuestion = PermissionQuestion(notify(), CHANNEL)

    /** What is remembered of an item and counts for it as it is stored now. */
    private data class Counting(val mark: Long, val snoozedUntil: Long? = null, val showing: Long? = null, val about: LocalDate? = null) {
        /** The end of the snooze and the date it is about. */
        val snooze: ReminderMoment?
            get() = if (snoozedUntil == null || about == null) null else ReminderMoment(snoozedUntil, about)

        /** After a press on **Snooze 10 min**. The reminder is dealt with. */
        fun snoozedBy(press: ButtonPress, clock: CalendarClock): Counting =
            copy(mark = maxOf(mark, press.atMillis), snoozedUntil = clock.millis + SNOOZE_MINUTES * A_MINUTE, showing = null)

        fun asRemembered(item: RemindingItem): Remembered = Remembered(item.timingKey, mark, snoozedUntil, showing, about)
    }

    /**
     * What of [remembered] counts for [item].
     *
     * - With another timing key, or nothing remembered, the item is new or
     *   has a new timing or new reminders: it counts from
     *   [newOnesCountFrom], but what the old timing showed while the save
     *   waited for its turn is dealt with.
     * - The mark is never later than now, as after the clock was set back.
     * - A snooze and a notification about a date that was changed or
     *   cancelled alone since are gone. The mark stays.
     */
    private fun countingFor(item: RemindingItem, remembered: Remembered?, clock: CalendarClock): Counting {
        val newFrom = minOf(newOnesCountFrom ?: clock.millis, clock.millis)
        if (remembered?.writtenFor != item.timingKey) return Counting(mark = remembered?.mark?.coerceIn(newFrom, clock.millis) ?: newFrom)
        val mark = minOf(remembered.mark ?: newFrom, clock.millis)
        if (remembered.about != null && !item.takesPlaceOn(remembered.about)) return Counting(mark)
        return Counting(mark, remembered.snoozedUntil, remembered.showing, remembered.about)
    }

    private fun notificationOf(item: RemindingItem, due: ReminderMoment, clock: CalendarClock): ShkNotification {
        val words = ReminderWords.of(context)
        return ShkNotification(
            key = item.id,
            channel = CHANNEL,
            title = item.item.title,
            text = words.text(Occurrences.of(item.item, due.day, calendar = null, clock.zone), clock),
            smallIcon = R.drawable.calendar_icon_reminder,
            open = open,
            atMillis = due.atMillis,
            buttons = listOf(ShkNotificationButton(words.snooze(SNOOZE_MINUTES), SNOOZE, SNOOZE_MINUTES.toLong())),
        )
    }

    companion object {
        /** The one channel of Calendar. Its `id` never changes (docs/apps/calendar/spec.md, "The notification"). */
        val CHANNEL: NotifyChannel =
            NotifyChannel("events", R.string.calendar_channel_name, R.string.calendar_channel_description, ChannelImportance.Urgent)

        /** The action of **Snooze 10 min**. Its value is the minutes. */
        internal const val SNOOZE = "snooze"
        internal const val SNOOZE_MINUTES = 10
        private const val A_MINUTE = 60_000L
        private const val A_DAY = 24 * 60 * A_MINUTE
    }
}
