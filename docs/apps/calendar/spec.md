# Calendar: specification

What Calendar does, screen by screen, what it stores, how events repeat,
when they remind, how the Georgian holidays are worked out, what happens
when something goes wrong, and what goes into its backup. Most parts were
decided for another app first. This page links to them and says only what
differs:

- [Water](../water/spec.md): the settings, backup screens, permissions
  and sync that every app shares.
- [Reminders](../reminders/spec.md) and [Tasks](../tasks/spec.md): how a
  reminder shows.
- [Budget](../budget/spec.md) and [Notes](../notes/spec.md): the wipe.

If this page is wrong, or silent on something that is not small, the fix
is a change to this page first, agreed with the owner.

- Package `app.shkriuss.calendar`. App name in keys and backups:
  `calendar`. Modules `android/feature/calendar` and
  `android/app/calendar`.
- One decision record comes from this page:
  [0055](../../adr/0055-events-keep-their-clock-time-and-time-zone.md),
  how the time of an event is stored.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Calendar is for

Calendar keeps your events, once or repeating, in calendars you name, and
reminds you before they start. It shows them beside the Georgian public
holidays and the main Orthodox feasts, all on your phone, with no account
and no network.

## At a glance

| Part | Choice |
|---|---|
| Screens | Month with the events of a day, Upcoming, Settings; the event sheet and the event form |
| Stored | Calendars, events, single occurrences that were changed or cancelled, and the settings, in four tables: `calendar`, `event`, `occurrence`, `settings` |
| My calendar | A fixed calendar for events in no other. Not a record. |
| Time | An event keeps the clock time and the time zone it was made in. The phone shows it in the zone it is in now. An all-day event has dates and no zone. |
| Repeats | Every day, week on chosen days, month or year, or every 2nd to 99th of them, with an optional last date |
| One date alone | An occurrence of a repeating event can be changed or deleted on its own |
| Reminders | Up to three for each event, before it starts |
| Notification button | **Snooze 10 min** |
| Missed reminders | Shown late, once |
| Holidays | Georgian public holidays and the main Orthodox feasts. Worked out on the phone, never stored. No reminders. |
| Deleting | With **Undo**. Then the content is wiped, as in Notes. |
| Backup | Data version 1. Four record types. No files. |
| Sync | Off at first. Every record, through the Sync app. Every phone reminds ([Sync](#sync)). |
| Permissions | The five of Water. No network, and no access to Android's own calendar. |

## As in the other apps

| Part | What differs in Calendar |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `CalendarActivity`. Three destinations: **Month** (the start), **Upcoming** and **Settings**. |
| [Asking for notifications](../reminders/spec.md#as-in-water) | As Reminders, after a Save that leaves the event with a reminder. The text: "Calendar reminds you of an event with a notification. Android asks next whether Calendar may show notifications." The event is saved either way. |
| [Settings screen](../water/spec.md#settings-screen) | The section [Calendars](#settings), then Backup, Sync, Security and About. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Calendar", "drinks" becomes "events": "It holds 420 events." Only the type `event` is counted. The file: `calendar-2026-12-26.shkbackup`. |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Calendar keeps its own list and texts. |
| [The database](../water/spec.md#the-database) | `calendar.db`, version 1, the tables [`calendar`](#table-calendar), [`event`](#table-event), [`occurrence`](#table-occurrence), [`settings`](#table-settings), `change_counter` and the seven `sync_` tables of `core/sync-client` from the start ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)). No repair of record times: no version of Calendar stamped a time outside the limits. |
| [A damaged file](../water/spec.md#a-damaged-file) | The same, for `calendar.db`. "Water" becomes "Calendar", "drinks" becomes "events". "Start empty?" says "Calendar starts with no events and with its first settings." The words about reminders that may not come stay. |
| [On this phone only](../water/spec.md#on-this-phone-only) | Its first row is [Calendar's own file](#on-this-phone-only). The `sync_` tables are in `calendar.db`. |
| [Files](../water/spec.md#files) | Nothing: no files. The pending file key move is finished at once, with the same warning. |
| [Limits of Android](../../architecture/notifications.md#limits-of-android) | As for Reminders: a missed reminder shows late, once. |

## Words used on this page

- **Event.** Something that takes place, once or repeating. A **shown**
  record is one that is not deleted.
- **Timing.** When an event takes place: all day or not, its start, its
  end, its time zone and its repeat.
- **Occurrence.** One time an event takes place. An event that does not
  repeat has one. An occurrence of a repeating event is named by its
  **original day**: the day on which the repeat starts it.
- **Changed** and **cancelled.** What an occurrence is once you edited or
  deleted it alone. Each is a record of the table `occurrence`.
- **Item.** What has a start, an end and reminders of its own: a shown
  event, or a changed occurrence whose record is shown and
  [counts](#one-occurrence-alone).
- **Moment.** A point in time, the same on every phone.
- **The zone** of an item: the time zone it keeps. **The phone's zone**:
  the one the phone is in now.
- **Today.** The phone's date now, held to the days Calendar shows
  ([Limits](#limits-defaults-and-units)).
- **The mark** and **late**, as in
  [Reminders](../reminders/spec.md#words-used-on-this-page), but that
  here the mark is a moment ([When it reminds](#when-it-reminds)).
- **Wipe**, as in [Notes](../notes/spec.md#words-used-on-this-page)
  ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
- **Characters** are Unicode code points.

## Screens

### Month

1. Top bar: the shown month with its year, "November 2026", with
   **Previous month** and **Next month**, as
   [Budget's month bar](../budget/spec.md#the-month-bar). Under it, while
   another month shows or another day than today is chosen, a text
   button: **Today**. The months run from January 1970 to December 2100.
   At either end its button is off.
2. The notification line of [Reminders' Upcoming](../reminders/spec.md#upcoming),
   while a reminder is to come and notifications cannot show:
   "Calendar may not show notifications yet." with **Allow**;
   "Notifications are off for Calendar. Your reminders are silent." or,
   for `ChannelOff`, "Event reminders are turned off in Android's
   settings. Your reminders are silent.", with **Open settings**.
3. **The grid**: a row of weekday names, then the weeks of the month, from
   the phone's first day of the week. Days of the months beside it show in
   the secondary colour. Each day is at least 48dp wide and high, has its
   number, and under it:
   - a dot in the calendar's colour for each of the first three items of
     [the day](#a-day), and "+" when there are more;
   - a line across the day for a public holiday or a feast.
4. Today has a ring. The chosen day is filled. At first today is chosen.
   A tap on a day chooses it, and on a day of another month also moves
   there. A move to another month chooses its 1st, or today in this
   month.
5. Under 840dp, [the chosen day](#a-day) is below the grid, and both
   scroll together. From 840dp, `ShkListDetailScaffold`: the grid, 360dp
   wide, and the chosen day beside it.
6. In a window narrower than 336dp, where seven days of 48dp do not fit,
   the days of the month are a list in place of the grid: one row for
   each day, "Mon 16 · 2 events · New Year's Day". The chosen day opens
   under its row.
7. A floating button, **Add an event**: [the form](#the-event-form), on
   the chosen day. With 20,000 shown events, only the snackbar "Calendar
   keeps 20,000 events. Delete some to add more."

### A day

1. A heading: "Monday 16 November", with the year when it is not this
   year.
2. The public holidays and the feasts of the day, then all-day items, then
   the others by the moment they start. Ties: the moment they end, then
   `createdAt`, then `id`. All-day items: the one that started first, then
   as ties.
3. An item is on every day it touches. An all-day item touches its first
   to its last day. Another one touches each day of the phone's zone that
   holds a part of it: one that ends at 00:00 is not on the day that
   begins then. One with no length is on the day of its start.
4. A row: the title, and under it the time, the place and the calendar's
   name: "14:00 – 15:00 · Room 2 · Work". At its start, a mark in the
   calendar's colour. The times, in the phone's zone:

   | The item, on this day | The row says |
   |---|---|
   | All day | "All day" |
   | All day, over several days | "All day · Day 2 of 5" |
   | Starts and ends on it | "14:00 – 15:00", or "14:00" with no length |
   | Starts on it, ends later | "From 14:00" |
   | Started earlier, ends on it | "Until 15:00" |
   | Started earlier, ends later | "All day" |

5. A tap opens [the event sheet](#the-event-sheet). A holiday's row has
   its name and "Public holiday" or "Orthodox feast", and opens nothing.
6. With no row: "Nothing on this day."
7. Items of a calendar that is not shown ([Settings](#settings)) are left
   out here, in the grid and in Upcoming.

### Upcoming

1. Top bar: "Upcoming", with the notification line of [Month](#month).
2. Each occurrence that ends after now and starts within the next 365
   days, once, under the day it starts on. One that has started already is
   under today. Days are headings: "Today", "Tomorrow", then "Friday 20
   November", with the year when it is not this year. Within a day, the
   order and the rows of [A day](#a-day). An occurrence of several days
   says its last day: "All day · until Fri 20 Nov", "From 22:00 · until
   Sat 21 Nov, 02:00".
3. The public holidays and the feasts of those days, each under its day.
   A day is there only if it has a row.
4. With no event: "Nothing to come. Tap Add an event to make one." The
   holidays then follow it. At the end of the list: "Upcoming shows the
   next 12 months."
5. The floating button, **Add an event**: the form, today.
6. One list at every width.

### The event sheet

A bottom sheet at every width, with what the item holds, to read:

1. The title.
2. When: "Mon, 16 Nov 2026, 14:00 – 15:00" in the phone's zone. If the
   item's zone shows another clock time at that moment, also its own:
   "11:00 – 12:00 in Berlin", with the date when it differs. If the phone
   does not know the zone: "The time zone Mars/Base is not known to this
   phone. The times show as they were typed."
3. The repeat, if any: "Every 2 weeks on Mon and Thu, until Wed, 30 Jun
   2027". For a changed occurrence, "Changed on its own" in its place.
4. The place, the calendar, the reminders and the note, each only if
   there is one. A long note scrolls. Nothing in the texts is a link.
5. **Edit** and **Delete**.
   - An event that does not repeat, and a changed occurrence whose event
     is not here: **Edit** opens the form, **Delete** deletes it.
   - Otherwise a dialog asks, "Edit the event" or "Delete the event",
     with **Only Mon 16 Nov** (the original day), **All dates** and
     **Cancel**. "All dates" of a delete has under it "This also deletes
     the dates you changed."
6. If the item is deleted elsewhere while the sheet or the dialog is open,
   both close. So do they when the occurrence is no longer one.

### The event form

A bottom sheet at every width, "New event" or "Edit event". For one
occurrence, "Edit Mon 16 Nov", without Calendar and Repeat.

1. **Title**: one line. The keyboard opens for a new event only.
2. **All day**, a `ShkCheckbox`.
3. **Starts** and **Ends**: a date, "Mon, 16 Nov 2026", and with All day
   off a time, "14:00". A tap opens `ShkDatePicker`, from 1 Jan 1970 to 31
   Dec 2100, or `ShkTimePicker`. A new start moves the end, so that the
   length stays. For all dates of a repeating event, Starts is its first
   occurrence, and a line says so: "The first date".
4. **Time zone**, with All day off: "Tbilisi". A new event has the phone's
   zone. A tap opens [the time zone dialog](#the-time-zone-dialog). The
   times in the form are those of this zone, and stay as typed when it
   changes. When they differ from the phone's, a line under it: "11:00 –
   12:00 on this phone".
5. **Repeat**: a `ShkRadioGroup`: Does not repeat, Every day, Every week,
   Every month, Every year. For a repeat also:
   - **Every**, a number: "2" with "weeks" after it;
   - for a week, seven day chips as in
     [Tasks](../tasks/spec.md#the-task-form), point 4. Choosing Every week
     selects the day of the start;
   - **Last date**: "No last date" and **Add a last date**, or its date
     and **Remove**. It starts one year after the start. The picker begins
     at the start;
   - a line: "Dates: Mon 16 Nov, Thu 19 Nov, Mon 30 Nov, …".
6. **Reminders**: a row for each, "15 minutes before" with **Remove**, and
   **Add a reminder** while there are fewer than three. It opens a dialog
   with the [choices](#the-choices-in-the-form) that are not taken.
7. **Calendar**: its name. A tap opens a dialog, "Calendar", with My
   calendar and every calendar, as
   [Tasks' list dialog](../tasks/spec.md#the-task-form).
8. **Place**: one line. **Note**: as many lines as it needs.
9. **Save** and **Cancel**. **Delete** is on the event sheet.

The title, the place and the note ask the keyboard not to learn what is
typed.

Rules:

1. A title has 1 to 200 characters and a place 0 to 200, on one line. A
   note has 0 to 2,000. Line breaks, control characters and spaces at the
   ends are treated as [Meals' name and note](../meals/spec.md#the-meal-form),
   rule 1. "Enter a title." "Use at most 200 characters." "A note has at
   most 2,000 characters."
2. The end is not before the start, as clock times in the zone: "The end
   is before the start." They may be the same.
3. An event ends at most 366 days after the day it starts, and a repeating
   one at most 31: "An event can end at most 366 days after it starts." "A
   repeating event can end at most 31 days after it starts."
4. **Every** is 1 to 99: "Enter a number from 1 to 99." For a week, at
   least one day: "Choose at least one day." The last date is not before
   the start: "The last date is before the start."
5. If the start is not on a chosen day of the week, Save moves the start
   to the first chosen day after it, and the end with it. The line
   "Dates" shows this before Save. If the last date is before that day,
   rule 4 refuses it.
6. An event may be in the past, and a reminder's moment too. Such a
   reminder does not show.
7. A wrong field shows its words under it, and Save does nothing. Save
   with no change writes nothing. A new event: the snackbar "Event added",
   or "Event added to Work, which is not shown."
8. A save writes only what changed in the form. The title, the place, the
   note, the calendar and the reminders each count on their own, and the
   whole timing counts as one. So Save never joins parts of a timing that
   the form did not show together. Two more rules keep the reminders
   right, since an all-day event counts them in another way:
   - If **All day** was turned on or off in the form, Save writes the
     timing and the reminders together, as the form shows them.
   - If the event was made all day, or no longer all day, elsewhere while
     the form was open, and the form changed the timing or the reminders
     but not both, Save writes nothing, also no other change. The form
     then shows the timing and the reminders as they are now, keeps the
     rest as typed, and says above its buttons: "This event was changed
     elsewhere. Check the times and the reminders."
9. **All dates.** A new timing can leave out the original day of a changed
   occurrence. Save then deletes its record in the same transaction, and
   asks first: "Delete the dates you changed?", "The new repeat leaves out
   Fri 20 Nov and Thu 3 Dec, which you changed on their own.", with
   **Delete and save** and **Cancel**. After three dates: "and 4 more". With no repeat, every
   changed one goes. One that came after the question was asked stays.
   A cancelled record always stays. It holds no text, and it hides its day
   again if the repeat takes that day in again.
10. A changed occurrence keeps its own title, times, place, note and
    reminders when all dates are edited.
11. **One occurrence.** The first Save makes its record, with what the
    form shows, and the parts that did not change as the event has them
    now. A later Save changes that record. Rule 8 holds for both. If the
    event was changed elsewhere to repeat no more, and the occurrence is on
    its one day, Save changes the event itself.
12. **Cancel**, Back, a swipe down and a tap outside close the form. With
    a change, the form asks "Discard your changes?", as in
    [Meals](../meals/spec.md#the-meal-form), rule 5. A tap on a
    notification closes it with no question, as in every app.
13. If the event is deleted elsewhere while its form is open, or the
    occurrence of the form is cancelled, the form closes. If the chosen
    calendar is deleted elsewhere, Save still names it, and the event
    shows in My calendar.
14. **No date left.** If every date of a new repeat was deleted alone, or
    comes after 31 December 2100, the event would show nowhere. Save then
    writes nothing, and the form says above its buttons: "This repeat has
    no date to show. Change the dates or the repeat."

### The time zone dialog

1. "Time zone", with a field, **Search time zones**, which asks the
   keyboard not to learn what is typed.
2. First the phone's zone, then every zone that Android names by a city,
   by name in the phone's language order: "Berlin", with its offset at the
   start in the form under it, "GMT+1".
3. The search keeps the rows whose city or ID holds what is typed, with
   case and accents ignored. With none: "No time zone matches."
4. A tap on a row chooses it and closes the dialog. Its one button is
   **Cancel**.

### Settings

Section **Calendars**, one row each with a tick box, **Show**:

1. **My calendar**, then your calendars by name in the phone's language
   order (ties: `createdAt`, then `id`), then **Georgian public holidays**
   and **Orthodox feasts**. A row has the colour's mark, but for the last
   two. All are shown at first.
2. The tick shows or hides the calendar in Month and Upcoming. **Events of
   a calendar that is not shown still remind.** A line under the section
   says so while one is hidden.
3. A tap on a calendar of your own opens [its dialog](#the-calendar-dialog).
   My calendar and the last two rows open nothing.
4. **New calendar**: the dialog, empty.

Then Backup, Sync, Security and About.

### The calendar dialog

"New calendar" or "Edit calendar": **Name**, and **Colour**, eight choices
as a `ShkRadioGroup`, each with its mark and its name. With **Save** and
**Cancel**, and **Delete** when editing.

1. A name has 1 to 60 characters, on one line, without spaces at either
   end: "Enter a name." or "A name has at most 60 characters." The field
   asks the keyboard not to learn what is typed.
2. At most 20 shown calendars: "Calendar keeps 20 calendars. Delete one to
   add another." Two may have the same name or colour. A new one starts in
   the first colour after teal that no shown calendar has, or else blue.
3. Save writes only what changed: the name and the colour each on their
   own. With no change it writes nothing. If the calendar is deleted
   elsewhere, the dialog closes.
4. **Delete** asks "Delete the calendar Work?", with "This deletes its 23
   events." or "It has no events.", and **Delete** and **Cancel**. It
   deletes the calendar, the events it counted that are still in it, and
   the records of their changed occurrences. An event that sync brought into it while it
   asked stays, and shows in My calendar. A snackbar, "Calendar deleted",
   with **Undo**.

## Time

The rules of
[ADR 0055](../../adr/0055-events-keep-their-clock-time-and-time-zone.md):

1. An item that is not all day keeps its start and its end as a date and a
   clock time, and one zone for both, by its name in the time zone
   database: `Asia/Tbilisi`. Its moments are worked out from them each
   time, with `java.time`, and never stored in a record.
2. So an event made in Tbilisi for 14:00 shows at 11:00 in Berlin in
   winter. When a country changes its clock rules, an Android update
   brings them, and the event stays at 14:00 there.
3. An all-day item has dates and no zone. It is on the same dates
   everywhere, from midnight to midnight in the phone's zone.
4. A clock time that does not exist, when the clock jumps forward, moves
   later by the jump. One that happens twice is the first. If the end then
   falls before the start, the item ends at its start.
5. A zone that the phone does not know, as from a phone with newer data,
   counts as the phone's zone. The record keeps its name.

"Call", 14:00 to 15:00, every week from Fri 26 Mar 2027. Berlin's clock
jumps on Sun 28 Mar, and Tbilisi's never does:

| Made in | Shown in | Fri 26 Mar | Fri 2 Apr |
|---|---|---|---|
| Tbilisi | Berlin | 11:00 | 12:00 |
| Berlin | Tbilisi | 17:00 | 16:00 |

## Repeats

1. The original days of an event count from its start day:
   - **every day**: each n-th day;
   - **every week**: each chosen weekday of each n-th week. Weeks begin on
     Monday here, whatever the phone's first day of the week is, so that
     every phone gives the same days;
   - **every month**: each n-th month, on the start's day of the month, or
     on the last day of a shorter month;
   - **every year**: each n-th year, on the start's month and day.
     29 February falls on 28 February in a year without it.

   n is **Every**. The start day itself is always the first.
2. The last date is the last day on which an occurrence can start. No
   occurrence ends after 31 December 9999.
3. Each occurrence has the start and end times of the event, and ends as
   many days after it starts as the first does.
4. The days are worked out with date arithmetic for the days that are
   asked for, never day by day from the start.

| Event | Original days |
|---|---|
| "Standup", every 2 weeks on Mon and Thu, from Mon 16 Nov 2026 | Mon 16 Nov, Thu 19 Nov, Mon 30 Nov, Thu 3 Dec, Mon 14 Dec |
| The same, saved with the start Tue 17 Nov | Thu 19 Nov, Mon 30 Nov, Thu 3 Dec |
| "Rent", every month from Sun 31 Jan 2027 | Sun 31 Jan, Sun 28 Feb, Wed 31 Mar, Fri 30 Apr |
| Every year from Tue 29 Feb 2028 | Tue 29 Feb 2028, Wed 28 Feb 2029, ..., Sun 29 Feb 2032 |

### One occurrence alone

1. An occurrence record names its event and its original day. It is
   **changed**, with a title, times, zone, place, note and reminders of
   its own, or **cancelled**, with none.
2. **The record that counts.** Two phones can each make a record for the
   same occurrence. Of the shown ones, the later `updatedAt` counts, then
   the larger `id`, on every phone. Another one shows nowhere and does not
   remind. If it is a changed one and older, Calendar deletes and wipes it
   ([Deleting and the wipe](#deleting-and-the-wipe), point 6).
3. What shows:
   - an event that does not repeat: itself;
   - a repeating event: each occurrence that has no record that counts;
   - each changed occurrence whose record counts: itself, with its own
     content.
4. A changed occurrence shows also when its original day is no longer one
   of the event's, and when its event is deleted or not stored. Only sync
   or a restore can bring this about. So nothing you typed goes missing.
   It is in its event's calendar, or in My calendar without one.
5. A cancelled record hides its occurrence of a repeating event, and
   nothing else. It stays when its event is deleted. So if a later edit on
   another phone brings the event back, the dates you deleted stay away.
6. **Delete** of only one date makes its record cancelled, or makes a
   cancelled record. The words of a changed one are cleared in that write.
   A snackbar, "Date deleted", with **Undo**. If nothing of the
   event is left to show, the event is deleted instead, with its records: "Event
   deleted".

## Reminders

### The choices in the form

A reminder is a number of minutes before the start.

| Event | Choices | A new event has |
|---|---|---|
| Not all day | At the start; 5, 10, 15 or 30 minutes; 1 or 2 hours; 1 or 2 days; 1 week before | 15 minutes before |
| All day | On the day at 09:00; the day before at 09:00 or 18:00; 2 days or 1 week before at 09:00 | On the day at 09:00 |

1. For an all-day event the minutes count back from 00:00 of its first
   day, on the clock. On the day at 09:00 is -540, the day before at 18:00
   is 360.
2. Turning **All day** on or off puts the new kind's first reminder in
   place of what was there. Turned back while the form is open, the old
   ones return.
3. A stored number that is no choice shows in words: "45 minutes before".

### When it reminds

1. The reminders of an item are at these moments: for each of its
   occurrences, the moment of the start less the minutes. For an all-day
   item, the date and clock time in the phone's zone. The occurrences of a
   repeating event leave out those with a record that counts. A changed
   occurrence reminds by itself, while it is an item.
2. Each item follows Reminders' rules, with these moments as its
   occurrences: [the rule](../reminders/spec.md#the-rule), the handler's
   three steps and its cases, and
   [how it uses `core/notify`](../reminders/spec.md#how-reminders-uses-corenotify).
   It has at most one alarm, with the item's `id` as its id, and one
   notification. A missed reminder shows late, once: the latest.
3. **The mark** of an item is the latest moment that is dealt with, in
   milliseconds. It never stays later than now, as in
   [Reminders](../reminders/spec.md#the-mark), point 3. An item with no
   mark gets the current moment. After a save or an **Undo** that is the
   moment it began, so a reminder that comes due while it is written still
   shows. At a start it is one minute before, because Android may have
   started Calendar for that very reminder.
4. **The timing key** of an item is its timing and its reminders, written
   as one text of numbers and the zone's name. The values on this phone
   count only while they were written for the item's timing key now.
5. The handler also writes the original day that the reminder is about,
   with `showing`. A snooze is about the same day. If two reminders of one
   item fall on one moment, it is about the occurrence that starts first.
6. An item with no moment after its mark, no snooze and no notification
   needs no values. They are dropped. A start forgets a notification that
   is not on screen any more only once its reminder was due more than a day
   ago: Android's own snooze, which is off unless the user turns it on,
   takes one away and brings the same one back later. A moment of the last
   minute counts here too, also one that is dealt with: a start counts from
   a minute before (point 3). So does each moment of an occurrence with a
   record of its own, until a minute after it, because its **Undo** can
   bring it back.
7. Holidays never remind.

| Change | What follows |
|---|---|
| A new item, a new timing or new reminders, or an **Undo** that brings an item back | The mark is now. The snooze ends. Its notification goes. |
| A new title, place, note or calendar | Nothing more. A notification on screen keeps the old words. |
| An occurrence is changed or cancelled alone | The event's snooze and notification go if they are about that occurrence. Its mark stays. A changed one counts from now. |
| **Undo** of one occurrence that was cancelled | Nothing for the event: its mark, a snooze about another date and its notification stay. A changed one that comes back counts from now. |
| An item is no longer one, because it was deleted or cancelled, or another record of its occurrence counts now | Its snooze, values and notification go. |
| **Snooze 10 min**, a press that is current | As in [Reminders](../reminders/spec.md#the-rule). |
| A calendar is shown or hidden | Nothing. |

"Standup" is every 2 weeks on Mon and Thu at 14:00, with reminders 1 day
and 15 minutes before. "Birthday" is all day, on Fri 20 Nov 2026, on the
day at 09:00.

| Case | What shows |
|---|---|
| Nothing special | Sun 15 Nov at 14:00, Mon 16 Nov at 13:45, Wed 18 Nov at 14:00, Thu 19 Nov at 13:45 |
| "Standup" saved on Mon 16 Nov at 13:50 | First on Wed 18 Nov at 14:00 |
| The phone off from Sun to Mon at 16:00 | At 16:00, after the unlock: "Missed: 14:00". Sunday's is skipped. |
| Only Thu 19 Nov moved to Fri 20 Nov at 10:00, on Wed at 15:00 | Wednesday's notification goes. Then Thu at 10:00 and Fri at 09:45, for Friday's. |
| Only Thu 19 Nov deleted | Next Sun 29 Nov at 14:00 |
| The phone goes to Berlin, 3 hours behind | "Standup" at 10:45, the same moment. "Birthday" at 09:00 there. |

### The notification

As [Tasks' notification](../tasks/spec.md#the-notification): one per item,
with the item's `id` as its key, no end, and the same rules for who sees
the text. Differences:

1. **Title**: the item's title. **Text**: when, in the phone's zone, and
   the place after it: "14:00 · Room 2". When depends on the moment it
   shows:

   | It shows | The text says |
   |---|---|
   | Before the start | "14:00", "Tomorrow, 14:00", "Fri 20 Nov, 14:00"; all day: "Today", "Tomorrow", "Fri 20 Nov" |
   | In the first minute after the start | "Now"; all day: "Today" |
   | Later, before the end | "Started at 14:00", or "Started at Mon 16 Nov, 14:00" when that is not today; all day: "Today", or "Since Mon 16 Nov" |
   | After the end | "Missed: 14:00", or "Missed: Mon 16 Nov, 14:00" when that is not today; all day: "Missed: Fri 20 Nov" |

   A date has its year when it is not this year.

2. One button, **Snooze 10 min** (action `snooze`, value 10), by
   [ADR 0034](../../adr/0034-notification-buttons.md). A press is current
   when its time is `showing`.
3. **A tap** opens Calendar, after the app lock, on Month with the day of
   that occurrence chosen and its event sheet open. If it is gone, only
   Month, on today. The tap carries the item's `id`, and no text. While a
   dialog of a backup or a restore shows, the sheet opens only once that
   is closed, with what is stored then for the same occurrence.
4. The review at every start removes a notification when its item is not
   shown any more, has no reminders, or when its time is not the item's
   `showing`; and when the occurrence it is about is gone, changed or
   cancelled. With no mark for the item's timing key on this phone, a time
   that is one of its reminders counts as `showing`: the storage may have
   refused what was written as it showed.

| Channel | Value |
|---|---|
| Id | `events`. It never changes. |
| Name | "Event reminders" |
| Description | "Shows a reminder before an event." |
| Importance at the start | Urgent, as Reminders |

## Holidays

Worked out from the year, never stored, synced or backed up. Their names
are string resources.

1. **Orthodox Easter** is the Easter of the Julian calendar, worked out by
   Meeus' method and changed into the ordinary (Gregorian) calendar by the
   day number. From E, the Easter Sunday, the days that move are counted.
2. **A fixed feast** has a date in the Julian calendar, changed in the same
   way. That adds 13 days until 14 March 2100, and 14 after it.
3. **A public holiday** has a fixed ordinary date in the law, or a day
   counted from E.

### Georgian public holidays

From Article 30 of Georgia's Labour Code. Shown for the years 2020 to
2100.

| Day | Name |
|---|---|
| 1 and 2 January | New Year |
| 7 January | Christmas |
| 19 January | Epiphany |
| 3 March | Mother's Day |
| 8 March | International Women's Day |
| 9 April | Day of National Unity |
| E - 2, E - 1, E, E + 1 | Good Friday, Holy Saturday, Easter Sunday, Easter Monday |
| 9 May | Day of Victory over Fascism |
| 12 May | Saint Andrew's Day |
| 17 May, from 2025 on | Day of Family Purity and Respect for Parents |
| 26 May | Independence Day |
| 28 August | Mariamoba, the Dormition of the Mother of God |
| 14 October | Svetitskhovloba |
| 23 November | Giorgoba, Saint George's Day |

1. A day off that the government gives once, such as 17 May 2024 or 29
   August 2025, is not there. Calendar cannot know one.
2. A change of the law needs an update of Calendar. A holiday then gets
   the first or the last year it counts for, so past years stay right.
3. A holiday on a weekend is not moved.

### Orthodox feasts

Shown for every year Calendar shows.

| Feast | Julian date, or from E | In the years up to 2099 |
|---|---|---|
| Christmas | 25 December | 7 January |
| Epiphany | 6 January | 19 January |
| Ninooba, Saint Nino | 14 January | 27 January |
| Meeting of the Lord | 2 February | 15 February |
| Annunciation | 25 March | 7 April |
| Palm Sunday | E - 7 | |
| Easter | E | |
| Giorgoba, Saint George | 23 April | 6 May |
| Saint Andrew | 29 April | 12 May |
| Ninooba, Saint Nino's arrival in Georgia | 19 May | 1 June |
| Ascension | E + 39 | |
| Pentecost | E + 49 | |
| Transfiguration | 6 August | 19 August |
| Mariamoba, the Dormition of the Mother of God | 15 August | 28 August |
| Nativity of the Mother of God | 8 September | 21 September |
| Exaltation of the Cross | 14 September | 27 September |
| Svetitskhovloba | 1 October | 14 October |
| Giorgoba, Saint George | 10 November | 23 November |
| Entry of the Mother of God into the Temple | 21 November | 4 December |

1. These are Easter, the twelve great feasts, and six Georgian ones. No
   fasts and no other saints' days.
2. A holiday that is in both lists on the same day, such as Christmas, has
   one row, "Public holiday", while the public holidays are shown.
3. Different ones can fall on one day, such as Palm Sunday and the
   Annunciation, or a public holiday and Pentecost. Each has its row.

### Tests of the holidays

A test holds the published dates for each year from 2020 to 2040 as fixed
values, typed from a source and not worked out by the code: Easter, and
every public holiday. For the feasts, the published church calendar of at
least three of these years, one of them a leap year. Another test checks
the change of 2100. The test names its sources.

## Data

### Table `calendar`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | The name | 1 to 60 characters, one line, no space at either end, no control character |
| `colour` | `INTEGER NOT NULL` | 0 teal, 1 blue, 2 purple, 3 pink, 4 red, 5 orange, 6 green, 7 grey | 0 to 7 |
| `shown` | `INTEGER NOT NULL` | 1 if its events show, 0 if not | 0 or 1 |

### Table `event`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `calendarId` | `TEXT NOT NULL` | The `id` of its calendar, or `""` for My calendar | `""`, or 36 characters, lower case, a version 4 UUID |
| `title` | `TEXT NOT NULL` | The title | 1 to 200 characters, one line, no space at either end, no control character |
| `place` | `TEXT NOT NULL` | The place | 0 to 200 characters, as the title |
| `note` | `TEXT NOT NULL` | The note | 0 to 2,000 characters. No control character but `\n`. No space or line break at either end. |
| `allDay` | `INTEGER NOT NULL` | 1 for all day | 0 or 1 |
| `startDay` | `INTEGER NOT NULL` | The day it starts, in days since 1970-01-01 | 0 to 2,932,896: 1970-01-01 to 9999-12-31. For every week, one of the chosen days. |
| `startMinute` | `INTEGER` | The time it starts, in minutes after midnight | 0 to 1439, or null when all day |
| `endDay` | `INTEGER NOT NULL` | The day it ends. All day: its last day. | `startDay` to 2,932,896, at most `startDay` + 366, and + 31 with a repeat |
| `endMinute` | `INTEGER` | The time it ends | 0 to 1439, and not before `startMinute` on the same day; or null when all day |
| `zone` | `TEXT NOT NULL` | The name of its time zone | 1 to 64 characters of `A` to `Z`, `a` to `z`, `0` to `9` and `/ _ + - :`, or `""` when all day |
| `repeat` | `INTEGER NOT NULL` | 0 once, 1 every day, 2 every week, 3 every month, 4 every year | 0 to 4 |
| `every` | `INTEGER NOT NULL` | n of [the repeat](#repeats) | 1 to 99, or 0 when `repeat` is 0 |
| `weekdays` | `INTEGER NOT NULL` | Every week: a bit per day, as [Reminders' `weekdays`](../reminders/spec.md#table-reminder) | 1 to 127 for every week, else 0 |
| `lastDay` | `INTEGER` | The last date, or null for none | `startDay` to 2,932,896, or null. Null when `repeat` is 0. |
| `remind1`, `remind2`, `remind3` | `INTEGER` | [The reminders](#the-choices-in-the-form), in minutes before the start, or null | -1439 to 40,320 when all day, else 0 to 40,320. Each larger than the one before. After a null only nulls. |

1. Indexes on `calendarId`, on `startDay` and on `repeat`.
2. An event whose `calendarId` names a calendar that is deleted or not
   stored shows in My calendar. Its `calendarId` stays as it is, so the
   event goes back if the calendar comes back.
3. A name of a zone that the phone does not know is within the limits. A
   restore takes it ([Time](#time), point 5).

### Table `occurrence`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `eventId` | `TEXT NOT NULL` | The `id` of its event | 36 characters, lower case, a version 4 UUID |
| `originalDay` | `INTEGER NOT NULL` | The original day, in days since 1970-01-01 | 0 to 2,932,896 |
| `cancelled` | `INTEGER NOT NULL` | 0 changed, 1 cancelled | 0 or 1 |
| `title`, `place`, `note`, `allDay`, `startDay`, `startMinute`, `endDay`, `endMinute`, `zone`, `remind1`, `remind2`, `remind3` | As in `event` | What the changed occurrence has | As in `event` for one that does not repeat. When cancelled: texts `""`, `allDay`, `startDay` and `endDay` 0, the rest null. |

1. Indexes on `eventId` and on `startDay`.
2. No rule joins it to its event's repeat, since records arrive in any
   order ([One occurrence alone](#one-occurrence-alone), point 4).

### Table `settings`

The settings that belong to your data
([ADR 0036](../../adr/0036-app-settings-as-records.md)).

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `showMine` | `INTEGER NOT NULL` | 1 if My calendar is shown | 0 or 1 |
| `showHolidays` | `INTEGER NOT NULL` | 1 if the public holidays are shown | 0 or 1 |
| `showFeasts` | `INTEGER NOT NULL` | 1 if the feasts are shown | 0 or 1 |

The settings in use are found as in
[Water](../water/spec.md#the-settings-in-use). With no record, all three
are 1. The first change makes the record. As in
[Budget](../budget/spec.md#table-settings), it is never deleted, and a
deleted one is refused.

### The wiped form

| Table | Wiped content |
|---|---|
| `calendar` | `name` `""`, `colour` 0, `shown` 0 |
| `event` | `calendarId` and all texts `""`, `startMinute`, `endMinute`, `lastDay` and the reminders null, every other number 0 |
| `occurrence` | `eventId` `""`, `originalDay` 0, `cancelled` 0, the rest as when cancelled |

1. Each wiped form is outside its table's limits: an empty name, an empty
   title, no event. So a record that is not deleted is never in it, and a
   deleted record holds content within the limits, or exactly the wiped
   form. One that is partly wiped is refused.
2. The wipe keeps the four record fields, `updatedAt` too, and gives a new
   change number.

### On this phone only

| What | Where |
|---|---|
| For each item that needs them, by its `id`: the mark (`mark.<id>`), the end of its snooze (`snooze.<id>`) and the time of its notification on screen (`showing.<id>`), in milliseconds since 1970 UTC, 0 to 253,402,300,799,999; the original day these two are about (`day.<id>`, 0 to 2,932,896); and the [timing key](#when-it-reminds) they were written for (`for.<id>`, at most 200 characters) | One preferences file, `app.shkriuss.calendar`, in Calendar's private storage. IDs, times, numbers and names of time zones only, never a title. A value that cannot be read or is outside its limits counts as missing. Every write of them writes `for.<id>` too. |
| The state of sync on this phone | The seven `sync_` tables in `calendar.db` |

For an event that does not repeat, `day.<id>` is its start day; for a
changed occurrence, its original day. The files of `core/notify`,
`core/security` and `core/crypto` are as in Water.

## Limits, defaults and units

| What | Limit or default |
|---|---|
| Calendars | At most 20 shown calendars made in Calendar |
| Events | At most 20,000 shown events made in Calendar |
| Changed and cancelled occurrences | At most 20,000 shown records of shown events made in Calendar: "Calendar keeps 20,000 single dates. Delete some events to change more." |
| Days shown and chosen | 1 January 1970 to 31 December 2100. An occurrence outside them shows nowhere. |
| Upcoming | The next 365 days |
| A new event | In My calendar, not repeating. On today: from the next full hour, or tomorrow 00:00 from 23:00 on. On another day: at 09:00. One hour long. |
| **Snooze 10 min** | 10 minutes. Fixed. |

1. A count is not a limit of a value. A restore or sync can bring more.
   The counts stop only the actions that add. **Undo** always brings back
   what its delete took.
2. Dates and times follow the phone's language and its 12- or 24-hour
   setting, through Android's patterns. The dates on this page are
   examples in UK English.

## Deleting and the wipe

As in [Budget](../budget/spec.md#deleting-and-the-wipe), and:

1. **Delete** of an event, of all dates or of a calendar marks the
   records deleted in one transaction: the calendar, its events, and the
   records of their changed occurrences. Cancelled records stay
   ([One occurrence alone](#one-occurrence-alone), point 5).
2. **Undo** brings back the records of its action, as in
   [Tasks](../tasks/spec.md#a-press-twice-or-late). For an occurrence that
   was deleted alone, it deletes and wipes the record that the delete
   made, or writes back what the record held. Until the **Undo** ends,
   Calendar keeps those words in memory only. When it ends, Calendar
   checkpoints as after a wipe, so that the old words leave the files of
   the database too.
3. When the **Undo** ends, Calendar wipes the records of that action that
   are still deleted. Records that a Save deleted have no **Undo**, and
   are wiped right after it.
4. The sweep at every start, before a backup and after a restore,
   `secure_delete`, the checkpoint, and what a wipe cannot reach: a backup
   made before it, and old blocks of the flash storage. The exception for
   an old copy in the database file is as in
   [Notes](../notes/spec.md#removing-a-file-and-the-wipe), point 5.
5. Calendar never writes a record because another one is deleted or
   missing ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 10).
6. **A changed record that lost.** When two phones made a record for the
   same occurrence, and another one [counts](#one-occurrence-alone), the
   changed one that is older is deleted and wiped, with the `updatedAt` of
   the one that counts. It is the write of
   [ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md),
   `deleteAndWipeAt`: every phone that has both writes the same record,
   and a later edit of the lost one still wins. It runs after a page of
   sync, after a restore and at every start, but waits while an **Undo** of
   that occurrence is open here. One with the very same `updatedAt` is
   left alone. A cancelled one that lost holds no text and stays.

## When things go wrong

### Every stored value has limits

Every column above, and every value of the phone-only file, has its limits
in its table, also the rules that join two values:

- an all-day item has no times and no zone, and another one has all three;
- an item does not end before it starts, and is not too long;
- the parts of a repeat are all there or all missing, and the start is on
  a chosen day of the week;
- the reminders are in order, each once, and negative only for all day;
- a cancelled occurrence holds no content;
- a deleted record holds its content, or exactly its wiped form.

The form and the dialogs never write a value outside them. A restore
refuses a record with any value outside them, and rolls back
([Backup contents](#backup-contents)). Sync skips such a record as "not
valid".

### Stopped between two writes

The database is the truth. As in
[Tasks](../tasks/spec.md#stopped-between-two-writes), it is written before
the phone-only file, the notification and the alarms, but for **Undo**,
which writes the phone-only values first. The next start mends every stop
from the database.

| Action | Writes, in order | If Calendar stops in between |
|---|---|---|
| Save an event or one occurrence | One transaction, with the changed occurrences it deletes; then the phone-only values; the notification goes; `notify.sync()`; the wipe | After the transaction it is saved. Old values count as missing where the timing key changed. The next start does the rest. |
| Save a calendar, or a tick of **Show** | One transaction | Nothing is left to do. |
| Delete one occurrence | One transaction; then its notification and snooze go; the checkpoint when its **Undo** ends | It is deleted. **Undo** is gone. The next start removes its notification, drops a snooze about it, and checkpoints. |
| Delete an event or a calendar | One transaction; then the values and the notifications go | Deleted. **Undo** is gone, and the next start wipes and removes the notifications. |
| **Undo** | The phone-only values of the items it brings back, mark now; then one transaction | Before the transaction, these are not items yet, and their values count for nothing. After it, nothing is left to do. The values of an event that was not deleted are not written. |
| The wipe | One transaction; the checkpoint | The next start does what is missing. |
| **Snooze 10 min** | One write of the phone-only file | Nothing is half done. |
| The alarm handler | As [Reminders' handler](../reminders/spec.md#the-rule) | As there: a reminder is never lost, and can show once more. |
| A restore | One transaction; the sweep; the phone-only values, mark now; `notify.sync()` | The records are restored. An item with the same timing key as before keeps the mark it had on this phone, so it can remind late, once. |

### A write fails

| What fails | What follows |
|---|---|
| Saving the form | Nothing changes. The form stays with what was typed, and says above its buttons: "Could not save the event. Try again." |
| Saving the calendar dialog | Nothing changes. The dialog stays open: "Could not save the calendar. Try again." |
| A tick of **Show** | Nothing changes, and the tick goes back: "Could not save the setting. Try again." |
| A delete or an **Undo** | Nothing changes: "Could not change your events. Try again." A failed **Undo** keeps its **Undo**, as in Notes. |
| The phone-only file, after the database | The change of the database stays, and this run of Calendar goes on with the values as they should be. The next write of the file brings it up to date. If Calendar stops before that, the values count as missing: the mark is as [When it reminds](#when-it-reminds), point 3, says, with no snooze. So a reminder that passed more than a minute before the next start does not show. |
| **Snooze 10 min** | Nothing changes. The notification stays with its button, so the press can come again. |
| The alarm handler | The notice of `core/notify` takes its place. |
| The wipe or the checkpoint | Tried again at the next end of an **Undo** or the next start. Before a backup, the backup stops. |
| Reading the database for a screen | `ShkErrorState`: "Could not open your events." The holidays do not show alone. |
| A backup or a restore | As in [Water](../water/spec.md#reading-data-version-1). A restore rolls back. |

### A press twice or late

| Press | What follows |
|---|---|
| **Add an event**, **Edit**, **Save**, **Delete**, a dialog's button, twice | One press at a time: one form, one save, one delete. |
| **Only Mon 16 Nov** after that occurrence was changed elsewhere | It acts on the record that counts now. |
| **Previous month** or **Next month** pressed fast | Each press moves one month. |
| **Show** twice | Each press counts: shown, then hidden. |
| **Undo** twice, or after the records changed again | Once, and only on its records whose change number is still the one the delete gave them, as in [Tasks](../tasks/spec.md#a-press-twice-or-late). |
| **Snooze 10 min** twice | The snooze stays at its first end. |
| **Snooze 10 min** on an old notification, or after the event or that occurrence was changed or deleted | Not current: it only removes its own notification, never a newer one. |
| A tap on a row deleted in that moment | Nothing opens. The row goes. |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| Another time zone | Events show at the clock time of the same moment, maybe on another day. All-day events keep their dates, and their reminders come at the same clock time there. One that showed can show again further west, as in Reminders. |
| Summer time starts or ends | As [Time](#time), points 2 and 4, say. A reminder "1 day before" is 24 hours before the start, so on such a day the clock says another hour. For an all-day event it keeps the hour. |
| Android gets new rules for a time zone | Events of that zone keep their clock time in it. Their moments follow at the next start, and so do their alarms. |
| Midnight, or a change of time, date or zone, on screen | Today moves, and so does the chosen day if it was today. Upcoming drops what ended. |
| The clock is set forward past a reminder | It shows at once, late. |
| The clock is set back | A reminder can show again: the mark is never later than now. `updatedAt` still moves forward. |
| The form open across a change | It keeps what it shows. Its zone does not follow the phone. |
| The clock before 1970 or after 2100 | Today is held to the nearer end, and Upcoming starts there. Reminders go by the clock as it is. |

## The recovery key

As in [Tasks](../tasks/spec.md#the-recovery-key): only a backup, a
restore, the app lock or turning on sync needs it.

## Backup contents

Calendar follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).
Four types, named after their tables. The record fields travel in the
container. Deleted records are there only wiped. Numbers are big-endian.
An ID is 16 bytes, as the
[container writes one](../../architecture/backup-format.md#record), and 16
zero bytes for `""`. A text is its length in bytes, 2 bytes unsigned, and
its UTF-8. A null day or time is -1. A null reminder is -2147483648.

`calendar`: `colour` 1 byte, `shown` 1 byte, the name (length 1 to 240).
4 + n bytes.

`event`, 59 + z + n + p + m bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `calendarId` |
| 16 | 1 | `allDay` |
| 17 | 4 | `startDay`, int32 |
| 21 | 4 | `startMinute`, int32 |
| 25 | 4 | `endDay`, int32 |
| 29 | 4 | `endMinute`, int32 |
| 33 | 1 | `repeat` |
| 34 | 1 | `every` |
| 35 | 1 | `weekdays` |
| 36 | 4 | `lastDay`, int32 |
| 40 | 12 | `remind1`, `remind2`, `remind3`, int32 each |
| 52 | 1 | z, the length of `zone`, 0 to 64 |
| 53 | z | `zone`, in ASCII |
| 53 + z | 2 + n | The title, n 1 to 800, or 0 when wiped |
| 55 + z + n | 2 + p | The place, p 0 to 800 |
| 57 + z + n + p | 2 + m | The note, m 0 to 8,000 |

`occurrence`, 57 + z + n + p + m bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `eventId` |
| 16 | 4 | `originalDay`, int32 |
| 20 | 1 | `cancelled` |
| 21 | 1 | `allDay` |
| 22 | 16 | `startDay`, `startMinute`, `endDay`, `endMinute`, int32 each |
| 38 | 12 | `remind1`, `remind2`, `remind3`, int32 each |
| 50 | ... | z and `zone`, the title, the place and the note, as in `event`. n is 0 when cancelled or wiped. |

`settings`, 3 bytes: `showMine`, `showHolidays`, `showFeasts`.

The calendar "Work", blue and shown, with the ID
`6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b`. In it "Standup" in "Room 2", from
Mon 16 Nov 2026, 14:00 to 15:00 in Tbilisi, every 2 weeks on Mon and Thu
until 30 Jun 2027, with reminders 15 minutes and 1 day before. Its ID is
`7c9e6679-7425-40de-944b-e07fc1f90ae7`. Its Thu 19 Nov moved to Fri 20
Nov, 10:00 to 11:00, in "Room 5", with one reminder. Its Mon 30 Nov
cancelled. And the settings with everything shown:

```text
01 01 0004 576f726b
6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 00 00005125 00000348 00005125 00000384 02 02 09 00005207 0000000f 000005a0 80000000 0c 417369612f5462696c697369 0007 5374616e647570 0006 526f6f6d2032 0000
7c9e6679742540de944be07fc1f90ae7 00005128 00 00 00005129 00000258 00005129 00000294 0000000f 80000000 80000000 0c 417369612f5462696c697369 0007 5374616e647570 0006 526f6f6d2035 0000
7c9e6679742540de944be07fc1f90ae7 00005133 01 00 00000000 ffffffff 00000000 ffffffff 80000000 80000000 80000000 00 0000 0000 0000
01 01 01
```

Wiped, a calendar, an event and an occurrence:

```text
00 00 0000
00000000000000000000000000000000 00 00000000 ffffffff 00000000 ffffffff 00 00 00 ffffffff 80000000 80000000 80000000 00 0000 0000 0000
00000000000000000000000000000000 00000000 00 00 00000000 ffffffff 00000000 ffffffff 80000000 80000000 80000000 00 0000 0000 0000
```

1. Writing is as in [Water](../water/spec.md#writing): the wipe first,
   then every record once, no files. If the wipe fails, no backup:
   "Calendar could not finish deleting some events first. Try again." An
   event whose calendar is not here goes in, and so does an occurrence
   whose event is not.
2. The restore takes the records in one transaction, through
   `RecordWriter.takeFromBackup`. It rolls back at any of these:
   - another type name, or a length other than its fields give;
   - a text that is not UTF-8, or a zone with another character;
   - any value outside the limits of [the tables](#data), with
     [the rules that join two values](#every-stored-value-has-limits), and
     an ID that is neither a version 4 UUID nor allowed to be zero;
   - a record that is not deleted in the [wiped form](#the-wiped-form), a
     deleted one that is partly wiped, or a deleted settings record;
   - a record ID that is not a version 4 UUID, which `takeFromBackup` does
     not check, or an ID that is there twice in one type;
   - a record time outside its limits
     ([data.md](../../architecture/data.md#records-from-a-backup));
   - a File entry.
3. Then Calendar sweeps. Each item it took counts from that moment, so a
   reminder that passed before then does not show. A sheet, a form or a
   dialog whose record the restore deleted closes.
4. An event with a title of 20 bytes, no place, no note and the zone
   `Asia/Tbilisi` takes 39 + 5 + 91 = 135 bytes in the body. 20,000 such
   events take about 2.7 MB.

## Sync

Calendar syncs through the Sync app, as [Water does](../water/spec.md#sync).
Its records go as [Budget's](../budget/spec.md#sync) do, and its reminders
follow as [Tasks'](../tasks/spec.md#every-phone-reminds) do. Each part of
those sections holds, except what this section says. Sync is off at first.

### What syncs

1. Every calendar, event, occurrence record and settings record. A deleted
   one goes only wiped, once its **Undo** is over. A cancelled occurrence
   is not a deleted record: it goes at once. The holidays never go.
2. A sealed record holds the record as a backup does, in data version 1.
   An event at its limits takes about 9,700 bytes, far inside 524,288. Its
   length gives away the length of its texts and of the zone's name
   together ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1). Its times and its repeat have a fixed length.
3. The later edit of a record wins as a whole. An occurrence is a record
   of its own. So two phones can change two dates of one event, and one of
   them its title, and nothing is lost. If both change the same date, the
   later edit counts and the other is wiped
   ([One occurrence alone](#one-occurrence-alone), point 2).
4. Records may arrive in any order. An event whose calendar has not come
   yet, or is deleted, shows in My calendar. A changed occurrence whose
   event has not come shows by itself, in My calendar. A cancelled one
   shows nowhere, and once its event comes, that date does not show.
5. An event deleted on one phone while one of its dates is changed on
   another leaves that changed date on every phone, as an entry of its
   own. You can delete it. The other way round, an event deleted on one
   phone and edited later on another comes back on every phone. The dates
   you deleted stay away, but the dates you changed come back as the event
   has them: their own words and times were deleted with it. The same
   holds for a new repeat that left them out, when a later edit elsewhere
   brings the old repeat back.
6. **Show** syncs, as every setting does: a calendar hidden on the tablet
   is hidden on the phone.
7. The screens show what came at once. A save of a form open meanwhile
   writes only what changed in it
   ([The event form](#the-event-form), rule 8).

### Every phone reminds

As in [Tasks](../tasks/spec.md#every-phone-reminds). **Snooze 10 min** on
one phone does nothing on another. Once a page of a fetch is written, the
phone-only values follow what it brought:

| What came | What follows on this phone |
|---|---|
| An item that is new here, or back after a delete | It counts from now: its mark is the current moment, with no snooze. |
| A new timing or new reminders | The mark is now, the snooze ends, and its notification goes. |
| An item that is no longer one: deleted, cancelled, or another record of its occurrence counts now | Its notification, snooze and values go. |
| A record of an occurrence that counts now, in place of another | If it is a changed one, it counts from now. |
| A changed or cancelled occurrence | The event's snooze and notification go if they are about it. |
| Anything else, or a version that loses | Nothing. |

The step runs, counts "now", and leaves alone an item changed here
meanwhile, as Tasks' points 1, 2 and 4 say, with the timing key and the
delete as what it compares.

### Settings, pokes and the courier provider

1. Settings gets the section **Sync** of `core/sync-client`, between
   Backup and Security: "Install the Sync app to sync Calendar."
2. While sync is on, Calendar pokes the Sync app after each write of its
   own that changed a record: a Save, a tick of **Show**, a delete,
   **Undo**, a wipe and a restore. Also when sync is turned on. **Snooze
   10 min** and the handler change no record, so they poke nothing.
3. The courier provider is as [Water's](../water/spec.md#the-courier-provider),
   authority `app.shkriuss.calendar.courier`.

### If something goes wrong

As in [Budget](../budget/spec.md#if-something-goes-wrong), and: if
Calendar stops between a page and the step after it, the step no longer
knows what came. The phone-only values count only for their timing key. So
an item that came with another timing gets the current moment as its mark
when Calendar next sets its alarms, at the latest at its next start. The
review removes the notifications that no longer fit.

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.POST_NOTIFICATIONS` | `core/notify` | To show reminders. The user allows it or not. |
| `android.permission.USE_EXACT_ALARM` | `core/notify` | To remind at the exact minute ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md)) |
| `android.permission.RECEIVE_BOOT_COMPLETED` | `core/notify` | To set the alarms again after a restart |
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no network (hard rule 4), no contacts, no place,
   no storage. Calendar never asks for `READ_CALENDAR` or
   `WRITE_CALENDAR`: Android's own calendar is open to every app that has
   them. So other apps do not see your events, and Calendar does not see
   theirs.
2. The manifest rules of Water: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
   and the receiver of `androidx.profileinstaller` removed, Android's own
   backup and device transfer off.
3. Exported: `CalendarActivity`, the handover screen and status provider
   of `core/security`, authority `app.shkriuss.calendar.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)), and the
   courier provider, which answers only the Sync app. `<queries>` names
   the Sync app's two courier authorities. `CalendarActivity` takes no
   event, date or file from another app.
4. Not exported: the three receivers of `core/notify`, and the screen-off
   receiver of the app lock, registered at runtime.
5. The app lock screen has "Show the text in notifications", as in Water.

## TalkBack

As in Water and Tasks, and:

1. A day of the grid is one item, a button: "Monday 16 November, 2 events",
   then "New Year, public holiday", "today" and "selected" where they
   apply. The dots, the "+" and the line are not read.
2. After a move, the new month is announced, as in
   [Budget](../budget/spec.md#talkback), point 6. After a tap on a day,
   its heading is announced.
3. An event's row is one item: "Standup, from 14:00 to 15:00, Room 2,
   Work". A colour is never the only sign: the row names the calendar, and
   each choice of a colour has its name.
4. The headings of days, Calendars, Reminders and Repeat are headings.
5. In the form, a date and its time read "Start date", "Start time", "End
   date" and "End time" before their value. "Remove the reminder 15 minutes
   before" for a reminder.
6. A row of Settings is one item with its state: "Work, blue, shown". Its
   actions: "Show" or "Hide", and "Edit".
7. Errors under a field, the line of a failed save and the snackbars, with
   **Undo**, are announced. The notification button has only its visible
   text.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/design` | `ShkMonthGrid`, a month of days with a chosen one, today, dots and a line for each day, as [Month](#month) says. It holds no event and no text of the app. |
| `core/design` | Eight mark colours, by the names of [`colour`](#table-calendar), each with a value for the light and the dark theme, at least 3:1 on every background, checked by the unit test of the tokens. Only for marks, never for text. `ShkListItem` and `ShkRadioGroup` get an optional mark at the start. The values are in [ADR 0060](../../adr/0060-eight-colours-for-marks.md). |
| `android/settings.gradle.kts` | The include lines of Calendar's two modules, with the owner's sentence |
| The APK rules check | Calendar's allow list of the five permissions, with the owner's sentence |

1. Samples in Catalog, tests and screenshots, as for every component. With
   no mark, every row stays as it is.
2. `core/notify` lacks nothing: an alarm in the past fires late, and it
   sets the 100 soonest.
3. The rest is there once the code moves of
   [ADR 0054](../../adr/0054-repeated-app-code-moves-into-core.md) that
   come first are done.

## Out of scope for version 1

- Import and export of calendar files (`.ics`). The stored data leaves
  room for them. What a file can say and Calendar cannot, such as the
  second Tuesday of a month, would need a new data version.
- Accounts, calendars from the network, invitations, guests, answers,
  sharing, Android's own calendar.
- Views of a week or a day with an hour grid, a year view, week numbers.
- "This and all later dates", the second Tuesday of a month, an end after
  a number of times, bringing a cancelled date back after its **Undo**.
- An end in another time zone than the start, times shown in two zones in
  the lists.
- Search, attachments, links in texts, a map, a colour for one event, a
  calendar that is chosen by itself for new events.
- A reminder of your own length, reminders of holidays, an alarm that
  rings on.
- Fasts, other saints' days, holidays of other countries, your own
  yearly lists.
- Tasks, reminders and other apps' entries in the calendar.
- Reminders before the first unlock after a restart
  ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md),
  point 5).
- Widgets, tiles, shortcuts, Wear OS, Georgian, "restore as it was".

## Decided by the owner

The app's rules: Georgian public holidays and Georgian Orthodox feasts
worked out on the device, tests against published dates for 2020 to 2040,
and no network calendar accounts in version 1. The owner asked this page
to give every value its limits, and to say what happens when Calendar
stops between two writes, when a write fails, when a press comes twice or
late, and when the clock or the time zone changes
([When things go wrong](#when-things-go-wrong)). And five answers:

1. **An event stays at its moment when you travel.** It keeps its time
   zone ([Time](#time)). Not the same clock time everywhere, as in
   Reminders and Tasks.
2. **Repeats** with an interval, such as every 2 weeks, and an optional
   last date, and a single date can be changed or deleted
   ([Repeats](#repeats)).
3. **Several calendars**, each with a name and a colour, and each can be
   hidden.
4. **No import of calendar files** in the first version.
5. **The text of a deleted event is wiped** once **Undo** is gone, as in
   Notes, Budget and Meals.

The plan that came with these questions, and that the owner let stand,
also had: a month and a list of what comes, with no hour grid; up to three
reminders and **Snooze 10 min**; two groups of holidays that can each be
turned off, with no fasts; and no access to Android's own calendar.

## Assumptions

Choices this page made without a decision by the owner on that point.

1. An event whose calendar is hidden still reminds.
2. **Show** is part of the records, so it is in a backup and syncs.
3. My calendar is fixed and not a record, so two phones never make two of
   it. It is teal, and cannot be renamed. New events start in it.
4. **Delete** of a calendar deletes its events, after a question, with
   **Undo**, as Tasks does with a list.
5. A changed date is a copy with all its parts. A later edit of all dates
   does not reach it. It is deleted when a new repeat leaves it out, after
   a question.
6. A changed date whose event was deleted on another phone stays, as an
   entry of its own. A cancelled date stays cancelled also when its event
   is deleted and comes back.
7. A tap opens a sheet to read, with **Edit** and **Delete**, not the form
   as in Tasks.
8. Every week counts its weeks from Monday.
9. A new event reminds 15 minutes before, and an all-day one at 09:00 on
   the day. The other choices, and the limit of 4 weeks.
10. The latest missed reminder shows also when the event is over.
11. Limits: 20 calendars, 20,000 events, 20,000 single dates, a title and
    a place of 200 characters, a note of 2,000, 366 days, and 31 for a
    repeating event.
12. A name of a time zone that the phone does not know is kept, and the
    times show as typed.
13. The list of feasts: Easter, the twelve great feasts, and six Georgian
    ones. The English names of the holidays.
14. Public holidays from 2020 on, the first year that the tests check.
15. The eight colours, by name. Their values:
    [ADR 0060](../../adr/0060-eight-colours-for-marks.md).
16. The words of every screen, dialog and notification.
17. A fixed binary content. The type names are the table names.
18. A changed date that lost against another phone's is deleted and wiped
    with the time of the one that counts, as ADR 0046 does with a file
    ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
    point 10).

## Open

1. **The list of public holidays** comes from secondary sources. The owner
   compares it with Article 30 of
   [the law](https://matsne.gov.ge/ka/document/view/1155567), also that 17
   May counts from 2025 on.
2. **Speed.** Month and the alarms read every repeating event, since any
   of them can fall in any month, and each save sets the alarms again. In a
   unit test on a computer, with 2,000 repeating events and 2,000 single
   dates, that takes less than a tenth of a second, and with 19,000 of each
   about half a second. It is not measured on a phone, nor is the delete of
   a large calendar.
3. **An event of which every date was cancelled**, each on another phone,
   shows nowhere and stays stored.
4. **Changed dates of an event that comes back.** They return as the event
   has them ([What syncs](#what-syncs), point 5). Their words were wiped,
   so nothing can bring them back.
5. **One ID in two record types**, as Tasks' open item 6
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
6. **Backups made before a wipe** still hold the deleted events. The user
   guide says so, as Notes' does.
7. **Many missed reminders at once**, **"local only" for a watch** and
   **how TalkBack reads the button**, as
   [Reminders' open items](../reminders/spec.md#open).
