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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking

/**
 * What the reminders have to know of each write of events and of single
 * dates on this phone ([CalendarRepository]). After it, what this phone
 * remembers of them, their notifications and the alarms fit them again
 * (docs/apps/calendar/spec.md, "When it reminds", the table of changes).
 */
interface ReminderFollower {
    /** A write begins. Gives its number, for [ends]. What it adds or changes counts from this moment. */
    fun begins(): Long

    /**
     * The items [comingBack] are about to come back by an **Undo**: they
     * count from now. It comes before the transaction, so that a stop after
     * it leaves nothing to do (spec, "Stopped between two writes").
     */
    fun countFromNow(comingBack: List<Item>)

    /** The write [number] ended, and [wrote] if it changed a record. */
    fun ends(number: Long, wrote: Boolean)

    /** A phone without reminders, as in tests of the records alone. */
    object None : ReminderFollower {
        override fun begins(): Long = 0

        override fun countFromNow(comingBack: List<Item>) = Unit

        override fun ends(number: Long, wrote: Boolean) = Unit
    }
}

/**
 * The reminders of the events and of the changed occurrences
 * (docs/apps/calendar/spec.md, "Reminders"). It names their alarms to
 * `core/notify`, shows the notification when one fires, takes the press of
 * **Snooze 10 min**, and removes at each start what no longer fits. When
 * something shows is the rule of [RemindingItem]; what was dealt with and
 * what is on screen is in [ReminderMemory], on this phone alone.
 *
 * The database is the truth. [alarms] is the one place that brings the
 * memory and the notifications in line with it: after each write
 * ([ReminderFollower]), after each alarm, at every start, and when the
 * clock or the time zone changes. So a stop between a write and its alarms
 * needs no repair of its own.
 *
 * `core/notify` calls [alarms], [onAlarm], [onButton] and [review] one
 * after the other on its one worker thread. The [ReminderFollower] and
 * [occurrenceOf] can be called at any time.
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
    /** A write of events or single dates that [alarms] has not followed yet. */
    private class Write(val beganAt: Long, var hasEnded: Boolean = false)

    /** By their number. Guarded by itself. */
    private val writes = LinkedHashMap<Long, Write>()
    private var writesSoFar = 0L

    private val toCome = MutableStateFlow(false)

    /** True while a reminder is to come. Month and Upcoming then say so if notifications cannot show. */
    val anyToCome: StateFlow<Boolean> = toCome.asStateFlow()

    override fun begins(): Long = synchronized(writes) {
        writesSoFar++
        writes[writesSoFar] = Write(now().millis)
        writesSoFar
    }

    override fun ends(number: Long, wrote: Boolean) {
        synchronized(writes) { if (wrote) writes[number]?.hasEnded = true else writes.remove(number) }
        if (wrote) notify().sync()
    }

    override fun countFromNow(comingBack: List<Item>) {
        val clock = now()
        memory.keep(
            comingBack.filter { it.reminders.isNotEmpty() }.map { RemindingItem(it) }
                .filter { it.firstOfAnyDate(after = clock.millis, clock.zone) != null }
                .associate { it.id to Remembered(it.timingKey, mark = clock.millis) },
        )
    }

    /**
     * One alarm for each item that has something to come, or something due
     * that did not show yet. On the way it writes what this phone remembers
     * of the items that are new, changed or gone, and removes the
     * notifications that no longer fit.
     */
    override fun alarms(): List<Alarm> = runBlocking {
        val clock = now()
        // Before the read of the database: a write that commits during the read is followed by the next call too.
        val followed = synchronized(writes) { writes.filterValues { it.hasEnded }.keys.toList() }
        val newOnesCountFrom = newOnesCountFrom(clock)
        val remembered = memory.all()
        val items = reads.all(clock.local.toLocalDate(), remembered.keys)

        val alarms = ArrayList<Alarm>()
        val changes = LinkedHashMap<String, Remembered?>()
        for ((id, item) in items) {
            val counting = countingFor(item, remembered[id], newOnesCountFrom, clock)
            val next = item.next(counting.mark, counting.snooze, clock)
            if (next != null) alarms += Alarm(AlarmId(id), next.atMillis)
            val isNeeded = next != null || counting.showing != null || item.firstOfAnyDate(counting.mark, clock.zone) != null
            changes[id] = if (isNeeded) counting.asRemembered(item) else null
        }
        remembered.keys.filter { it !in items }.forEach { changes[it] = null }
        memory.keep(changes.filter { (id, after) -> after != remembered[id] })
        for ((id, after) in changes) {
            if (remembered[id]?.showing != null && after?.showing == null) notify().notifications.cancel(id)
        }

        synchronized(writes) { writes.keys.removeAll(followed.toSet()) }
        toCome.value = alarms.isNotEmpty()
        alarms
    }

    /**
     * The alarm of an item fired (docs/apps/reminders/spec.md, "The rule",
     * the three steps and their cases). An error of the database or of the
     * notification goes on to `core/notify`, which shows its notice in
     * place of the reminder.
     */
    override fun onAlarm(alarm: Alarm, notifications: Notifications) = runBlocking {
        val id = alarm.id.value
        val clock = now()
        // The clock was set back in this moment: the alarm is set again.
        if (alarm.atMillis > clock.millis) return@runBlocking
        val item = try {
            reads.find(id)
        } catch (failure: Exception) {
            // The time counts as dealt with, so that it cannot fail again and again. The notice is what shows now.
            memory.of(id)?.let { before ->
                memory.keep(mapOf(id to Remembered(before.writtenFor, mark = maxOf(before.mark ?: 0, alarm.atMillis), showing = alarm.atMillis)))
            }
            throw failure
        } ?: return@runBlocking
        val counting = countingFor(item, memory.of(id), newOnesCountFrom(clock), clock)
        val due = item.next(counting.mark, counting.snooze, clock)?.takeIf { it.atMillis == alarm.atMillis } ?: return@runBlocking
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
    override fun onButton(press: ButtonPress, notifications: Notifications) = runBlocking {
        if (press.action != SNOOZE || press.value != SNOOZE_MINUTES.toLong()) return@runBlocking
        val clock = now()
        val item = reads.find(press.key)
        val counting = item?.let { countingFor(it, memory.of(press.key), newOnesCountFrom(clock), clock) }
        if (item == null || counting?.showing == null) {
            notifications.cancel(press.key)
        } else if (counting.showing == press.atMillis) {
            val snoozed = counting.copy(
                mark = maxOf(counting.mark, press.atMillis),
                snoozedUntil = clock.millis + SNOOZE_MINUTES * MILLIS_OF_A_MINUTE,
                showing = null,
            )
            // If the disk refuses it, the notification stays with its button, so that the press can come again.
            if (memory.keepIfWritten(press.key, snoozed.asRemembered(item))) {
                notifications.cancel(press.key)
                notify().sync()
            }
        }
    }

    /**
     * Removes each notification that is not the one its item shows now
     * (spec, "The notification", point 4). Android removes them all when
     * the phone restarts, and the user can swipe one away: at a start, what
     * is not on screen any more is forgotten.
     */
    override fun review(onScreen: List<OnScreen>, notifications: Notifications, timeChanged: Boolean) = runBlocking {
        val clock = now()
        for (shown in onScreen) {
            val item = reads.find(shown.key)
            val counting = item?.let { countingFor(it, memory.of(shown.key), newOnesCountFrom(clock), clock) }
            if (counting?.showing != shown.atMillis) notifications.cancel(shown.key)
        }
        if (timeChanged) return@runBlocking
        val stillThere = onScreen.mapTo(HashSet()) { it.key }
        memory.keep(memory.all().filter { (id, item) -> item.showing != null && id !in stillThere }.mapValues { (_, item) -> item.copy(showing = null) })
    }

    /**
     * Which occurrence the notification of the item [id] was about, for a
     * tap on it, or null if that is gone, changed or cancelled (spec, "The
     * notification", point 3). It is the one this phone remembers, or else
     * the one of the latest reminder that passed: also for the notice of
     * `core/notify`, which stands in for a reminder that could not show.
     */
    internal suspend fun occurrenceOf(id: String): Occurrence? {
        val clock = now()
        val item = reads.find(id) ?: return null
        val about = memory.of(id)?.takeIf { it.writtenFor == item.timingKey }?.about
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

        fun asRemembered(item: RemindingItem): Remembered = Remembered(item.timingKey, mark, snoozedUntil, showing, about)
    }

    /**
     * What of [remembered] counts for [item].
     *
     * - With another timing key, or nothing remembered, the item is new or
     *   has a new timing or new reminders: it counts from [newFrom], but
     *   what the old timing showed while the new one was being written is
     *   dealt with.
     * - The mark is never later than now, as after the clock was set back.
     * - A snooze and a notification about a date that was changed or
     *   cancelled alone since are gone. The mark stays.
     */
    private fun countingFor(item: RemindingItem, remembered: Remembered?, newFrom: Long, clock: CalendarClock): Counting {
        if (remembered?.writtenFor != item.timingKey) return Counting(mark = remembered?.mark?.coerceIn(newFrom, clock.millis) ?: newFrom)
        val mark = minOf(remembered.mark ?: newFrom, clock.millis)
        if (remembered.about != null && !item.takesPlaceOn(remembered.about)) return Counting(mark)
        return Counting(mark, remembered.snoozedUntil, remembered.showing, remembered.about)
    }

    /**
     * From when an item counts that this phone remembers nothing of: from
     * now, or from the moment the first write began that is not followed
     * yet. So a reminder that comes due while its event is being saved
     * shows, late by that moment, and also if the database could not be
     * read right after.
     */
    private fun newOnesCountFrom(clock: CalendarClock): Long =
        synchronized(writes) { writes.values.minOfOrNull { it.beganAt } }?.coerceAtMost(clock.millis) ?: clock.millis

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
        private const val MILLIS_OF_A_MINUTE = 60_000L
    }
}
