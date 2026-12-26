# 0055 Events keep their clock time and time zone

- Status: Accepted
- Date: 2026-12-25
- Source: the specification of Calendar
  ([spec.md](../apps/calendar/spec.md#time)). On 2026-12-25 the owner
  decided that an event stays at its real moment when the phone changes
  its time zone, and that each event remembers its time zone. Claude
  proposed how it is stored.

## Context

- Reminders, Tasks and Repairs store a date and a clock time with no time
  zone: 09:00 is 09:00 wherever the phone is. That fits a pill or a task.
- An event is often shared with other people: a call, a flight, a
  meeting. Its moment is fixed by a place, not by the phone.
- An event repeats. "Every Friday at 14:00 in Berlin" is not a fixed
  number of hours after the last one: Berlin's clock changes twice a year.
- Countries change their clock rules, sometimes with a few weeks' notice.
  The rules reach the phone with an Android update.
- The time zone of an old event cannot be worked out later if it was not
  stored.
- What a stored value means cannot change later without a new data
  version and a reader for the old one
  ([backup-format.md](../architecture/backup-format.md#the-data-version)).

## Decision

1. An event that is not all day stores its start and its end as a date and
   a time on the clock, and one time zone for both, by its name in the
   IANA time zone database, such as `Asia/Tbilisi`.
2. The moment is worked out from these each time, with `java.time`. It is
   never stored in a record, a backup or sync.
3. The repeat counts days in the event's own time zone.
4. An all-day event stores dates only. It is on the same dates everywhere.
5. A clock time that does not exist moves later by the jump of the clock,
   and one that happens twice is the first, as in Reminders.
6. A name that the phone does not know is kept as it is. The times then
   count in the phone's own zone.
7. Reminders and Tasks do not change.

## Options rejected

- **The clock time alone, with no time zone**, as in Reminders and Tasks.
  The owner chose against it: an event made in Tbilisi for 14:00 would
  show at 14:00 in Berlin too.
- **The moment alone, in UTC.** A repeating event would move by an hour on
  the clock when summer time starts. An event of next year would be wrong
  once a country changes its rules.
- **The moment and the clock time together.** The two could contradict
  each other after a change of the rules, an edit or sync.
- **The offset, such as +04:00, in place of the name.** It does not say
  when the clock changes.
- **A second time zone for the end**, as for a flight. Left out of the
  first version to keep the form small.

## Consequences

- Two phones with different versions of the time zone data can show an
  event at different times until both are updated.
- Every search for the events of a day must look one or two days further
  on each side, since the event's date and the phone's date can differ.
- A later import of calendar files fits: they store a clock time and the
  name of a time zone too.
- A second time zone for the end would need a new data version.
- Tests cover both changes of the clock, an event seen from another time
  zone and on another date, an end that falls before its start through a
  jump, and a name that is not known.
