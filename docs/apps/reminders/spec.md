# Reminders: specification

What Reminders does, screen by screen, what it stores, when a reminder
shows, and what goes into its backup. Where Water already decided a
part, this page links to [Water's specification](../water/spec.md) and
says only what differs. If this page is wrong, or silent on something
that is not small, the fix is a change to this page first, agreed with
the owner.

- Package `app.shkriuss.reminders`. App name in keys and backups:
  `reminders`. Modules `android/feature/reminders` and
  `android/app/reminders`.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Reminders is for

Reminders shows a notification with your title at the time you set:
once, or again every day, week, month or year. It keeps everything on
your phone, with no account and no network. If you turn on sync, the
Sync app carries your reminders, encrypted, to your other phones.

## At a glance

| Part | Choice |
|---|---|
| Screens | Upcoming, Past, Settings, and the reminder form |
| Stored | Reminders, in one record table, `reminder` |
| Repeats | Once, every day, every week on chosen days, every month, every year |
| Times | The phone's local time. No time zone is stored. |
| Notification buttons | **Done** and **Snooze 10 min** |
| Missed reminders | Shown late, once: the latest missed time of each reminder |
| Backup | Data version 1. One record type. No files. |
| Sync | Off at first. Every reminder, through the Sync app. Every phone reminds ([Sync](#sync)). |
| Permissions | The five of Water. No network. |

## As in Water

Each part below is as Water's spec says, with the change named.

| Part of Water's spec | What differs in Reminders |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `RemindersActivity`. The destinations are **Upcoming** (the start), **Past** and **Settings**. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | It comes after every save while Android has not asked (`NotAsked`), also after **Not now** at an earlier save, and from **Allow**. The text: "Reminders shows each reminder as a notification. Android asks next whether Reminders may show notifications." The reminder is saved either way. |
| [Settings screen](../water/spec.md#settings-screen) | Only the sections Backup, Sync, Security and About. Reminders has no settings of its own: the snooze is fixed. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Reminders", "drinks" becomes "reminders": "It holds 42 reminders." The file name: `reminders-2026-11-16.shkbackup`. |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Reminders keeps a list of its own, with its notices and licence texts ([Decided by the owner](#decided-by-the-owner), point 12). |
| [The database](../water/spec.md#the-database) | `reminders.db`, version 2, the table [`reminder`](#table-reminder), `change_counter` and the seven `sync_` tables. Version 2 adds the `sync_` tables: the step from version 1 creates them empty and changes no record. |
| [A damaged file](../water/spec.md#a-damaged-file) | The same, for `reminders.db`. "Water" becomes "Reminders", "drinks" becomes "reminders". The words about reminders that may not come stay. |
| [On this phone only](../water/spec.md#on-this-phone-only) | Its first row is [Reminders' own file](#on-this-phone-only). The `sync_` tables are in `reminders.db`. |
| [Files](../water/spec.md#files) | Nothing: no files, the pending file key move finished at once, with the same warning. |
| [The recovery key when first needed](../water/spec.md#the-recovery-key-when-first-needed) | See [The recovery key](#the-recovery-key). |
| [Permissions](../water/spec.md#permissions) | The same five and the same manifest rules. Exported: `RemindersActivity`, and the handover screen and status provider of `core/security`, authority `app.shkriuss.reminders.keeper`. Both are open to every app, with no permission, but answer only apps of the suite signed with the same key ([ADR 0041](../../adr/0041-the-handover-between-apps.md)). Also the courier provider of `core/sync-client`, authority `app.shkriuss.reminders.courier`, which answers only the Sync app ([The courier provider](#the-courier-provider)). `<queries>` names the Sync app's two courier authorities. |
| [TalkBack](../water/spec.md#talkback-and-accessibility) | Reminders' own points are in [TalkBack](#talkback). |
| [Limits of Android](../../architecture/notifications.md#limits-of-android) and [reminders.md](../../user/reminders.md) | After them, Reminders shows the latest missed time late. |

## Words used on this page

- **Occurrence.** One local date and time that a reminder's repeat
  gives. A one-time reminder has one.
- **Moment.** Where an occurrence falls, in the phone's time zone now.
- **Late.** Shown more than one minute after its moment.
- **The mark.** On this phone, the latest occurrence of a reminder that
  is dealt with, as a local date and minute.
- **Upcoming.** A reminder with an occurrence after its mark, or with a
  snooze. **Past**: a one-time reminder that is not upcoming.

## Screens

### Upcoming

1. Top bar: "Upcoming".
2. While a reminder is upcoming and notifications cannot show, a line
   and a button at the top, as [Water's reminder line](../water/spec.md#today):

   | State | The line says | Button |
   |---|---|---|
   | `NotAsked` | "Reminders may not show notifications yet." | **Allow** |
   | `Denied` | "Notifications are off for Reminders. Your reminders are silent." | **Open settings** |
   | `ChannelOff` | "Reminders are turned off in Android's settings. Your reminders are silent." | **Open settings** |

3. One row per upcoming reminder, soonest first. At the same moment, the
   one created first. The title, then when it shows next and its repeat:
   "Today, 09:00 · Every day", "Tomorrow, 09:00 · Every day", "Wed 18
   Nov, 18:30 · Mon, Wed, Fri". The year shows when it is not this
   year. When a snooze ends before the next occurrence: "Snoozed until
   09:12". Due and not shown yet: "Now". A tap opens the form.
4. With none: "No reminders yet. Tap Add a reminder to make one."
5. A floating button, "Add a reminder", opens an empty form.

### Past

1. Top bar: "Past", with **Delete all** while the list is not empty: a
   bin icon, which TalkBack reads "Delete all".
2. One row per past reminder, newest first: the title, and "Mon 16 Nov,
   14:00". The year shows when it is not this year. A tap opens the
   form.
3. With none: "No past reminders. A one-time reminder moves here after
   it shows."
4. **Delete all** asks "Delete all past reminders?", "This deletes 12
   reminders.", with **Delete** and **Cancel**. Then a snackbar, "12
   reminders deleted", with **Undo**. A **Delete all** or an **Undo**
   that the database refuses, as on a full disk, changes nothing: the
   snackbar says "Could not change your reminders. Try again.", with no
   **Undo**.

Both lists, by width: under 840dp one list, with the form as a bottom
sheet. From 840dp `ShkListDetailScaffold`: the list, 360dp wide, and the
form beside it, or "Choose a reminder."

### When the database cannot be read

As in [Water](../water/spec.md#when-the-database-cannot-be-read), with
"Could not open your reminders.":

1. Upcoming and Past show it in place of their list. Upcoming then has
   no line about notifications, and Past no **Delete all**. **Add a
   reminder** stays.
2. The open form stays, with what you typed, and so do the question of
   **Delete all** and a snackbar with its **Undo**.
3. A tap on a notification opens Upcoming, and no form.

### The reminder form

"New reminder" or "Edit reminder", from top to bottom:

1. **Title**: a one-line field, empty at the start. For a new reminder
   the keyboard opens on it. The form of an existing reminder opens
   without the keyboard. The field asks the keyboard not to learn what
   is typed (`IME_FLAG_NO_PERSONALIZED_LEARNING`). The keyboard still
   suggests and corrects.
2. **Repeat**: a `ShkRadioGroup`: Once, Every day, Every week, Every
   month, Every year.
3. **Date**, for Once, Every month and Every year: "Mon 16 Nov 2026". A
   tap opens `ShkDatePicker`, from today to 31 Dec 2100.
4. **Days**, for Every week: seven `ShkFilterChip`s, "Mon" to "Sun",
   from the phone's first day of the week.
5. **Time**: "09:00". A tap opens `ShkTimePicker`.
6. A line with what the form gives: "Next: Wed 18 Nov, 18:30".
7. **Save** and **Cancel**, and **Delete** when editing.

A new reminder is Once, today, at the next full hour (at 23:10,
tomorrow at 00:00). Choosing Every week selects the day of the date.

1. The title has 1 to 200 characters, counted as Unicode code points,
   without spaces at either end:
   "Enter a title." or "A title has at most 200 characters."
2. For Once, the date and time must be later than the current minute.
   The picker refuses an earlier time with "That time has passed.", and
   so does Save if the time passed while the form was open. A change of the
   title alone keeps a past time. The moment decides
   ([Occurrences](#occurrences)): at 03:10 on the day the clock jumps
   from 02:00 to 03:00, 02:30 is the moment 03:30, still to come, so the
   form takes it.
3. For Every week, at least one day: "Choose at least one day."
4. At most 500 reminders that are not deleted: "Reminders keeps 500
   reminders. Delete one to add another." The form checks it when it
   adds one. A restore can bring more; the form then adds none until
   the count is under 500.
5. A wrong field shows its words under it, and Save does nothing. Save
   with no change writes nothing. Otherwise a snackbar: "Reminder set
   for Wed 18 Nov, 18:30."
6. A save that the database refuses, as on a full disk, changes
   nothing. The form stays open with what was typed, and says above its
   buttons: "Could not save the reminder. Try again." A snackbar would
   go away by itself. The form scrolls to the words, as it does to those
   of point 4, and they stay until the next Save.
7. **Cancel** writes nothing. Back, a swipe down or a tap outside does
   the same when nothing changed. With a change, or while the form says
   that its save was refused (points 4 and 6), they ask "Discard your
   changes?", with **Discard** and **Keep editing**, as in
   [Meals](../meals/spec.md#the-meal-form). While Save writes, they close
   the form at once, and the save goes on. If it is refused, the form
   opens again with what was typed and says why, unless another form
   opened meanwhile. From 840dp, where the form stands beside the list,
   Back asks in the same way, and so does a tap on another reminder or
   on **Add a reminder**: after **Discard** its form opens. A form with
   no change makes way at once, and Back then leaves the screen. Only a
   tap on a notification closes an open form with no question, and what
   was typed is gone: it starts the screens anew, as in every app
   ([notifications.md](../../architecture/notifications.md#how-alarms-are-kept-right)).
8. Delete closes the form, with the snackbar "Reminder deleted" and
   **Undo**. A delete or an **Undo** that the database refuses changes
   nothing: the snackbar says "Could not change your reminders. Try
   again.", with no **Undo**. If another form opens as a sheet while a
   snackbar shows, the snackbar moves into the sheet, under the buttons.

## Data

### Table `reminder`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `title` | `TEXT NOT NULL` | The title | 1 to 200 code points, one line, no space at either end |
| `day` | `INTEGER NOT NULL` | Once: the date. A repeat: the date it starts from. Days since 1970-01-01. | 0 to 2932896 (1970-01-01 to 9999-12-31) |
| `minuteOfDay` | `INTEGER NOT NULL` | The time, in minutes after midnight | 0 to 1439 |
| `repeat` | `INTEGER NOT NULL` | 0 once, 1 every day, 2 every week, 3 every month, 4 every year | 0 to 4 |
| `weekdays` | `INTEGER NOT NULL` | Every week: a bit per day, Monday 1, Tuesday 2, Wednesday 4, Thursday 8, Friday 16, Saturday 32, Sunday 64 | 1 to 127 for every week, else 0 |

Date and time are local, as the phone's clock shows them. For Every day
and Every week, `day` is the day the reminder was saved. A deleted
reminder keeps its title: Reminders does not clear the content of a
deleted record. Whether an app does is decided for each app
([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).

### On this phone only

| What | Where |
|---|---|
| For each reminder, by its `id`: the mark (`mark.<id>`, minutes since 1970-01-01 00:00 local), the end of its snooze (`snooze.<id>`) and the time of its notification on screen (`showing.<id>`), both in milliseconds since 1970 UTC. A delete removes all three. | One preferences file, `app.shkriuss.reminders`, in Reminders' private storage. Ids and times only, never a title. |

## When a reminder shows

### Occurrences

1. **Once**: `day` at `minuteOfDay`.
2. **Every day**: each day from `day` on.
3. **Every week**: each day from `day` on whose weekday is chosen.
4. **Every month**: each month from that of `day`, on its day of the
   month, or on the last day of a shorter month.
5. **Every year**: each year from that of `day`, on its month and day.
   29 February falls on 28 February in a year without it.

The latest due occurrence and the first pending one are worked out with
date arithmetic from the mark and from now, never by stepping day by day
from `day`. A restored reminder that starts in 1970 or in 9999 costs the
same as one from today.

The moment is the date and time in the phone's time zone of this
moment, with `java.time`. So a reminder follows a new time zone and
summer time by itself. A time that does not exist, when the clock jumps
forward, moves later by the jump: 02:30 becomes 03:30. A time that
happens twice, when the clock goes back, is the first.

The moment decides, not the time on the clock. An occurrence is later
than the mark, or than now, when its moment is later. So at 03:10 on the
day the clock jumps from 02:00 to 03:00, 02:30 is still to come: it
rings at 03:30.

### The mark

1. Saving a new reminder, or a new date, time or repeat, sets the mark
   to the current minute. So a daily 09:00 saved at 09:30 starts
   tomorrow.
2. A reminder with no mark on this phone gets the current minute when
   Reminders first sees it: after a restore, after **Undo**. At a start
   it gets the minute before, because the storage may have refused its
   mark, and Android may have started Reminders for that very reminder.
3. **The mark never stays later than now.** When the `AlarmSource`
   finds the moment of the mark later than now, because the clock was
   set back or the phone moved to a zone further west, it writes the
   current minute in its place, and the reminder counts from now. The
   handler uses the mark capped the same way, and writes it only in its
   step 3. The moment of the mark is found as for an occurrence, so of a
   time that happens twice it is the first: in the hour that happens
   twice when the clocks go back, the mark stays. A time that showed can
   show again, as `core/notify` does for an alarm it marked as fired
   ([notifications.md](../../architecture/notifications.md#how-alarms-are-kept-right)).

### The rule

Each reminder has at most one alarm, with the reminder's `id` as its id.
Pending occurrences are those whose moment is later than the moment of
the mark.

1. **Due first.** If pending occurrences are due, the alarm is at the
   moment of the latest. It has passed, so it fires within seconds: the
   reminder shows late. The older ones are skipped.
2. **Then a snooze.** Otherwise, if a snooze is set, the alarm is at its
   end or at the first pending occurrence, whichever is earlier. Its end
   counts also when it has passed.
3. **Then the next.** Otherwise, at the first pending occurrence.
4. A one-time reminder with neither has no alarm. It is past.

A due alarm so stays named until its handler has written step 3 below, as
[notifications.md](../../architecture/notifications.md#rules-for-the-apps-alarmsource)
asks. Reminders needs no grace minute like
[Water's rule 7](../water/spec.md#when-the-next-reminder-comes).

When the alarm for time T reaches the handler:

1. It reads the reminder and the phone-only file, with the mark no
   later than now ([The mark](#the-mark), point 3). If the rule does not
   give T, it shows nothing, writes nothing more, and ends. That is the
   case when the reminder was deleted or changed in that moment, or a
   later occurrence is due. Otherwise it writes `showing` = T, so that a
   press on the notification counts from the moment it shows.
2. It shows [the notification](#the-notification).
3. It writes: the mark is the later of the mark and T as a local
   minute, and no snooze.

- If reading fails with an error, the rule is not checked. Step 3 is
  written with the mark as the later of the stored mark, if it can be
  read, and T, and it also writes `showing` = T. A press from an older
  notification of the same reminder is then not current: it does not
  count for the time that failed, and it does not remove the notice of
  `core/notify`. The error then goes on to `core/notify`, which shows its
  notice.
- If showing fails with an error, step 3 is still written, and the
  error goes on to `core/notify` in the same way. So a failure never
  names T again.
- If Reminders is stopped before step 3, the rule still gives T at the
  next start, or a later occurrence if one is due by then, and the
  reminder shows then, late if more than a minute passed. If it is
  stopped between steps 2 and 3, it shows once more, unless a press on
  it comes first: that press counts, because `showing` is T, and it
  moves the mark ([the buttons](#the-notification)). A reminder is never
  lost this way.
- After step 3, a second run for T shows nothing: the mark is already at
  T.
- If T is still to come when the handler reads the clock, because the
  clock was set back in that moment, it shows nothing and writes
  nothing. The alarm is set again for T.
- Nothing is written before the rule is checked.

| Change | What follows |
|---|---|
| A new reminder, or a new date, time or repeat | The mark is now. The snooze ends. Its notification goes. |
| A new title only | Nothing more. A notification on screen keeps the old title. |
| **Snooze 10 min** at t, a press that is current | In one write, `showing` goes, the mark moves to at least the notification's time, and a snooze until t + 10 minutes is set. The notification goes. |
| **Done**, a press that is current | In one write, `showing` goes, the mark moves to at least the notification's time, and a snooze ends. The notification goes. Nothing more. |
| The same press a second time | Not current. It only removes its notification, never a newer one. |
| A swipe or a tap | The notification goes. Nothing more. |
| An occurrence comes due during a snooze | It shows. The snooze ends. |
| A delete | Its notification, snooze and entries go. **Undo** counts from now. |
| Sync brings a reminder that is new here, back after a delete, or with a new date, time or repeat | Once its page is written, it counts from that moment: no snooze, and its notification goes ([Sync](#sync)). |
| Sync brings a new title only | Nothing more. |
| Sync brings a delete | As a delete. |

### Examples

"Pills": every day at 09:00. "Call the bank": once, Mon 16 Nov 2026 at
14:00. "Rent": every month on the 31st at 10:00, from Sat 31 Oct 2026.
"Gym": every Mon, Wed and Fri at 18:30. In Tbilisi unless said.

| Case | What shows |
|---|---|
| "Pills" saved on Sun 15 Nov at 09:30 | First on Mon 16 Nov at 09:00 |
| "Gym" saved on Mon 16 Nov at 19:00 | Wed 18 Nov at 18:30 |
| "Rent" | Sat 31 Oct, Mon 30 Nov, Thu 31 Dec, Sun 31 Jan, Sun 28 Feb 2027, Wed 31 Mar 2027 |
| Every year from Tue 29 Feb 2028 | Tue 29 Feb 2028, Wed 28 Feb 2029, Thu 28 Feb 2030, ..., Sun 29 Feb 2032 |
| **Snooze 10 min** at 09:02 | 09:12, and after another snooze 09:22 |
| **Snooze 10 min** at 09:02 arrives twice | The snooze stays at 09:12 |
| **Done** at 09:05, a swipe, or no answer | Tomorrow at 09:00, which replaces an old one on screen |
| The alarm reaches the handler at 09:00:40 | On time. At 09:01:05 it says "Missed: 09:00". |
| The phone off from Mon 08:00 to Wed 11:00 | After the unlock: "Pills", "Missed: 09:00", for Wednesday. Monday and Tuesday are skipped. |
| A restart on Mon at 13:00, the unlock at 15:10 | Nothing before the unlock. Then "Call the bank", "Missed: 14:00". |
| **Force stop** on Mon at 08:00, opened at 12:00 | At 12:00: "Pills", "Missed: 09:00" |
| Reminders is stopped while "Call the bank" is being shown at 14:00 | It shows at the next start, as "Missed: 14:00" if more than a minute passed |
| Monday's "Pills" is snoozed on Tuesday at 08:55. Tuesday's shows at 09:00, and Reminders is stopped before it writes the mark. **Done** on it at the next start. | Nothing more until Wed at 09:00. Done moves the mark and ends the snooze, so neither 09:00 nor the snooze shows again. |
| Snoozed until 09:12, the phone off from 09:10 to 10:00 | After the unlock, the snoozed reminder |
| Monday's "Pills" is still on screen on Tuesday. **Snooze 10 min** at 08:55. | Tue at 09:00, on time. The snooze ends. |
| Private Space locked, or the profile stopped | As with the phone off, once it runs again |
| Notifications not allowed | Alarms fire and marks move on. Android drops the notification. None shows later. |
| Berlin, Sun 28 Mar 2027, every day at 02:30 | That day at 03:30. The next at 02:30. |
| Berlin, Sun 28 Mar 2027, once at 02:30, saved, or brought by sync, a restore or **Undo**, at 03:10 | That day at 03:30 |
| Berlin, Sun 31 Oct 2027, every day at 02:30 | Once, at the first 02:30 |
| "Pills" showed on Mon at 09:00. At 13:00 the phone is in Berlin. | Tue at 09:00, Berlin time |
| "Pills" showed on Mon at 09:00. At 11:00 the phone is in Berlin (08:00 there). | Again on Mon at 09:00, Berlin time |
| The phone off from Mon 07:00 in Berlin, on in Tbilisi at 15:00 | At 15:00: "Pills", "Missed: 09:00" |
| "Call the bank", made in Tbilisi, the phone in Berlin on Monday | Mon at 14:00, Berlin time |
| After 09:00 showed, the clock is set back from 09:30 to 08:30 | Again at 09:00 |
| On Mon at 10:00 the clock is set forward to 15:00 | At once: "Call the bank", "Missed: 14:00" |
| A restore on Mon at 12:00 | Each reminder it took counts from 12:00: "Pills" on Tue. A one-time reminder whose time passed is past. |
| "Call the bank" is set on the tablet on Mon at 13:58. The phone fetches it at 14:10. | On the tablet at 14:00. Nothing on the phone: it counts from 14:10 there. |
| On Mon at 09:30 "Pills" moves to 10:00 on the tablet. The phone fetches it at 09:40. | On both, Mon at 10:00 |
| Monday's "Pills" shows on both phones. **Done** on one. | The other still shows it. |

### How Reminders uses `core/notify`

As [Water does](../water/spec.md#how-water-uses-corenotify), except:

1. One `Notify` with the channel `reminders`. One class of
   `feature/reminders` is its `AlarmSource`, `AlarmHandler`,
   `ButtonHandler` and `ShownReview`. The review removes, at every start,
   a notification whose reminder is deleted, and one whose time is not
   the reminder's `showing`: Reminders may stop between the write of a
   delete, a new time, a restore or a press and the removal of the
   notification. With no mark of the reminder on this phone, a time that
   is one of its occurrences counts as `showing`: the storage may have
   refused what was written as it showed.
2. The `AlarmSource` names one alarm per upcoming reminder, at the time
   of [the rule](#the-rule), writes the mark of a reminder it sees
   first, and drops the entries of a reminder that is deleted or not
   stored.
3. `notify.sync()` follows every write: a save, a delete, an Undo,
   Delete all, a button, a restore. The handler, a press, and the work
   on the phone-only file after each write take turns on one lock, as
   in Water.
4. **`core/notify` lacks nothing this page needs.** A late reminder is
   an alarm in the past. Each reminder has its own notification, by its
   key. The rule for a clock set back is the one it already has.

## The notification

1. **Title**: the reminder's title.
2. **Text**: on time, the repeat, such as "Every day" or "Every Mon,
   Wed, Fri", and none for Once. Late: "Missed: 09:00", or "Missed: Mon
   16 Nov, 09:00" when not today. After a snooze: "Snoozed. It was due at
   09:00.", or "Snoozed. It was due at Mon 16 Nov, 09:00." when not
   today. Here 09:00 is the latest occurrence at or before the mark as
   it is before the handler's step 3. After a second snooze the mark is
   the first snooze's end, 09:12, and that never shows.
3. **Time**: the moment of its alarm.
4. **One per reminder**, with the reminder's `id` as its key. Several
   can show at once. The next occurrence replaces the old one.
5. **No end.** It stays until it is answered, swiped away or replaced,
   or its reminder gets a new time or is deleted.
6. **A tap** opens Reminders, after the app lock, with the form of that
   reminder open, on the list it is in. The tap carries the reminder's
   `id`: it is the notification's key, and `core/notify` puts the key on
   the tap as its identifier. No title travels. The notice of
   `core/notify` when the handler fails carries the same identifier, and
   a tap on it does the same. If that reminder is deleted by then, or no
   reminder has that id, the tap opens Upcoming. While a dialog of a
   backup or a restore shows, the form opens only once that is closed.

**Done** (action `done`) removes the notification. **Snooze 10 min**
(action `snooze`, value 10) sets a snooze until 10 minutes after the
press and removes it. Both follow
[ADR 0034](../../adr/0034-notification-buttons.md) as
[Water's buttons](../water/spec.md#buttons-on-a-reminder) do: the unlock
first, none while the app lock hides the text, once and only while
current, no undo. A press carries the reminder's `id`, the action, the
notification's time and the value. It is current when its time is
`showing`. A press whose write fails, as on a full disk, changes
nothing: the notification stays with its buttons, so the press can come
again
([notifications.md](../../architecture/notifications.md#buttons-on-a-notification),
point 8).

A press that is current removes `showing` and moves the mark to at
least its time, as a local minute, in the same write as its change:
**Done** also ends a snooze, **Snooze 10 min** sets the snooze. A second
arrival of the same press is then not current. It only removes its
notification, and never a newer one of the same reminder, as ADR 0034,
point 5, says and as Water does.

So a press still does what it says when Reminders was stopped after
showing the notification and before the handler's step 3
([The rule](#the-rule)). Moving the mark keeps that time from showing
again. Done ends a snooze because after such a stop a snooze that step
3 would have ended can still be set, and the reminder would show once
more.

| Channel | Value |
|---|---|
| Id | `reminders`. It never changes. |
| Name | "Reminders" |
| Description | "Shows each reminder at its time." |
| Importance at the start | Urgent: with sound, and over the screen for a moment. The user can change it in Android's settings. |

Who sees the title:

1. The lock screen shows it only if the phone allows all notification
   content there (`VISIBILITY_PRIVATE`).
2. While the app lock hides the text, each reminder shows only
   "Reminders" and "The app lock hides this notification. Open the app
   to see it.", with no buttons
   ([notifications.md](../../architecture/notifications.md#while-the-app-lock-is-on)).
3. If the handler fails, the notice of `core/notify` takes its place,
   with the same key. The next notification replaces it.
4. The title is user content. It is in the database and, while shown,
   in the notification. Never in a log, an alarm, a press or the
   preferences file.

## The recovery key

As in Water and [ADR 0035](../../adr/0035-recovery-key-when-first-needed.md):
only a backup, a restore, the app lock or sync needs it. For sync, the
dialog has Water's form for sync, with **I already have one** first
([What you see at that moment](../water/spec.md#what-you-see-at-that-moment)). Reminders is set up
on its own: the key is created in it, or the 24 words are entered in it.
With a key made in Water, tap **I already have one** and enter the same
words. When Water keeps that key, Reminders then asks "Keep it here
too?". After **Keep it here too** and the system prompt, both apps keep
it. After **Not now**, only Water keeps it, and the done screen says so
([crypto-design.md](../../security/crypto-design.md#keeper-apps-and-other-apps)).
When Water keeps the key on this phone, Reminders also offers **Get the
keys from Water**, on its security screen and in the dialog when the key
is first needed. Water gives Reminders only its own keys, never the
words, after **Allow** and the system prompt. Water keeps the key, and
Reminders names it on its security screen
([ADR 0041](../../adr/0041-the-handover-between-apps.md)).

The owner decided: wherever an app offers **Create a recovery key**
while it has no key, one more sentence follows the text. It is shared
text of `core/security`, so every app shows it
([security-screens.md](../../architecture/security-screens.md#the-recovery-key-when-first-needed)):

1. The dialog "Set up your recovery key first", for a backup and for the
   app lock, under its reason: "If another shkriuss app already has your
   recovery key, tap I already have one and enter the same words."
2. The security screen, under "This app has no recovery key yet.", with
   the name of its own button: "If another shkriuss app already has your
   recovery key, tap I have a recovery key and enter the same words."
   The owner chose that the sentence names the button of the screen it
   is on.

## Backup contents

Reminders follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).

One type, `reminder`, from the table `reminder`. The record fields
travel in the container, and deleted records are in the backup too,
with their full content. The content is 12 + n bytes, big-endian:

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `repeat`, `00` to `04` |
| 1 | 1 | `weekdays`, `00`, or `01` to `7f` for every week |
| 2 | 4 | `day`, int32, days since 1970-01-01, 0 to 2932896 |
| 6 | 4 | `minuteOfDay`, int32, 0 to 1439 |
| 10 | 2 | n, the title's length in bytes, unsigned, 1 to 800: at most 4 bytes for each of 200 code points |
| 12 | n | The title, in UTF-8 |

"Call the bank", once, 2026-11-16 at 14:00, and "Gym", every Mon, Wed
and Fri at 18:30 from 2026-11-16:

```text
00 00 00005125 00000348 000d 43616c6c207468652062616e6b
02 15 00005125 00000456 0003 47796d
```

1. Writing and reading are as in [Water](../water/spec.md#writing): every
   record once, no files, and a restore in one transaction through
   `RecordWriter.takeFromBackup`.
2. The restore rolls back, as Water's does, at another type name, a
   length other than 12 + n, a title that is not UTF-8 or breaks the
   limits of [the table](#table-reminder), but for point 6, a `day` outside 0 to
   2932896, any other value outside its limits, days for a repeat other
   than every week, a record ID that is not a version 4 UUID, which
   `takeFromBackup` does not check, an ID that is there twice, or a File
   entry.
3. After a restore, each reminder it took counts from that moment: its
   snooze ends and its notification goes. `notify.sync()` follows in the
   same step, as in [Water](../water/spec.md#after-a-restore).
4. A reminder with a 20-byte title takes 39 + 8 + 32 = 79 bytes in the
   body. 500 reminders take about 40 KB.
5. Reminders 1.0.1 and older stamped a record with the phone's clock.
   So a clock before 1970 or past the year 9999 gave a reminder a
   `createdAt`, `updatedAt` or `deletedAt` that no record can hold. A
   backup that holds one fails its check, and other phones skip it in
   sync. So at every start, Reminders makes a time before 1970 into 0,
   and a time past the year 9999 into the time of the repair
   ([data.md](../../architecture/data.md#the-repair-of-times-outside-the-limits)), deleted
   reminders too. The reminder gets a new change number, so sync sends
   it, and the Sync app is poked. Nothing else in it changes, so no
   notification moves. If a repair is refused, for example because the
   phone's storage is full, the next start repairs the rest
   ([ADR 0049](../../adr/0049-repair-of-record-times-outside-the-limits.md)).
6. Reminders 1.1.1 and older could store a title that starts with an
   invisible character in another form: with a space at its start, or
   empty. A backup that holds one failed its check, and other phones skip
   it in sync. So at every start, with the repair of point 5, Reminders
   cleans such a title as a typed one, and one that is left empty becomes
   "?". The reminder keeps its `updatedAt` and gets a new change number,
   so sync sends it. A restore takes such a title from a backup, without
   the spaces at its ends, or as "?" if it is empty
   ([ADR 0061](../../adr/0061-texts-that-sqlite-stored-in-another-form.md)).

## Sync

Reminders syncs through the Sync app, as
[Water does](../water/spec.md#sync). Each part of Water's section holds
for Reminders, with "Reminders" for "Water", except what this section
says. Sync is off at first.

### What syncs

1. Every reminder, deleted ones too. A deleted reminder keeps its title:
   Reminders does not wipe
   ([Deletion markers](../../architecture/sync-protocol.md#deletion-markers),
   point 3).
2. A sealed record holds the reminder as a backup holds it, in data
   version 1 ([Backup contents](#backup-contents)). A record that breaks
   a limit of a backup is skipped as "not valid". Its length gives away
   the length of the title in bytes: the rest is fixed, and nothing pads
   it ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1).
3. Two versions of one reminder follow the protocol's
   [conflict rules](../../architecture/sync-protocol.md#conflict-rules):
   the later edit wins as a whole, title and time together.
4. No reminder names another record, and Reminders stores no files. It
   never holds a record back: every change goes in the next batch.
5. Sync can bring more than the 500 reminders of the form, as a restore
   can ([The reminder form](#the-reminder-form), point 4).
6. Upcoming and Past show what came at once: they read the database
   through flows.

### Every phone reminds

The protocol decided it
([Decided by the owner](../../architecture/sync-protocol.md#decided-by-the-owner)):
every phone that has Reminders reminds. The mark, the snooze and
`showing` are entries of [this phone only](#on-this-phone-only), and
never sync. So **Done** or **Snooze 10 min** on one phone does nothing
on another, where the reminder still shows. To silence one phone, the
user turns off Reminders' notifications there.

Once a page of a fetch is written, the entries follow what it brought,
as [after a restore](#backup-contents). The owner decided that a
reminder from another phone counts from the moment this phone takes it:

| What came for a reminder | What follows on this phone |
|---|---|
| It is new here, or it comes back after a delete | It counts from now: its mark is the current minute, with no snooze. |
| A new date, time or repeat | As an edit here: the mark is now, the snooze ends, and its notification goes. |
| A new title only | Nothing more. A notification on screen keeps the old title. |
| It is deleted | As a delete here: its notification, snooze and entries go. |
| The same as stored, or a version that loses | Nothing. |

1. "Now" is the moment the step after the page starts. The check of
   point 4 and the entries are done in one turn of the one lock of the
   handler, the presses and the app's own writes, and then the
   notifications go. Then `notify.sync()` follows. After the last page of
   a fetch it follows again, also when nothing changed
   ([How Reminders uses core/notify](#how-reminders-uses-corenotify)).
2. Of several versions of one reminder in one fetch, it counts from now
   if any of them was new here, came back, or had a new date, time or
   repeat.
3. So a time that passed before this phone took the reminder does not
   show on this phone ([Examples](#examples)).
4. The step follows only a reminder that is stored as the version that
   came, or a newer one, with the date, time, repeat and delete it came
   with. A page that rolled back left an older version. A new date, time
   or repeat, a delete, **Undo** or a restore made on this phone in the
   meantime already moved its entries, so the step leaves that reminder
   alone, also when a later edit brings back the date and time that
   came. A new title made here moves none, so it does not stop the
   step.

### Settings

Settings gets Water's section **Sync**, between Backup and Security:
the switch **Sync with your server**, the line under it and **Open
Sync** ([On and off](../water/spec.md#on-and-off),
[The line](../water/spec.md#the-line),
[Open Sync](../water/spec.md#open-sync)). It is one section of
`core/sync-client`, the same in every app that syncs, with the app's
name in its words: "Install the Sync app to sync Reminders."

### Pokes

As in [Water](../water/spec.md#pokes): while sync is on, Reminders pokes
the Sync app after each write of its own that changed a reminder: a
save, a delete, **Undo**, **Delete all**, and a restore. Also when sync
is turned on. **Done**, **Snooze 10 min** and the handler change only
this phone's entries, so they poke nothing.

### The courier provider

As [Water's](../water/spec.md#the-courier-provider), with the authority
`app.shkriuss.reminders.courier`.

### If something goes wrong

As in [Water](../water/spec.md#if-something-goes-wrong), and:

1. **Reminders stopped between a page and the step after it.** The page
   is written, but the step no longer knows what came. A reminder that
   came new counts from when Reminders next sees it
   ([The mark](#the-mark), point 2). One that came with a new date,
   time or repeat keeps its whole entry until its next change: its old
   mark, so a time of the new repeat between that mark and now shows
   once, late; a snooze set on this phone, which still shows at its
   end; and the notification of its old time, which stays on screen.
   One that came deleted loses its notification at the next start, by
   the review, and its entries when Reminders next sets its alarms.
2. **A page that fails** rolls back, and the entries stay as they were.
   The Sync app sends the page again.
3. **A restore while sync is on.** As in Water, and the entries follow
   the restore ([Backup contents](#backup-contents), point 3).

## TalkBack

As in Water, and:

1. A row is one item: "Pills, tomorrow at 09:00, every day", or "Pills,
   snoozed until 09:12". Its action is "Edit".
2. A day chip reads the whole day: "Monday, selected".
3. The errors of the form are announced. The line about notifications
   and its button come before the list.
4. The notification buttons have only their visible text.

## Out of scope for version 1

- Lists, due dates, checklists, marking a reminder done for good: they
  belong to Tasks. A note, place, colour or picture: only a title.
- Every N days, weeks or months, an end date, several times a day, "the
  last Friday", pausing, other snooze lengths, a time zone per reminder.
- Reminders before the first unlock after a restart
  ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md),
  point 5). Alarm-style alerts that ring until stopped.
- Widgets, tiles, shortcuts, Wear OS, search, undo in the notification,
  Georgian, and "restore as it was".
- **Done** on one phone for every phone, and a switch per phone for
  sync's reminders: Android's notification switch does that
  ([Every phone reminds](#every-phone-reminds)).

## Decided by the owner

The app: one-time and repeating reminders with a title, a small first
version, set up with the recovery key as Water is. Lists, due dates and
checklists belong to Tasks. And five answers:

1. A missed reminder shows late, once: the latest missed time.
2. Times are the phone's local time. No zone is stored.
3. The repeats of [Occurrences](#occurrences), with no end date and no
   "every N".
4. The buttons **Done** and **Snooze 10 min**, the snooze fixed.
5. A one-time reminder stays under Past until deleted or given a new
   time.

For the screens, three more:

6. **Delete all** is a bin icon in the top bar of Past.
7. A row of Upcoming says "Tomorrow" as it says "Today".
8. The keyboard opens on the title of a new reminder only.

For the notifications, two more:

9. The question for notifications comes after every save while Android
   has not asked, also after **Not now**.
10. "Snoozed. It was due at ..." has the date when it was not today, as
    "Missed: ..." has.

For backup, the recovery key and the app lock, two more:

11. On the security screen, the sentence about another app's recovery
    key names that screen's button, **I have a recovery key**
    ([The recovery key](#the-recovery-key)).
12. Reminders keeps its own list for Licences, with its notices and
    licence texts, in `feature/reminders`, as Water has them. No shared
    module holds a list. The screen that shows it is one for all apps,
    in `core/design`
    ([ADR 0054](../../adr/0054-repeated-app-code-moves-into-core.md#licences)).

For the title, one more:

13. The title field asks the keyboard not to learn what is typed, so a
    keyboard app does not keep the words of a title in its own
    dictionary ([The reminder form](#the-reminder-form), point 1).

For sync, two more:

14. Settings gets Water's section **Sync**, between Backup and
    Security, moved into `core/sync-client` so that every app that syncs
    shares it ([Sync](#sync)).
15. A reminder that comes from another phone new, or with a new date,
    time or repeat, counts from the moment this phone takes it, as
    after a restore. A time that passed before then does not show on
    this phone ([Every phone reminds](#every-phone-reminds)).

For the app lock, one more:

16. The row **App lock** of Settings says "Needs repair" while
    Reminders cannot read whether the app lock is on and the phone has a
    screen lock, as the app lock screen of `core/security` does
    ([Settings screen](../water/spec.md#settings-screen) of Water).

For closing the form, one more:

17. Back, a swipe down or a tap outside a form with a change, or one
    whose save was refused, asks "Discard your changes?" first, as in
    Meals. **Cancel** never asks
    ([The reminder form](#the-reminder-form), point 7).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. Three destinations: Upcoming, Past, Settings.
2. Titles of 1 to 200 code points. At most 500 reminders made in the
   form; a restore can bring more.
3. The channel starts at Urgent. Water's starts at Default.
4. Late means more than one minute after the moment.
5. A reminder counts from the minute it is saved.
6. After a clock set back, or a zone further west, a time can show
   twice.
7. Phone-only state in a preferences file
   ([ADR 0036](../../adr/0036-app-settings-as-records.md), point 3), not a
   table ([data.md](../../architecture/data.md#rules-for-daos), rule 5).
8. A new reminder: Once, today, at the next full hour. Every day and
   Every week start on the day they are saved.
9. A tap on a notification opens that reminder's form. A notification
   has no end.
10. **Delete all** in Past, with Undo.
11. The form is a sheet under 840dp, a pane from 840dp.
12. A new title alone leaves a notification and a snooze as they are.
13. The words of the notification, the form and the lines.
14. A fixed binary content. The type name is the table name.
15. A reminder that sync brings back after a delete counts from then,
    as after **Undo**.
16. Of several versions of one reminder in one fetch, it counts from
    then if any of them would.
17. The step after a page follows only a reminder stored as the version
    that came, or a newer one, whose date, time, repeat and delete are
    still as they came. Reminders keeps
    what came in memory until that step, so a stop before it loses
    that, as [If something goes wrong](#if-something-goes-wrong),
    point 1, says.
18. **Done**, **Snooze 10 min** and the handler poke nothing.

## Open

1. **"Local only" for a watch**, as
   [Water's open item 9](../water/spec.md#open).
2. **How TalkBack reads "Snooze 10 min"** on the button.
3. **Sync.** Decided: every phone that has Reminders reminds, and
   marks, snoozes and **Done** stay on one phone
   ([Every phone reminds](#every-phone-reminds)).
4. **Titles of deleted reminders** stay in the database and backups as
   deletion markers until a purge exists
   ([data.md](../../architecture/data.md#rules-for-daos), rule 4).
5. **Many missed reminders at once.** Kept as a known limit by the
   owner. Android shows at most 50 notifications of one app at a time.
   It drops the next one and does not tell the app. Reminders counts it
   as shown and moves its mark: a one-time reminder is in Past, and one
   that repeats waits for its next time. To make room, `core/notify`
   would have to remove the oldest ones on the screen, for Reminders and
   Tasks.
6. **A reminder stored with an ID that is not a version 4 UUID.** Kept
   as a known limit by the owner, as
   [Water's open item 11](../water/spec.md#open). Reminders 1.0.1 and
   older take one from a backup made with the user's own keys. While a
   phone holds it, deleted or not, each backup it makes says "This
   backup cannot be used", a backup that holds it cannot be restored,
   and other devices skip it in sync
   ([Backup contents](#backup-contents), point 2).
