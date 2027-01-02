# Calendar changelog

Calendar (`app.shkriuss.calendar`) keeps your events, once or repeating,
in calendars you name, with reminders, beside the Georgian public holidays
and the main Orthodox feasts. Its specification is
[docs/apps/calendar/spec.md](../../../docs/apps/calendar/spec.md).

## Unreleased

Not released yet.

- Three places to go to:
  - **Month**: a month with a dot for each event, in the colour of its
    calendar and a line for a public holiday or a feast, and the chosen
    day with all that takes place on it.
  - **Upcoming**: the next 12 months, day by day, with their events,
    public holidays and feasts.
  - **Settings**: your calendars, which of them show, whether public
    holidays and feasts show, backup and restore, sync, the recovery key,
    the app lock, the version, and **Licences**: the parts made by others
    that Calendar contains, each with its notice and its licence.
- A tap on an event opens it, with its repeat, its reminders, its time
  zone, its place and its note. From there you change it or delete it.
- On a wide screen the month and the chosen day stand side by side.
- Everything Calendar stores is in one database on the phone: calendars,
  events, single dates that were changed or cancelled, and what is shown.
- If Calendar cannot read its data any more, it says so and asks before it
  puts the damaged file aside and starts anew. Then you can restore your
  latest backup, or turn on sync. Settings can delete the file that was
  put aside.
- **Make a backup** writes one encrypted file with your calendars, every
  event with its changed and deleted dates, and what is shown, to the
  place you pick, and reads it again to check it. What you deleted before
  is wiped first, so the new backup does not hold it. A backup and a
  restore go on when you tap a reminder meanwhile. If Calendar is closed
  before one is done, it says so when you open it again.
- **Restore a backup** checks the whole file, says when it was made and
  how many events it holds, and asks. Of each record the newer edit
  stays, so nothing is lost and nothing is there twice, also when you
  restore the same file again. If it cannot finish, nothing changes.
- After a restore the reminders of its events are set at once. One whose
  time passed before the restore does not show.
- **Sync** keeps your calendars and events the same on your phones,
  through the Sync app and a server of your own. It is off until you turn
  on **Sync with your server**. The server gets only locked records. Of
  two changes of the same event, or of the same single date, the later one
  wins. An event deleted on one phone goes on the others once its **Undo**
  has ended.
- If an event is deleted on one phone and one of its dates is changed on
  another, that date stays on every phone as an entry of its own. If an
  event is changed on a phone that has not seen its deletion yet, it comes
  back on every phone, without the changes of its single dates.
- With sync on, every phone reminds you, each at the right moment for its
  own time zone. **Snooze 10 min** counts only on the phone where you tap
  it. When an event is moved or deleted on one phone, its notification
  goes on the others too.
- The **recovery key** comes when it is first needed: for a backup, a
  restore, sync or the **app lock**. One made in another app of the suite works
  here too.
- An event keeps its clock time and its time zone. Summer time, a trip,
  or new rules for a time zone never change what you typed.
- Repeats work every day, week, month and year, with an end, and one
  date can be changed or deleted alone.
- The Georgian public holidays and the main Orthodox feasts are worked
  out on the phone, Easter too. The tests compare them with published
  dates. The list of public holidays is not compared with the law yet.
- Month and Upcoming move on at midnight and with the time zone.
- The form asks before it closes with changes, and before a new repeat
  leaves out a date you had changed. If it cannot be saved, it stays or
  opens again, and shows why. You find a time zone by typing its city.
- Each calendar has a name and one of eight colours, and can be hidden.
- Deleting one date, an event or a calendar offers **Undo**, also under
  the buttons of an event or a form that you open meanwhile. When the Undo
  ends, what was deleted is wiped. At every start Calendar wipes what a
  stop left. A tap on **Delete** counts, also if you leave Calendar at
  once.
- Reminders of events. Calendar explains why it needs notifications
  before Android asks, and a line in Month and Upcoming says so while they
  are off.
  - An event has up to three reminders, and Calendar shows each at its
    minute, as a notification with the title, the time and the place, and
    the button **Snooze 10 min**. A tap opens the event on its day.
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
    storage was full and Android stopped Calendar meanwhile. One that you
    snoozed with Android's own button comes back with **Snooze 10 min**
    still working, also if Calendar started meanwhile.
- Every screen and dialog of Calendar is behind the app lock, and a test
  checks it for each.
- Permissions: the three for reminders and the two of the app lock's
  screens
  ([permissions.md](../../../docs/security/permissions.md#calendar-appshkriusscalendar)).
  No network, no contacts, no place, no storage, and never Android's own
  calendar.
- No other app can reach any part of Calendar but its screen, the two
  parts of the handover between apps and the courier provider of sync.
  The handover gives another app of the suite its keys only when you allow
  it on Calendar's screen, and the courier provider answers only the Sync
  app.
