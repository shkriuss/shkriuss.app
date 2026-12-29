package app.shkriuss.feature.repairs

import android.content.Context
import android.content.Intent
import app.shkriuss.core.data.RecordTimes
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
import app.shkriuss.feature.repairs.data.EntryDao
import app.shkriuss.feature.repairs.data.RemindingEntry
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The next ones that one write moved, by the `id` of the entry. Null: it has none any more, or it is deleted. */
typealias MovedNextOnes = MutableMap<String, NextOne?>

/** What the repository tells the reminders about each of its writes that can move a next one. */
interface NextOneWrites {
    /**
     * Runs [write], which is one transaction and puts into its
     * [MovedNextOnes] what it moved. No alarm, no press and no other such
     * write comes in between. Once it is written, each reminder that it
     * moved counts from [began], in milliseconds since 1970 UTC: for a Save,
     * when the user pressed. One that is due while the write still runs
     * shows late.
     *
     * An **Undo** counts from when its turn came. It names in [comingBack] the entries that it brings back.
     * Theirs is remembered before [write]: after a stop in between, they are
     * still deleted, and it counts for nothing.
     *
     * It runs to its end, also if its caller is cancelled. What [write]
     * throws comes back, and then nothing moved.
     */
    suspend fun <T> following(
        began: Long,
        comingBack: suspend () -> Map<String, NextOne> = { emptyMap() },
        write: suspend (MovedNextOnes) -> T,
    ): T
}

/**
 * The reminders of the next ones, through `core/notify`
 * (docs/apps/repairs/spec.md, "When it reminds" and "The notification"). An
 * entry has at most one alarm and one notification, both with its `id`.
 * [ReminderRule] says when. This class connects it with the database, the
 * [ReminderFile] and the notifications:
 *
 * - as the [AlarmSource], it names every alarm, and lets the file hold what
 *   the shown entries need, and nothing else;
 * - as the [AlarmHandler], it shows one reminder;
 * - as the [ButtonHandler], it does **Remind me tomorrow**;
 * - as the [ShownReview], it removes at each start what a stop left on the
 *   screen;
 * - as [NextOneWrites], it follows the repository.
 *
 * All five take turns on one lock. So none of them sees an entry whose write
 * is done and whose reminder has not followed yet. `Notify.sync` is never
 * called within a turn: it may ask for the alarms at once.
 */
class RepairsReminders internal constructor(
    private val context: Context,
    private val entries: EntryDao,
    private val file: ReminderFile,
    /** What the phone says now. */
    private val phone: () -> PhoneReading,
    /** What a tap starts. `core/notify` adds the `id` of the entry to it, as its identifier. */
    private val open: Intent,
    /** The one `Notify` of the app. It is made with this object, so it is asked for only once it is needed. */
    private val notify: () -> Notify,
) : AlarmSource, AlarmHandler, ButtonHandler, ShownReview, NextOneWrites {
    private val turns = Mutex()

    /**
     * The mark of an entry that the file does not know with its next one:
     * one minute before Repairs started, because Android may have started it
     * for that very reminder. Null, which is now, once [alarms] has followed
     * all that was written before.
     */
    private var markOfUnknown: Long? = phone().let { ReminderRule.markNow(it.copy(millis = it.millis - MILLIS_PER_MINUTE)) }

    private val hasMore = MutableStateFlow(false)

    /** True while a reminder is still to come, as the alarms were named last: the line about notifications shows only then. */
    val isAnyToCome: StateFlow<Boolean> = hasMore.asStateFlow()

    /** The state of the question for notifications, for the ViewModel of a screen. */
    internal fun question(): PermissionQuestion = PermissionQuestion(notify(), CHANNEL)

    private fun <T> inTurn(step: suspend () -> T): T = runBlocking { turns.withLock { step() } }

    /** What counts of the entry [id] with [next]. If the file does not know it so, it came while Repairs could not follow it, or the disk refused its values. */
    private fun stateOf(id: String, next: NextOne): ReminderState = file.stateOf(id, next.localMinute).let { it.copy(mark = it.mark ?: markOfUnknown) }

    /** A due alarm is named until [onAlarm] has dealt with it. */
    override fun alarms(): List<Alarm> = inTurn {
        // Before the read, so that nothing that becomes due during it is passed over.
        val now = phone()
        val states = entries.reminderTimes().associate { entry ->
            val state = stateOf(entry.id, NextOne(dateOf(entry.nextDay), entry.nextMinute))
            entry.id to state.copy(mark = ReminderRule.markAt(now, state.mark))
        }
        file.writeAll(states)
        markOfUnknown = null
        val alarms = states.mapNotNull { (id, state) -> ReminderRule.alarmAt(now, state)?.let { Alarm(AlarmId(id), it.atMillis) } }
        hasMore.value = alarms.isNotEmpty()
        alarms
    }

    /**
     * Shows the reminder of one entry, unless it was dealt with, moved or
     * deleted in this moment. The file holds its time as `showing` before it
     * shows, so that its button works at once, and the mark after it: a stop
     * in between shows it once more, and never loses it.
     *
     * If the entry cannot be read, or the notification cannot be made, the
     * reminder is dealt with all the same, and the failure goes on to
     * `core/notify`, which shows its notice in that place.
     */
    override fun onAlarm(alarm: Alarm, notifications: Notifications) = inTurn {
        val now = phone()
        val id = alarm.id.value
        // The clock was set back in this moment. The alarm is set again.
        if (alarm.atMillis > now.millis) return@inTurn
        val entry = try {
            entries.reminding(id)
        } catch (failed: Exception) {
            // The file does not know the entry if the disk refused its values. Then this is the alarm of its next one.
            val state = file.stored(id) ?: ReminderState(now.minuteAt(alarm.atMillis))
            file.write(mapOf(id to shownIn(state, alarm.atMillis, now)))
            throw failed
        } ?: return@inTurn
        val state = stateOf(id, entry.next)
        val due = ReminderRule.alarmAt(now, state)
        if (due?.atMillis != alarm.atMillis) return@inTurn
        file.write(mapOf(id to state.copy(showing = alarm.atMillis)))
        try {
            notifications.show(notificationOf(id, entry, due, now))
        } finally {
            file.write(mapOf(id to shownIn(state, alarm.atMillis, now)))
        }
    }

    /** [state] after the alarm of [atMillis]: dealt with, and only its notification counts. */
    private fun shownIn(state: ReminderState, atMillis: Long, now: PhoneReading): ReminderState =
        ReminderRule.dealtWith(now, state, atMillis).copy(showing = atMillis)

    private fun notificationOf(id: String, entry: RemindingEntry, due: ReminderAlarm, now: PhoneReading) = ShkNotification(
        key = id,
        channel = CHANNEL,
        title = entry.title,
        text = ReminderText.of(context).of(entry.thing, entry.next.day, due, now),
        smallIcon = R.drawable.repairs_icon_reminder,
        open = open,
        atMillis = due.atMillis,
        buttons = listOf(ShkNotificationButton(context.getString(R.string.repairs_reminder_tomorrow), TOMORROW, ONE_DAY)),
    )

    /**
     * **Remind me tomorrow**: the reminder shows again on the day after
     * today, at the time of the next one. The entry stays as it is.
     *
     * Only a press on the notification that counts does this. Any other
     * removes its own notification, and leaves a newer one alone. If the
     * disk refuses the write, nothing changes, and the button stays.
     */
    override fun onButton(press: ButtonPress, notifications: Notifications) {
        if (press.action != TOMORROW || press.value != ONE_DAY) return
        val isPutOff = inTurn {
            val next = entries.reminding(press.key)?.next
            val state = next?.let { file.stateOf(press.key, it.localMinute) }
            if (next == null || state?.showing != press.atMillis) {
                if (state?.showing == null) notifications.cancel(press.key)
                return@inTurn false
            }
            val now = phone()
            val end = now.momentOf(next.copy(day = now.today.plusDays(ONE_DAY)).localMinute).coerceAtMost(RecordTimes.LAST_MILLIS)
            val putOff = ReminderRule.dealtWith(now, state, press.atMillis).copy(snoozeEnd = end, showing = null)
            file.writeOrRefuse(press.key, putOff).also { if (it) notifications.cancel(press.key) }
        }
        if (isPutOff) notify().sync()
    }

    /**
     * Removes each notification whose entry is deleted, not stored or
     * without a next one, or whose time is not the one that counts.
     *
     * With no mark of the next one on this phone, its moment counts: the
     * disk may have refused the mark of its Save and what [onAlarm] wrote
     * ([showedUnwritten]). That is then written, so the button works and the
     * reminder does not show again.
     */
    override fun review(onScreen: List<OnScreen>, notifications: Notifications, timeChanged: Boolean) = inTurn {
        val now = phone()
        onScreen.forEach { shown ->
            val next = entries.reminding(shown.key)?.next
            val state = next?.let { file.stateOf(shown.key, it.localMinute) }
            when {
                state?.showing == shown.atMillis -> Unit
                state != null && !timeChanged && showedUnwritten(shown, state.number, now) ->
                    file.write(mapOf(shown.key to shownIn(state, shown.atMillis, now)))
                else -> notifications.cancel(shown.key)
            }
        }
    }

    /**
     * True if [shown] is of the next one [number], and this phone had no
     * mark of it when Repairs started. False for one that this phone wrote
     * for an older next one of the same moment, as in an hour that the clock
     * jumps over.
     */
    private fun showedUnwritten(shown: OnScreen, number: Long, now: PhoneReading): Boolean {
        val before = file.storedAtTheStart(shown.key)
        val hadAMark = before?.number == number && before.mark != null
        return !hadAMark && before?.showing != shown.atMillis && now.momentOf(number) == shown.atMillis
    }

    override suspend fun <T> following(
        began: Long,
        comingBack: suspend () -> Map<String, NextOne>,
        write: suspend (MovedNextOnes) -> T,
    ): T = withContext(NonCancellable) {
        val moved = mutableMapOf<String, NextOne?>()
        val written = turns.withLock {
            comingBack().let {
                countFrom(began, it)
                moved += it
            }
            write(moved).also {
                countFrom(began, moved)
                moved.keys.forEach { id -> notify().notifications.cancel(id) }
            }
        }
        if (moved.isNotEmpty()) notify().sync()
        written
    }

    /** From [began] on, each reminder of [moved] is still to come. What was known of it goes. */
    private fun countFrom(began: Long, moved: Map<String, NextOne?>) {
        val mark = ReminderRule.markNow(phone().copy(millis = began))
        file.write(moved.mapValues { (_, next) -> next?.let { ReminderState(it.localMinute, mark) } })
    }

    /** What stays the same in every version: Android and the notifications on screen hold these. */
    companion object {
        /** The channel of the reminders. The user can change its sound in Android's settings, or turn it off. */
        val CHANNEL: NotifyChannel = NotifyChannel(
            id = "next",
            name = R.string.repairs_channel_name,
            description = R.string.repairs_channel_description,
            importance = ChannelImportance.Normal,
        )

        /** The action of **Remind me tomorrow**. Its value is the number of days. */
        internal const val TOMORROW = "tomorrow"
        internal const val ONE_DAY = 1L

        private const val MILLIS_PER_MINUTE = 60_000L

        private val RemindingEntry.next: NextOne
            get() = NextOne(dateOf(nextDay), nextMinute)
    }
}
