package app.shkriuss.core.notify

import android.database.sqlite.SQLiteDatabaseCorruptException
import app.shkriuss.core.data.Clock

/**
 * Keeps the alarms at Android the same as the alarms the app wants, and
 * hands a fired alarm to the app once.
 *
 * There is one way in for every cause: [sync] asks the app's
 * [AlarmSource] for everything it wants now and makes Android's alarms
 * match. So a reboot, an update, a new time zone and a changed reminder
 * all run the same code. The rules are in
 * docs/architecture/notifications.md, "How alarms are kept right".
 *
 * Nothing here is safe to call from two threads at once. `Notify` runs it
 * on one worker thread.
 */
internal class AlarmSync(
    private val source: AlarmSource,
    private val handler: AlarmHandler,
    private val notifications: Notifications,
    private val scheduler: AlarmScheduler,
    private val registry: AlarmRegistry,
    private val clock: Clock,
    private val failed: (Alarm) -> Unit,
) {
    /** True while the alarm [ASK_AGAIN] that this object set may wait. One that an earlier process set costs one more sync. */
    private var asksAgain = false

    /** What the handler gets for an alarm that fired before: [Notifications.show] of it shows nothing. */
    private val showingNothing = notifications.showingNothing()

    /** Every alarm whose handler ran in this process. The app knows of these, also if the disk refused what it wrote. */
    private val handledHere = mutableSetOf<Alarm>()

    /**
     * The alarms that this object handed to the app again ([handOverAgain]).
     * Each has the time that it fired at last, and once the app has gone on
     * from there, the time that the app named next, or null for none.
     * [staysFired] needs it.
     */
    private val handedOverAgain = mutableMapOf<AlarmId, Long?>()

    /**
     * Registers what the app wants now, and removes what it no longer
     * wants.
     *
     * With [setAll], every alarm is set again, also those the file
     * already lists: Android may have dropped its alarms since, at a
     * reboot, an update or a "Force stop". That is for the start of the
     * app and for Android's own broadcasts. Without it, only an alarm
     * that is new or has a new time is set. An alarm that waits at
     * Android is then left alone, because Android fires no alarm sooner
     * than about five seconds after it was set, and setting one that is
     * almost due would make it late.
     *
     * If the app cannot name its alarms, for example because its database
     * cannot be read, the alarms registered before stay as they are, and
     * with [setAll] they are set again. The next sync asks the app again.
     * The failure would otherwise stop the app's process, also when
     * Android started it in the background, for an alarm or a broadcast.
     * An alarm of this class makes that next sync sure to come
     * ([askAgainLater]): the reminder that just fired may have no alarm
     * now, and nothing else need happen before its next time.
     *
     * If the disk refuses the write of the file, the alarms set here stay
     * set, and the next write that the disk takes brings the file up to
     * date. An alarm the file does not list that fires is dropped, and a
     * sync that sets every alarm again follows.
     */
    fun sync(setAll: Boolean) {
        val now = clock.nowMillis()
        val wanted = try {
            alarmsOfTheApp(now)
        } catch (failure: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
            if (setAll) registry.read().registered.forEach { (id, at) -> scheduler.set(Alarm(id, at)) }
            // A damaged database stays so until the user answers the app's question, and each answer starts the app anew.
            if (failure !is SQLiteDatabaseCorruptException) askAgainLater(now)
            return
        }
        require(wanted.map { it.id }.toSet().size == wanted.size) { "An AlarmSource names each alarm id once" }
        require(wanted.none { it.id == ASK_AGAIN }) { "This alarm id belongs to core/notify" }
        val named = wanted.associate { it.id to it.atMillis }
        val before = registry.read()

        val fired = before.fired.filter { (id, at) -> staysFired(id, at, named[id], now) }
        // The soonest ones are enough. Every alarm that fires ends in a
        // sync, which registers the ones after it.
        val next = wanted.filter { fired[it.id] != it.atMillis }.sortedBy { it.atMillis }.take(MOST_ALARMS)

        (before.registered.keys - next.map { it.id }.toSet()).forEach(scheduler::cancel)
        // Setting an alarm twice leaves one alarm.
        next.filter { setAll || before.registered[it.id] != it.atMillis }.forEach(scheduler::set)
        // A write that the disk refuses leaves the alarms set: the next write that it takes catches up.
        registry.write(AlarmState(registered = next.associate { it.id to it.atMillis }, fired = fired))
        if (asksAgain) {
            scheduler.cancel(ASK_AGAIN)
            asksAgain = false
        }
    }

    /**
     * Whether the alarm [id], which fired at [at], stays written down as
     * fired, now that the app names [named] for it. It stays done for as
     * long as the app names it with the same time. A fired time that lies
     * ahead means the clock was set back: that alarm is due again.
     *
     * One that was handed to the app again stays also when the app has gone
     * on to its next time, or names none any more: the disk may refuse the
     * app's own note once more, and the next process must know then that it
     * showed. That ends when the app names yet another time for it, as after
     * a snooze or in another time zone. The app may then name the old time
     * once more, because its own mark went back with the clock, as after a
     * trip to a zone further west and back. It shows then, also in a later
     * process, as it does without the fault. Handed over in silence, it
     * would be lost, and a snooze with it. The same holds each time that
     * alarm fires again in this process.
     */
    private fun staysFired(id: AlarmId, at: Long, named: Long?, now: Long): Boolean {
        if (id !in handedOverAgain) return at <= now && named == at
        val namedLast = handedOverAgain.put(id, named)
        return at <= now && (namedLast == at || namedLast == named)
    }

    /**
     * Hands the alarms to the app again that fired and that it still names
     * ([alarmsOfTheApp]). For a start of the app, before its [ShownReview]:
     * the app then knows again which notification on screen is the one of
     * its last alarm, and keeps it.
     *
     * The file lists an alarm as fired at a start only if no sync worked
     * after it, or if the app still names it. So a usual start asks the app
     * nothing here. If the app cannot name its alarms, nothing changes: the
     * sync of the start asks it again.
     */
    fun catchUp() {
        if (registry.read().fired.isEmpty()) return
        try {
            alarmsOfTheApp(clock.nowMillis())
        } catch (_: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
        }
    }

    /**
     * What the app names now. If an alarm that fired in an earlier process
     * is among it, with the same time, the app does not know that it fired:
     * the disk refused what its handler wrote, and then the app stopped.
     * Until it knows, it names no later time of that alarm. So it gets that
     * alarm again, and is asked once more. One that it names even then
     * stays done, as it was, and does not go to it again ([handledHere]).
     */
    private fun alarmsOfTheApp(now: Long): List<Alarm> {
        val wanted = source.alarms()
        val fired = registry.read().fired
        val unknown = wanted.filter { fired[it.id] == it.atMillis && it.atMillis <= now && it !in handledHere }
        if (unknown.isEmpty()) return wanted
        unknown.forEach(::handOverAgain)
        return source.alarms()
    }

    /**
     * Runs the app's handler for [alarm], which fired before. It writes what
     * it should have written then. What it shows is not shown: the user had
     * the reminder, or the notice in its place, so a failure tells them
     * nothing new either.
     */
    private fun handOverAgain(alarm: Alarm) {
        handledHere += alarm
        handedOverAgain[alarm.id] = alarm.atMillis
        try {
            handler.onAlarm(alarm, showingNothing)
        } catch (_: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
        }
    }

    /**
     * Sets the alarm [ASK_AGAIN]. It is never written into the file, so
     * when it fires, [fired] drops it before the app's handler and runs a
     * sync that sets every alarm again. If the app still cannot name its
     * alarms, that sync sets it once more.
     */
    private fun askAgainLater(now: Long) {
        scheduler.set(Alarm(ASK_AGAIN, now + ASK_AGAIN_AFTER_MILLIS))
        asksAgain = true
    }

    /**
     * Android fired the alarm [id]. The app's handler runs if that alarm
     * is registered and due, and so shows at most once for one id and time.
     * Anything else is an old or repeated broadcast, or [ASK_AGAIN], and
     * is dropped. Then the alarms are registered again, which sets the
     * next time of a reminder that repeats.
     *
     * If the handler fails, [failed] shows the user a notice in place of
     * the reminder, and the alarms are registered again all the same, so
     * the next reminder still comes (the owner's decision). A write of
     * "fired" that the disk refuses stops neither. The alarm may then
     * fire again at the next start of the app, as after a stop inside
     * the handler or its notice.
     */
    fun fired(id: AlarmId) {
        val state = registry.read()
        val at = state.registered[id]
        val due = at != null && at <= clock.nowMillis()
        if (at != null && due) {
            val alarm = Alarm(id, at)
            handledHere += alarm
            // [staysFired] notes what the app names only while the file lists "fired", so the time it has can be an old one.
            if (id in handedOverAgain) handedOverAgain[id] = at
            try {
                handler.onAlarm(alarm, notifications)
            } catch (_: Exception) {
                tellTheUser(alarm)
            } finally {
                // Written after the handler and its notice: if the app
                // stops before, the alarm fires again, so the user had one
                // of the two whenever an alarm counts as fired. Written
                // also when the handler fails, so that a broken reminder
                // cannot fail at every start of the app. A write that the
                // disk refuses does not stop the sync.
                registry.write(state.copy(registered = state.registered - id, fired = state.fired + (id to at)))
            }
        }
        // A broadcast that was dropped can mean that Android's alarms and
        // the file differ, for example after the clock was set back. Then
        // everything is set again.
        sync(setAll = !due)
    }

    /** The notice of a failed handler. If even that fails, there is nothing more to show, and the sync still runs. */
    private fun tellTheUser(alarm: Alarm) {
        try {
            failed(alarm)
        } catch (_: Exception) {
            // Nothing is logged in core/notify (hard rule 10).
        }
    }

    companion object {
        /**
         * The alarm that [sync] sets for itself when the app could not
         * name its alarms. No app may use this id, and no handler gets it.
         */
        val ASK_AGAIN = AlarmId("core-notify-ask-again")

        /** How long after a sync that failed the app is asked again. */
        private const val ASK_AGAIN_AFTER_MILLIS = 15 * 60 * 1_000L

        /**
         * How many alarms wait at Android at once. Android allows one app
         * 500. An app with more reminders than this still gets every one
         * of them, in order.
         */
        private const val MOST_ALARMS = 100
    }
}
