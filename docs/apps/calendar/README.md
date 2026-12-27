# Calendar

Documents for Calendar (`app.shkriuss.calendar`): keep your events, once
or repeating, in calendars you name, with reminders, beside the Georgian
public holidays and the main Orthodox feasts.

Pages:

- [Specification](spec.md): every screen, time zones, repeats and single
  dates, when an event reminds, how the holidays are worked out, the data
  and its limits, deleting and the wipe, what happens when something goes
  wrong, backup contents, sync, permissions and TalkBack notes, and what
  is out of scope for version 1.

Decisions:

- [ADR 0055](../../adr/0055-events-keep-their-clock-time-and-time-zone.md):
  events keep their clock time and time zone.

Code:

- `android/feature/calendar`: the data and logic, with the holidays and
  the reminders. The screens, backup and restore and sync come next.
- `android/app/calendar`: the app. Until the screens come, it shows one
  line.
- What changed:
  [CHANGELOG.md](../../../android/app/calendar/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
