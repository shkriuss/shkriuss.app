package app.shkriuss.feature.calendar

/** The reminders that the form offers, in minutes before the start (docs/apps/calendar/spec.md, "The choices in the form"). */
object ReminderChoices {
    /** At the start; 5, 10, 15 or 30 minutes; 1 or 2 hours; 1 or 2 days; 1 week before. */
    val TIMED: List<Int> = listOf(0, 5, 10, 15, 30, 60, 120, 1_440, 2_880, 10_080)

    /**
     * On the day at 09:00; the day before at 18:00 or at 09:00; 2 days or 1
     * week before at 09:00. They count back from 00:00 of the first day,
     * on the clock.
     */
    val ALL_DAY: List<Int> = listOf(-540, 360, 900, 2_340, 9_540)

    /** The choices for an all-day event, or for another one, the one nearest to the event first. */
    fun of(allDay: Boolean): List<Int> = if (allDay) ALL_DAY else TIMED

    /** What a new event starts with: 15 minutes before, or on the day at 09:00. */
    fun ofANewEvent(allDay: Boolean): List<Int> = listOf(if (allDay) -540 else 15)
}
