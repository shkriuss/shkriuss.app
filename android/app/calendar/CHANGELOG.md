# Calendar changelog

Calendar (`app.shkriuss.calendar`) keeps your events, once or repeating,
in calendars you name, with reminders, beside the Georgian public holidays
and the main Orthodox feasts. Its specification is
[docs/apps/calendar/spec.md](../../../docs/apps/calendar/spec.md).

## Unreleased

Not released yet.

- The app starts, and shows one line: "Calendar's screens are not built
  yet." The screens replace it.
- Everything Calendar stores is in place, behind the screens that come
  next: calendars, events, single dates that were changed or cancelled,
  and what is shown, in one database on the phone.
- An event keeps its clock time and its time zone. Summer time, a trip,
  or new rules for a time zone never change what you typed.
- Repeats work every day, week, month and year, with an end, and one
  date can be changed or deleted alone.
- The Georgian public holidays and the main Orthodox feasts are worked
  out on the phone, Easter too. The tests compare them with published
  dates. The list of public holidays is not compared with the law yet.
- The rules of the specification work as plain code, with tests: the
  limits of every value; Month and Upcoming, which move at midnight and
  with the time zone; the event form, which asks before it closes with
  changes, and before a new repeat leaves out a date you had changed;
  the time zones and their search; and the calendars, each with a
  colour, that can be hidden.
- Deleting one date, an event or a calendar offers **Undo**. When the
  Undo ends, what was deleted is wiped. At every start Calendar wipes
  what a stop left.
- The reminders of events work behind the screens that come next. Until
  then no event can be typed in, so none shows.
  - An event has up to three reminders, and Calendar shows each at its
    minute, as a notification with the title, the time and the place, and
    the button **Snooze 10 min**.
  - A reminder that could not show in time, because the phone was off,
    shows as soon as it can: the latest one, once.
  - Reminders follow summer time, a new time zone and a clock that is set
    anew. They are set again after a restart of the phone and after an
    update.
  - A date that you changed alone has reminders of its own, and one that
    you deleted alone reminds no more.
  - While the app lock is on, a notification shows nothing of the event,
    unless **Show the text in notifications** is on.
  - If a reminder cannot be shown, a notice says so in its place.
  - A reminder on screen stays until you answer it, also if the phone's
    storage was full and Android stopped Calendar meanwhile.
- Every screen of Calendar is behind the app lock, and a test checks it
  for every screen, from now on.
- Permissions: the three for reminders and the two of the app lock's
  screens
  ([permissions.md](../../../docs/security/permissions.md#calendar-appshkriusscalendar)).
  No network, no contacts, no place, no storage, and never Android's own
  calendar.
- No other app can reach any part of Calendar but its screen, the two
  parts of the handover between apps and the courier provider of sync.
  The handover gives nothing, since Calendar keeps no recovery key yet,
  and the courier provider answers nothing until Calendar syncs.
