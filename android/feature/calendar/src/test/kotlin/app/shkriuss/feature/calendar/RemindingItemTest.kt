package app.shkriuss.feature.calendar

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When an item reminds, and what its timing key holds (docs/apps/calendar/spec.md, "When it reminds"), with no database and no Android. */
class RemindingItemTest {
    private fun reminding(timing: Timing, vararg reminders: Int, own: Set<LocalDate> = emptySet()): RemindingItem =
        RemindingItem(item("the-item", timing).copy(reminders = reminders.toList()), own)

    /** 1 day and 15 minutes before, as in the spec's table. */
    private val standup = reminding(STANDUP, 15, 1_440)

    private fun at(text: String, zone: ZoneId = TBILISI): Long = millisOf(LocalDateTime.parse(text), zone)

    private fun moment(text: String, day: String, zone: ZoneId = TBILISI) = ReminderMoment(at(text, zone), day(day))

    /** What shows from [start] on, [count] times, when each one shows at its moment. */
    private fun RemindingItem.shows(start: String, count: Int, zone: ZoneId = TBILISI): List<ReminderMoment> =
        generateSequence(first(at(start, zone), zone)) { first(it.atMillis, zone) }.take(count).toList()

    // The rule.

    @Test
    fun theExamplesOfTheSpecification() {
        val expected = listOf(
            moment("2026-11-15T14:00", "2026-11-16"),
            moment("2026-11-16T13:45", "2026-11-16"),
            moment("2026-11-18T14:00", "2026-11-19"),
            moment("2026-11-19T13:45", "2026-11-19"),
            moment("2026-11-29T14:00", "2026-11-30"),
        )
        assertEquals(expected, standup.shows("2026-11-14T09:00", 5))
        val birthday = reminding(once(allDay(day("2026-11-20"))), -540)
        assertEquals(listOf(moment("2026-11-20T09:00", "2026-11-20")), birthday.shows("2026-11-14T09:00", 5))
    }

    @Test
    fun dueOnesComeFirstAndOnlyTheLatest() {
        val now = CalendarClock(at("2026-11-16T16:00"), TBILISI)
        assertEquals(moment("2026-11-16T13:45", "2026-11-16"), standup.next(at("2026-11-15T09:00"), snooze = null, now))
        assertEquals(moment("2026-11-18T14:00", "2026-11-19"), standup.next(at("2026-11-16T13:45"), snooze = null, now))
    }

    @Test
    fun aSnoozeShowsAtItsEndUnlessAReminderComesFirst() {
        val snooze = moment("2026-11-16T13:55", "2026-11-16")
        assertEquals(snooze, standup.next(at("2026-11-16T13:45"), snooze, CalendarClock(at("2026-11-16T13:46"), TBILISI)))
        assertEquals("Also once it passed", snooze, standup.next(at("2026-11-16T13:45"), snooze, CalendarClock(at("2026-11-16T15:00"), TBILISI)))
        val late = moment("2026-11-18T14:05", "2026-11-16")
        assertEquals(moment("2026-11-18T14:00", "2026-11-19"), standup.next(at("2026-11-16T13:45"), late, CalendarClock(at("2026-11-16T13:46"), TBILISI)))
        assertEquals("One that is due comes before it", moment("2026-11-18T14:00", "2026-11-19"), standup.next(at("2026-11-16T13:45"), snooze, CalendarClock(at("2026-11-18T14:00"), TBILISI)))
    }

    @Test
    fun ofTwoOnOneMomentTheOccurrenceThatStartsFirstCounts() {
        // Every day at 14:00: a day before, and at the start.
        val daily = reminding(Timing(timed(NOV_16, "14:00", "15:00"), EventRepeat(RepeatKind.DAILY)), 0, 1_440)
        val both = moment("2026-11-17T14:00", "2026-11-17")
        assertEquals(both, daily.first(at("2026-11-16T14:00"), TBILISI))
        assertEquals(both, daily.latest(at("2026-11-16T14:00"), at("2026-11-17T18:00"), TBILISI))
        // A snooze about the 16th that ends then: the 16th starts first.
        val snooze = moment("2026-11-17T14:00", "2026-11-16")
        assertEquals(snooze, daily.next(at("2026-11-16T14:00"), snooze, CalendarClock(at("2026-11-17T13:50"), TBILISI)))
    }

    @Test
    fun aPhoneThatWasOffForYearsFindsTheLatestOne() {
        val yearly = reminding(Timing(allDay(day("1980-02-29")), EventRepeat(RepeatKind.YEARLY, every = 99)), -540)
        assertEquals(moment("1980-02-29T09:00", "1980-02-29"), yearly.latest(at("1979-01-01T00:00"), at("2078-01-01T00:00"), TBILISI))
        val daily = reminding(Timing(timed(day("1970-01-01"), "10:00", "11:00"), EventRepeat(RepeatKind.DAILY, lastDay = day("1990-05-05"))), 15)
        assertEquals(moment("1990-05-05T09:45", "1990-05-05"), daily.latest(RemindingItem.BEFORE_EVERY_REMINDER, at("2026-11-16T09:30"), TBILISI))
        assertNull(daily.latest(at("1990-05-05T09:45"), at("2026-11-16T09:30"), TBILISI))
    }

    @Test
    fun theFirstReminderThereCanBeIsAfterTheEarliestOne() {
        // Four weeks before 00:00 on 1 January 1970, in the zone that is furthest ahead.
        val zone = ZoneId.of("Pacific/Kiritimati")
        val first = reminding(once(timed(day("1970-01-01"), "00:00", "01:00", zone)), 40_320)
        assertEquals(first.first(Long.MIN_VALUE / 2, zone), first.latest(RemindingItem.BEFORE_EVERY_REMINDER, 0, zone))
    }

    @Test
    fun nothingComesAfterTheLastDayOrTheLastDateThereIs() {
        val ends = reminding(STANDUP.copy(repeat = STANDUP.repeat?.copy(lastDay = day("2026-11-19"))), 15)
        assertEquals(2, ends.shows("2026-11-14T09:00", 10).size)
        val last = reminding(Timing(timed(day("9999-12-20"), "10:00", "11:00"), EventRepeat(RepeatKind.DAILY)), 15)
        assertEquals(12, last.shows("9999-12-19T09:00", 100).size)
        assertNull(last.first(Long.MAX_VALUE / 2, TBILISI))
    }

    // Single dates.

    @Test
    fun aRepeatingEventLeavesOutTheDatesWithARecordOfTheirOwn() {
        val withoutThursday = reminding(STANDUP, 15, 1_440, own = setOf(day("2026-11-19")))
        assertEquals(moment("2026-11-29T14:00", "2026-11-30"), withoutThursday.first(at("2026-11-16T13:45"), TBILISI))
        assertNull(withoutThursday.latest(at("2026-11-16T13:45"), at("2026-11-20T00:00"), TBILISI))
        assertEquals("An Undo can bring it back", moment("2026-11-18T14:00", "2026-11-19"), withoutThursday.firstOfAnyDate(at("2026-11-16T13:45"), TBILISI))
        assertFalse(withoutThursday.takesPlaceOn(day("2026-11-19")))
        assertTrue(withoutThursday.takesPlaceOn(day("2026-11-30")))
        assertFalse("Not a day of the repeat", withoutThursday.takesPlaceOn(day("2026-11-23")))
    }

    @Test
    fun anEventThatDoesNotRepeatRemindsWhateverRecordsThereAre() {
        val once = reminding(once(timed(NOV_16, "14:00", "15:00")), 15, own = setOf(NOV_16))
        assertEquals(moment("2026-11-16T13:45", "2026-11-16"), once.first(at("2026-11-16T09:30"), TBILISI))
        assertTrue(once.takesPlaceOn(NOV_16))
        assertFalse(once.takesPlaceOn(day("2026-11-17")))
    }

    @Test
    fun aChangedOccurrenceIsAboutItsOriginalDay() {
        val moved = changedItem("changed", "standup", day("2026-11-19"), timed(day("2026-11-20"), "10:00", "11:00")).copy(reminders = listOf(15, 1_440))
        assertEquals(
            listOf(moment("2026-11-19T10:00", "2026-11-19"), moment("2026-11-20T09:45", "2026-11-19")),
            RemindingItem(moved).shows("2026-11-18T15:00", 5),
        )
        assertTrue(RemindingItem(moved).takesPlaceOn(day("2026-11-19")))
        assertFalse(RemindingItem(moved).takesPlaceOn(day("2026-11-20")))
    }

    // The clock and the time zone.

    @Test
    fun inAnotherTimeZoneAnEventKeepsItsMomentAndAnAllDayOneItsClockTime() {
        assertEquals(at("2026-11-16T10:45", BERLIN), standup.first(at("2026-11-16T09:30"), BERLIN)?.atMillis)
        val birthday = reminding(once(allDay(day("2026-11-20"))), -540)
        assertEquals(moment("2026-11-20T09:00", "2026-11-20", BERLIN), birthday.first(at("2026-11-16T09:30"), BERLIN))
        assertEquals("Shown in Tbilisi, it is still to come in Berlin", moment("2026-11-20T09:00", "2026-11-20", BERLIN), birthday.first(at("2026-11-20T09:00"), BERLIN))
    }

    @Test
    fun aTimeZoneThatThePhoneDoesNotKnowCountsAsThePhones() {
        val span = Span(NOV_16, NOV_16, Times(14 * 60, 15 * 60, "Mars/Base"))
        assertEquals(moment("2026-11-16T13:45", "2026-11-16", BERLIN), reminding(once(span), 15).first(at("2026-11-16T09:30"), BERLIN))
    }

    @Test
    fun aDayBeforeIs24HoursAndForAnAllDayEventADateOnTheClock() {
        // The clocks go forward on Sunday 28 March 2027, at 02:00, and back on Sunday 31 October 2027, at 03:00.
        val timed = reminding(once(timed(day("2027-03-28"), "14:00", "15:00", BERLIN)), 1_440)
        assertEquals(at("2027-03-27T13:00", BERLIN), timed.first(at("2027-03-01T00:00", BERLIN), BERLIN)?.atMillis)
        val allDay = reminding(once(allDay(day("2027-03-29"))), 1_440 + 360)
        assertEquals(at("2027-03-27T18:00", BERLIN), allDay.first(at("2027-03-01T00:00", BERLIN), BERLIN)?.atMillis)
        val onTheDay = reminding(once(allDay(day("2027-10-31"))), -540)
        assertEquals(at("2027-10-31T09:00", BERLIN), onTheDay.first(at("2027-10-01T00:00", BERLIN), BERLIN)?.atMillis)
    }

    @Test
    fun aClockTimeThatTheDayDoesNotHaveMovesByTheJump() {
        // 150 minutes after midnight on the day without 02:30.
        val allDay = reminding(once(allDay(day("2027-03-28"))), -150)
        assertEquals(at("2027-03-28T03:30", BERLIN), allDay.first(at("2027-03-01T00:00", BERLIN), BERLIN)?.atMillis)
        // On the day with two of them, the first.
        val twice = reminding(once(allDay(day("2027-10-31"))), -150)
        assertEquals(at("2027-10-31T00:30", BERLIN) + 2 * 3_600_000, twice.first(at("2027-10-01T00:00", BERLIN), BERLIN)?.atMillis)
    }

    @Test
    fun aDayThatATimeZoneLeftOutShowsOnce() {
        // Samoa had no 30 December 2011. The reminders of the 30th and the 31st fall on one moment.
        val apia = ZoneId.of("Pacific/Apia")
        val daily = reminding(Timing(allDay(day("2011-12-28")), EventRepeat(RepeatKind.DAILY)), -540)
        val expected = listOf("2011-12-28", "2011-12-29", "2011-12-30", "2012-01-01")
        assertEquals(expected.map(::day), daily.shows("2011-12-27T12:00", 4, apia).map { it.day })
        assertEquals(day("2011-12-30"), daily.latest(at("2011-12-29T12:00", apia), at("2011-12-31T12:00", apia), apia)?.day)
    }

    /**
     * Random items, marks and clocks against every reminder there is, worked
     * out one by one with no search: each repeat, own days, all day or not,
     * in time zones far apart.
     */
    @Test
    fun theSearchFindsWhatEveryDateOneByOneGives() {
        val random = Random(20261116)
        val zones = listOf("Asia/Tbilisi", "Europe/Berlin", "Pacific/Kiritimati", "Etc/GMT+12", "Pacific/Apia", "America/St_Johns", "Australia/Lord_Howe").map(ZoneId::of)
        repeat(3_000) { round ->
            val start = LocalDate.of(2011, 1, 1).plusDays(random.nextLong(700))
            val allDay = random.nextInt(3) == 0
            val days = random.nextLong(3)
            val span = if (allDay) {
                allDay(start, start.plusDays(days))
            } else {
                Span(start, start.plusDays(days + 1), Times(random.nextInt(1_440), random.nextInt(1_440), zones.random(random).id))
            }
            val kind = RepeatKind.entries.randomOrNull(random)?.takeIf { random.nextInt(5) > 0 }
            val repeat = kind?.let {
                val weekdays = if (it == RepeatKind.WEEKLY) DayOfWeek.entries.shuffled(random).take(1 + random.nextInt(3)).toSet() + start.dayOfWeek else emptySet()
                EventRepeat(it, 1 + random.nextInt(4), weekdays, start.plusDays(random.nextLong(900)).takeIf { random.nextBoolean() })
            }
            val timing = Timing(span, repeat)
            val phone = zones.random(random)
            val minutes = List(1 + random.nextInt(3)) { if (allDay) random.nextInt(-1_439, 40_321) else random.nextInt(0, 40_321) }.distinct().sorted()
            // Far enough for the first date after the latest mark.
            val dates = Repeats.originalDays(timing, start).takeWhile { it < start.plusDays(if (kind == RepeatKind.YEARLY) 4_000 else 1_400) }.toList()
            val own = if (repeat == null) emptySet() else dates.filter { it < start.plusDays(1_200) && random.nextInt(4) == 0 }.toSet()
            val item = RemindingItem(item("i", timing).copy(reminders = minutes), own)

            val every = dates.filter { it !in own }.flatMap { date ->
                minutes.map { before ->
                    val moment = if (allDay) {
                        date.atStartOfDay().minusMinutes(before.toLong()).atZone(phone).toInstant()
                    } else {
                        Occurrences.of(item.item, date, null, phone).moments.start.minusSeconds(before * 60L)
                    }
                    ReminderMoment(moment.toEpochMilli(), date)
                }
            }.sortedWith(compareBy({ it.atMillis }, { it.day }))
            val mark = millisOf(start.atStartOfDay().minusDays(40)) + random.nextLong(1_000L * 86_400_000)
            val now = mark + random.nextLong(200L * 86_400_000)

            assertEquals("Round $round: first", every.firstOrNull { it.atMillis > mark }, item.first(mark, phone))
            val due = every.filter { it.atMillis in (mark + 1)..now }
            assertEquals("Round $round: latest", due.firstOrNull { it.atMillis == due.last().atMillis }, item.latest(mark, now, phone))
            dates.take(50).forEach { assertEquals("Round $round: $it", it !in own, item.takesPlaceOn(it)) }
        }
    }

    // The timing key.

    @Test
    fun theTimingKeyIsNumbersAndTheTimeZone() {
        assertEquals("20773 20773 840 900 Asia/Tbilisi 2 2 9 - 15,1440", standup.timingKey)
        assertEquals("20777 20777 - - - - - - - -540", reminding(once(allDay(day("2026-11-20"))), -540).timingKey)
    }

    @Test
    fun everyPartOfTheTimingAndEachReminderChangesTheKeyAndNothingElseDoes() {
        val item = standup.item
        val (span, repeat) = item.timing
        val other = listOf(
            span.startingOn(day("2026-11-19")),
            span.copy(endDay = day("2026-11-17")),
            span.copy(times = span.times?.copy(startMinute = 1)),
            span.copy(times = span.times?.copy(endMinute = 1)),
            span.copy(times = span.times?.copy(zone = "Europe/Berlin")),
            span.copy(times = null),
        ).map { Timing(it, repeat) } + listOf(
            repeat?.copy(kind = RepeatKind.DAILY),
            repeat?.copy(every = 1),
            repeat?.copy(weekdays = setOf(DayOfWeek.MONDAY)),
            repeat?.copy(lastDay = day("2027-06-30")),
            null,
        ).map { Timing(span, it) }
        val keys = other.map { item.copy(timing = it).timingKey } + listOf(listOf(15), listOf(15, 1_441), listOf(5, 15, 1_440)).map { item.copy(reminders = it).timingKey }
        assertEquals("Each is another one", keys.size, (keys + standup.timingKey).toSet().size - 1)
        assertEquals(standup.timingKey, item.copy(title = "Other", place = "Other", note = "Other", calendarId = "other", createdAt = 5).timingKey)
        assertNotEquals(standup.timingKey, item.copy(reminders = emptyList()).timingKey)
    }

    @Test
    fun theLongestTimingKeyFitsIntoThePhoneOnlyFile() {
        val longestZone = ZoneId.getAvailableZoneIds().maxBy { it.length }
        val span = Span(StoredDays.LAST, StoredDays.LAST, Times(1_439, 1_439, longestZone))
        val key = reminding(Timing(span, EventRepeat(RepeatKind.WEEKLY, 99, DayOfWeek.entries.toSet(), StoredDays.LAST)), 40_318, 40_319, 40_320).timingKey
        assertTrue("$key has ${key.length} characters", key.length <= 120)
        // A stored name of a time zone has 64 characters at most (table `event`).
        assertTrue(key.length - longestZone.length + 64 <= ReminderMemory.LONGEST_KEY)
    }
}
