package app.shkriuss.feature.repairs

import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The rule alone: the number, the mark and the one alarm (docs/apps/repairs/spec.md, "When it reminds"). */
class ReminderRuleTest {
    private fun local(time: String): LocalDateTime = LocalDateTime.parse(time)

    private fun phone(time: String, zone: String = "Europe/London"): PhoneReading {
        val id = ZoneId.of(zone)
        return PhoneReading(local(time).atZone(id).toInstant().toEpochMilli(), id, Locale.UK)
    }

    /** The local minute at [time]. */
    private fun minute(time: String): Long = local(time).let { NextOne(it.toLocalDate(), it.hour * 60 + it.minute).localMinute }

    /** The alarm of the next one of Friday 24 December 2027 at 09:00, as "time" or "snooze time", at [now]. */
    private fun alarm(now: String, mark: String?, snooze: String? = null): String? {
        val phone = phone(now)
        val state = ReminderState(FRIDAY_AT_NINE.localMinute, mark?.let(::minute), snooze?.let { phone(it).millis })
        return ReminderRule.alarmAt(phone, state)?.let { alarm ->
            val at = phone.minuteAt(alarm.atMillis)
            val name = listOf("2027-12-21T09:00", "2027-12-24T09:00", "2027-12-25T09:00").single { minute(it) == at }
            if (alarm.endsSnooze) "snooze $name" else name
        }
    }

    @Test
    fun theReminderNumberIsTheOneOfTheSpecification() {
        assertEquals(30_493_980L, FRIDAY_AT_NINE.localMinute)
        assertEquals("The largest that a next one can have", ReminderRule.MINUTES.last, NextOne(EntryDays.LAST, RepairsRules.MINUTES.last).localMinute)
        assertEquals(ReminderRule.MINUTES.first, NextOne(EntryDays.FIRST, 0).localMinute)
    }

    @Test
    fun itsMomentIsPendingUntilTheMarkReachesIt() {
        assertEquals("To come", "2027-12-24T09:00", alarm("2027-12-20T12:00", mark = "2027-12-20T12:00"))
        assertEquals("Due", "2027-12-24T09:00", alarm("2027-12-26T12:00", mark = "2027-12-24T08:59"))
        assertNull("Dealt with", alarm("2027-12-26T12:00", mark = "2027-12-24T09:00"))
        assertNull(alarm("2027-12-26T12:00", mark = "2027-12-25T09:00"))
    }

    @Test
    fun aSnoozeComesFirstUnlessTheMomentIsDueOrEarlier() {
        assertEquals("snooze 2027-12-25T09:00", alarm("2027-12-24T09:20", mark = "2027-12-24T09:00", snooze = "2027-12-25T09:00"))
        assertEquals("Its end has passed", "snooze 2027-12-25T09:00", alarm("2027-12-28T09:00", mark = "2027-12-24T09:00", snooze = "2027-12-25T09:00"))
        assertEquals("Due first", "2027-12-24T09:00", alarm("2027-12-26T12:00", mark = "2027-12-20T12:00", snooze = "2027-12-21T09:00"))
        assertEquals("Earlier", "snooze 2027-12-21T09:00", alarm("2027-12-20T12:00", mark = "2027-12-20T12:00", snooze = "2027-12-21T09:00"))
        assertEquals("Later", "2027-12-24T09:00", alarm("2027-12-20T12:00", mark = "2027-12-20T12:00", snooze = "2027-12-25T09:00"))
    }

    @Test
    fun withoutAMarkOrWithOneLaterThanNowItCountsFromTheCurrentMinute() {
        val now = phone("2027-12-24T08:59:59.999")
        assertEquals(minute("2027-12-24T08:59"), ReminderRule.markAt(now, null))
        assertEquals(minute("2027-12-24T08:59"), ReminderRule.markAt(now, minute("2027-12-24T09:00")))
        assertEquals("One that is not later stays", minute("2027-12-24T08:59"), ReminderRule.markAt(now, minute("2027-12-24T08:59")))
        assertEquals(0L, ReminderRule.markAt(now, 0))
        assertEquals("2027-12-24T09:00", alarm("2027-12-24T08:59:59", mark = null))
        assertNull(alarm("2027-12-24T09:00", mark = null))
    }

    @Test
    fun theMarkStaysWithinItsLimitsHoweverWrongTheClockIs() {
        assertEquals(0L, ReminderRule.markNow(phone("1969-07-20T20:17")))
        assertEquals(ReminderRule.MINUTES.last, ReminderRule.markNow(phone("9999-12-31T23:59")))
        assertEquals(ReminderRule.MINUTES.last, ReminderRule.markNow(phone("+10000-01-02T00:00")))
        assertEquals(ReminderRule.MINUTES.last, ReminderRule.dealtWith(phone("+10000-01-02T00:00"), ReminderState(1), phone("+10000-01-02T00:00").millis).mark)
    }

    /** From 02:00 the clock in Berlin goes on at 03:00 that night, so 02:30 is 03:30, and still to come at 03:10. */
    @Test
    fun theMomentDecidesNotTheTimeOnTheClock() {
        val now = phone("2028-03-26T03:10", "Europe/Berlin")
        val state = ReminderState(minute("2028-03-26T02:30"), ReminderRule.markNow(now))
        val alarm = checkNotNull(ReminderRule.alarmAt(now, state))
        assertEquals(phone("2028-03-26T03:30", "Europe/Berlin").millis, alarm.atMillis)
        assertNull("It shows once", ReminderRule.alarmAt(now.copy(millis = alarm.atMillis), ReminderRule.dealtWith(now.copy(millis = alarm.atMillis), state, alarm.atMillis)))
    }

    @Test
    fun whatIsDealtWithNeverMovesTheMarkBack() {
        val now = phone("2027-12-26T12:00")
        val state = ReminderState(7, mark = minute("2027-12-26T11:00"), snoozeEnd = 5, showing = 4)
        assertEquals(state.copy(snoozeEnd = null), ReminderRule.dealtWith(now, state, phone("2027-12-24T09:00").millis))
        assertEquals(minute("2027-12-26T11:30"), ReminderRule.dealtWith(now, state, phone("2027-12-26T11:30").millis).mark)
    }
}
