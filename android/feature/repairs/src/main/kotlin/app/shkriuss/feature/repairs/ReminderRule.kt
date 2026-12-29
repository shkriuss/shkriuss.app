package app.shkriuss.feature.repairs

/**
 * What this phone knows of the reminder of one entry
 * (docs/apps/repairs/spec.md, "On this phone only"). It is kept in
 * [ReminderFile], and it is no record: it is in no backup, and never syncs.
 */
internal data class ReminderState(
    /** The reminder number that the rest was written for ([NextOne.localMinute]). For another number the rest does not count. */
    val number: Long,
    /** The **mark**, a local minute: every moment up to it is dealt with. Null if the file lost it. */
    val mark: Long? = null,
    /** When **Remind me tomorrow** ends, in milliseconds since 1970 UTC. */
    val snoozeEnd: Long? = null,
    /** The time of the notification that counts, in milliseconds since 1970 UTC. Only a press on that one does something. */
    val showing: Long? = null,
)

/** The one alarm of an entry: its moment, and whether it ends a **Remind me tomorrow**. */
internal data class ReminderAlarm(val atMillis: Long, val endsSnooze: Boolean)

/**
 * When an entry with a next one reminds: once, at its moment, or late, once,
 * if that was missed (docs/apps/repairs/spec.md, "When it reminds"). Every
 * moment is worked out in the phone's time zone of now, so 09:00 is 09:00
 * wherever the phone is.
 */
internal object ReminderRule {
    /** The local minutes that a mark can be: 1970-01-01 00:00 to 9999-12-31 23:59. */
    val MINUTES: LongRange = 0..4_223_371_679L

    /** The mark of a reminder that counts from the moment of [phone]: its current minute. */
    fun markNow(phone: PhoneReading): Long = phone.minuteAt(phone.millis).coerceIn(MINUTES)

    /**
     * The mark that counts at [phone]. It is never later than now: once the
     * clock was set back, or the phone is further west, the reminder counts
     * from the current minute. So does one without a mark.
     */
    fun markAt(phone: PhoneReading, stored: Long?): Long = stored?.takeIf { phone.momentOf(it) <= phone.millis } ?: markNow(phone)

    /** The alarm of the reminder [state] at [phone], or null if there is nothing more to come. */
    fun alarmAt(phone: PhoneReading, state: ReminderState): ReminderAlarm? {
        val moment = phone.momentOf(state.number)
        val isPending = moment > phone.momentOf(markAt(phone, state.mark))
        val isDue = isPending && moment <= phone.millis
        return when {
            state.snoozeEnd != null && !isDue && (!isPending || state.snoozeEnd <= moment) -> ReminderAlarm(state.snoozeEnd, endsSnooze = true)
            isPending -> ReminderAlarm(moment, endsSnooze = false)
            else -> null
        }
    }

    /** [state] once its reminder for the moment [atMillis] is dealt with, at [phone]: no snooze, and the mark is not earlier than that moment. */
    fun dealtWith(phone: PhoneReading, state: ReminderState, atMillis: Long): ReminderState =
        state.copy(mark = maxOf(markAt(phone, state.mark), phone.minuteAt(atMillis)).coerceIn(MINUTES), snoozeEnd = null)
}
