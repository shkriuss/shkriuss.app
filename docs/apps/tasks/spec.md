# Tasks: specification

What Tasks does, screen by screen, what it stores, when a task reminds,
what happens when something goes wrong, and what goes into its backup.
Where Water or Reminders already decided a part, this page links to
[Water's specification](../water/spec.md) or
[Reminders' specification](../reminders/spec.md) and says only what
differs. If this page is wrong, or silent on something that is not
small, the fix is a change to this page first, agreed with the owner.

- Package `app.shkriuss.tasks`. App name in keys and backups: `tasks`.
  Modules `android/feature/tasks` and `android/app/tasks`.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Tasks is for

Tasks keeps the things you have to do, in lists, with a due date if you
want one, a repeat, and a reminder on the due day. It keeps everything
on your phone, with no account and no network.

## At a glance

| Part | Choice |
|---|---|
| Screens | Today, Lists with one list open, Settings, and the task form |
| Stored | Lists and tasks, in two record tables, `task_list` and `task` |
| Inbox | A fixed list for tasks in no list. Not a record. |
| Due dates | Optional. A local date. No time zone is stored. |
| Repeats | As Reminders: once, every day, every week on chosen days, every month, every year |
| Done on a repeating task | The same task moves to its next date after today |
| Reminders | Optional: a time on the due day. One per task. |
| Notification buttons | **Done** and **Snooze 10 min** |
| Missed reminders | Shown late, once |
| Backup | Data version 1. Two record types. No files. |
| Sync | Off at first. Every list and task, through the Sync app. Every phone reminds ([Sync](#sync)). |
| Permissions | The five of Water. No network. |

## As in Water and Reminders

| Part | What differs in Tasks |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `TasksActivity`. The destinations are **Today** (the start), **Lists** and **Settings**. Back from an open list goes to Lists. |
| [Asking for notifications](../reminders/spec.md#as-in-water) | As Reminders, after a save that sets a reminder. The text: "Tasks reminds you of a task with a notification. Android asks next whether Tasks may show notifications." The task is saved either way. |
| [Settings screen](../water/spec.md#settings-screen) | Only Backup, Sync, Security and About, as in Reminders. Tasks has no settings of its own. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Tasks", "drinks" becomes "tasks": "It holds 42 tasks." The file: `tasks-2026-11-16.shkbackup`. |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Tasks keeps its own list and texts, as [Reminders' decision 12](../reminders/spec.md#decided-by-the-owner) says. |
| [The database](../water/spec.md#the-database) | `tasks.db`, version 2, the tables [`task_list`](#table-task_list), [`task`](#table-task), `change_counter` and the seven `sync_` tables. Version 2 adds the `sync_` tables: the step from version 1 creates them empty and changes no record. |
| [A damaged file](../water/spec.md#a-damaged-file) | The same, for `tasks.db`. "Water" becomes "Tasks", "drinks" becomes "tasks". The words about reminders that may not come stay. |
| [On this phone only](../water/spec.md#on-this-phone-only) | Its first row is [Tasks' own file](#on-this-phone-only). The `sync_` tables are in `tasks.db`. |
| [Files](../water/spec.md#files) | Nothing: no files. The pending file key move is finished at once, with the same warning. |
| [Permissions](../water/spec.md#permissions) | The same five and the same manifest rules. Exported: `TasksActivity`, and the handover screen and status provider of `core/security`, authority `app.shkriuss.tasks.keeper` ([ADR 0041](../../adr/0041-the-handover-between-apps.md)). Also the courier provider of `core/sync-client`, authority `app.shkriuss.tasks.courier`, which answers only the Sync app ([The courier provider](#the-courier-provider)). `<queries>` names the Sync app's two courier authorities. |
| [Limits of Android](../../architecture/notifications.md#limits-of-android) | As for Reminders: a missed reminder shows late, once. |

## Words used on this page

- **Task.** One thing to do, with a title. **List.** A named group of
  tasks that you make. **Inbox.** The list of tasks that are in no list.
- **Open** and **done.** A task is open until it is ticked.
- **Due day.** The local date a task is due. **Overdue.** Open, with a
  due day before today. **Today.** The phone's date now.
- **Reminder moment.** The due day at the reminder time, in the phone's
  time zone now. **The mark** and **late**, as in
  [Reminders](../reminders/spec.md#words-used-on-this-page).

## Screens

### Today

1. Top bar: "Today".
2. The notification line of
   [Reminders' Upcoming](../reminders/spec.md#upcoming), while an open
   task has a reminder to come and notifications cannot show, with
   "Reminders" replaced by "Tasks". For `ChannelOff` it names the
   channel: "Task reminders are turned off in Android's settings. Your
   reminders are silent."
3. Section **Overdue**: open tasks with a due day before today, oldest
   first. Section **Today**: open tasks due today. Within a day: tasks
   with a reminder first, by time, then the others, oldest first. Ties:
   `createdAt`, then `id`. A section with no task is left out, with its
   heading.
4. A row: a tick box, the title, and under it the list, the date if
   overdue, the reminder time and the repeat: "Home · 09:00 · Every
   day", "Inbox · Mon 16 Nov · Every week". A date has its year only
   when it is not this year, as in Reminders: "Tue 30 Dec 2025". A tap
   on the row opens the form.
5. A tick marks the task done, or moves a repeating task to its next
   date ([Repeats](#repeats), point 3). A snackbar, "Task done", or "Next: Wed 18
   Nov" for a repeating task, with **Undo**.
6. With no task in either section: "Nothing due today."
7. A floating button, "Add a task": the form, due today, in Inbox.

### Lists

1. Top bar: "Lists". The row **Inbox** first, then each list by name, in
   the phone's language order. Ties: `createdAt`, then `id`. Each row has
   its count of open tasks at the end: "4 open".
2. A floating button, "New list": a dialog with one field, **Name**, and
   **Save** and **Cancel**. The field asks the keyboard not to learn
   what is typed, as the title does.
3. A tap opens the list. Under 840dp it opens in place, with Back. From
   840dp, `ShkListDetailScaffold`: the lists, 360dp wide, and the open
   list beside them, or "Choose a list."

### A list

1. Top bar: the list's name. A menu with **Rename** and **Delete list**,
   except on Inbox, and **Delete done tasks** while there are any.
2. The open tasks: those with a due day first, by due day, then by
   reminder time, those without one last; then those with no due day,
   oldest first. Ties: `createdAt`, then `id`. Rows as on Today, except
   the line under the title: no list's name, and the due day always,
   "Today" or its date, then the reminder time and the repeat: "Today ·
   09:00 · Every day", "Fri 20 Nov · Every week". With no due day,
   nothing under the title.
3. Section **Done**: done tasks, the last one done first. The row says
   "Done Mon 16 Nov". Clearing its tick opens the task again, with no
   snackbar.
4. With none: "No tasks in this list. Tap Add a task to make one."
5. A floating button, "Add a task": the form, in this list, with no
   due day.
6. **Delete list** asks "Delete the list Home?", "This deletes 12
   tasks." (or "The list is empty."), with **Delete** and **Cancel**.
   It deletes the list and the tasks it counted that are still in the
   list. A task that sync brought into the list while it asked stays,
   and shows in Inbox.
   The list closes. A snackbar, "List deleted", with **Undo**.
7. **Delete done tasks** asks "Delete 12 done tasks?", with **Delete**
   and **Cancel**. A snackbar, "12 tasks deleted", with **Undo**.

### The task form

A bottom sheet at every width. "New task" or "Edit task":

1. **Title**: as [Reminders' title](../reminders/spec.md#the-reminder-form),
   point 1: one line, the keyboard opens for a new task only, and it
   asks the keyboard not to learn what is typed.
2. **List**: the list's name. A tap opens a dialog, "List", with Inbox
   and every list as a `ShkRadioGroup`. A tap on one chooses it and
   closes the dialog. Its one button, **Cancel**, closes it with no
   change.
3. **Due date**: "No due date" and **Add a due date**, or "Mon 16 Nov
   2026" and **Remove**. A tap on the date opens `ShkDatePicker`, from
   today to 31 Dec 2100. An earlier due date stays until it is changed.
   **Remove** also removes the repeat, its days and the reminder.
4. With a due date: **Repeat**, the five choices of Reminders, and for
   Every week the seven day chips. Choosing Every week with no day
   chosen selects the day of the date. The days stay while another
   repeat is chosen. For a repeat, a line: "Dates: Wed 18 Nov, Fri 20
   Nov, Mon 23 Nov, …".
5. With a due date: **Remind me**, a `ShkCheckbox`, and when it is on,
   **Time**, which opens `ShkTimePicker`. It starts at 09:00. When the
   due day is today and 09:00 has passed, it starts at the next full
   hour of today, or at 23:59 when no full hour is left. In the minute
   23:59 that time has passed too, and rule 3 says so.
6. For a done task, a line: "Done on Mon 16 Nov."
7. **Save** and **Cancel**, and **Delete** when editing.

Rules:

1. A title has 1 to 200 characters, counted as Unicode code points,
   without spaces at either end: "Enter a title." or "A title has at
   most 200 characters."
2. For Every week, at least one day: "Choose at least one day."
3. A reminder moment that is not later than the current minute is
   refused, by the time picker and at Save: "That time has passed." The
   moment decides, not the time on the clock: on the day the clock jumps
   from 02:00 to 03:00, 02:30 is the moment 03:30, so at 03:10 it is
   still to come, and the form takes it. It is checked only when the
   due date, the repeat, the days, the time or **Remind me** changed. A
   change of the title or the list alone keeps a reminder that passed.
4. At most 5,000 tasks that are not deleted: "Tasks keeps 5,000 tasks.
   Delete some to add more." A list name has 1 to 60 code points, as a
   title: "Enter a name." or "A name has at most 60 characters." At most
   100 lists: "Tasks keeps 100 lists. Delete one to add another." The
   form checks a count when it adds; a restore can bring more.
5. A wrong field shows its words under it, and Save does nothing. Save
   with no change writes nothing. A new task: the snackbar "Task added".
6. Delete closes the form, with the snackbar "Task deleted" and
   **Undo**. If a form opens while a snackbar shows, the snackbar moves
   into the sheet, under the buttons, and goes back to the screen with
   the sheet.
7. If the task is deleted elsewhere while its form is open, the form
   closes.
8. A save writes only what changed in the form, so it never brings back
   a due date or a repeat that was removed elsewhere while the form was
   open, as by sync. The due date, the repeat and the days count each on
   its own: a new due date keeps the repeat and the days as they are
   now, counted from it, and a new repeat or new days count from the due
   date as it is now. New days on a repeat that is no longer Every week
   are not written. If only the reminder time or **Remind me** changed,
   to a reminder, and the task has no due date now, Save writes nothing,
   also not the title or the list. The form then shows the due date as
   it is now, "No due date", keeps the title and the list as typed, and
   says under the due date: "This task has no due date now. Add one to
   set a reminder." If a repeat was chosen (Every day, week, month or
   year), but not a due date, and the task has no due date now, Save
   writes nothing in the same way, and the words are "This task has no
   due date now. Add one to repeat it."
   A new due date takes the words away, and the next Save writes it. If
   only the reminder time or **Remind me** changed, the time counts on
   the due date as it is now. If it has passed there (rule 3), Save
   writes nothing. The form then shows the due date, the repeat and the
   days as they are now, keeps the title, the list and the time as
   typed, and says "That time has passed." If the due date, the repeat
   or the days changed, the time counts on the due date that Save gives.
   If it has passed there, Save writes nothing, and the form shows that
   due date: what changed in the form, the time included, with the
   other parts as they are now, and says "That time has passed."
9. **Cancel** writes nothing. Back, a swipe down or a tap outside does
   the same when nothing changed. With a change, or while the form says
   that its save was refused, they ask "Discard your changes?", with
   **Discard** and **Keep editing**, as in
   [Meals](../meals/spec.md#the-meal-form). While Save writes, they close
   the form at once, and the save goes on. If it is refused, the form
   opens again with what was typed and says why, unless another form
   opened meanwhile. Only a tap on a notification closes an open form
   with no question, and what was typed is gone: it starts the screens
   anew, as in every app
   ([notifications.md](../../architecture/notifications.md#how-alarms-are-kept-right)).

## Data

### Table `task_list`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | The list's name | 1 to 60 code points, one line, no space at either end, as Reminders' title |

### Table `task`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `listId` | `TEXT NOT NULL` | The `id` of its list, or `""` for Inbox | `""`, or 36 characters, lower case, a version 4 UUID |
| `title` | `TEXT NOT NULL` | The title | 1 to 200 code points, one line, no space at either end, as Reminders' title |
| `dueDay` | `INTEGER` | The due day, in days since 1970-01-01, or null | Null, or 0 to 2932896 |
| `repeat` | `INTEGER NOT NULL` | 0 once, 1 every day, 2 every week, 3 every month, 4 every year | 0 to 4. 0 when `dueDay` is null. |
| `weekdays` | `INTEGER NOT NULL` | Every week: a bit per day, as [Reminders' `weekdays`](../reminders/spec.md#table-reminder) | 1 to 127 for every week, else 0 |
| `repeatFrom` | `INTEGER` | The day the repeat counts from | Null when `repeat` is 0. Otherwise 0 to `dueDay`, and `dueDay` is one of its [dates](#repeats). |
| `remindMinute` | `INTEGER` | The reminder time, in minutes after midnight, or null | Null, or 0 to 1439. Null when `dueDay` is null. |
| `doneAt` | `INTEGER` | When the task was done, in milliseconds since 1970 UTC, or null while open | Null, or 0 to 253,402,300,799,999, as the [record times](../../architecture/data.md#record-fields) |

1. Indexes on `listId` and on `dueDay`.
2. A task whose `listId` names a list that is deleted or not stored
   shows in Inbox, and its form shows Inbox. Its `listId` stays as it
   is, so the task goes back if the list comes back. Only a restore,
   [sync](#what-syncs), or **Delete list**, for a task that sync
   brought into the list while it asked ([A list](#a-list), point 6),
   can make such a task.
3. Deleted records keep their content: Tasks does not clear the
   content of a deleted record. Whether an app does is decided for each
   app ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).

### On this phone only

| What | Where |
|---|---|
| For each task, by its `id`: the mark (`mark.<id>`, minutes since 1970-01-01 00:00 local, 0 to 4,223,371,679), the end of its snooze (`snooze.<id>`) and the time of its notification on screen (`showing.<id>`), both in milliseconds since 1970 UTC, 0 to 253,402,300,799,999, and the [reminder number](#reminders-of-a-task) they were written for (`for.<id>`, 0 to 33,786,969,119) | One preferences file, `app.shkriuss.tasks`, in Tasks' private storage. Ids, times and numbers only, never a title. A value that cannot be read or is outside its limits counts as missing. The first three count only while `for.<id>` is the task's reminder number now; otherwise all three count as missing. Every write of them writes `for.<id>` too. |

## Repeats

1. The **dates** of a repeat are
   [Reminders' occurrences](../reminders/spec.md#occurrences), with
   `repeatFrom` in place of `day`: each day, each chosen weekday, the
   same day of each month (the last day of a shorter month), or the same
   day of each year (28 February for 29 February).
2. Saving a new due date, repeat or days on a repeating task sets
   `repeatFrom` to the date in the form, and `dueDay` to the first date
   of the repeat on or after it. A new repeat or new days alone count
   from the due date as it is now, which sync may have changed while the
   form was open ([The task form](#the-task-form), rule 8). On a task without a repeat, `dueDay` is
   the date in the form and `repeatFrom` is null.
3. **Done** on a repeating task sets `dueDay` to the first date of the
   repeat that is later than both the old `dueDay` and today. The task
   stays open, and `repeatFrom` stays. With no such date up to
   9999-12-31, the task is done instead. Done on any other task sets
   `doneAt` to now.
4. The dates are worked out with date arithmetic, never day by day, as
   in Reminders.

"Rent": every month from Sat 31 Oct 2026. "Pills": every day from Mon 16
Nov. "Gym": every Mon, Wed and Fri.

| Case | The new due day |
|---|---|
| "Rent", due Sat 31 Oct, done that day, and each time on its due day | Mon 30 Nov, Thu 31 Dec, Sun 31 Jan, Sun 28 Feb 2027, Wed 31 Mar 2027 |
| "Pills", due Mon 16 Nov, done on Thu 19 Nov | Fri 20 Nov. Monday to Thursday are skipped. |
| "Gym", due Wed 18 Nov, done early, on Tue 17 Nov | Fri 20 Nov |
| "Gym" saved with the date Sun 15 Nov | Due Mon 16 Nov |
| Every year from Tue 29 Feb 2028 | Wed 28 Feb 2029, ..., Sun 29 Feb 2032 |

## Reminders of a task

1. A task has a reminder when it is open and has a due day and a
   reminder time. Its moment is found as
   [Reminders' moment](../reminders/spec.md#occurrences): a time that
   does not exist moves later by the jump; a time that happens twice is
   the first. The moment decides, as there: a reminder is pending while
   its moment is later than the moment of the mark. So a task that
   counts from 03:10 on the day the clock jumps from 02:00 to 03:00,
   after a save, sync, a restore or **Undo**, reminds at 02:30, which is
   03:30.
2. The reminder follows Reminders' rules for a **one-time reminder**,
   with the moment as its one occurrence:
   [the mark](../reminders/spec.md#the-mark),
   [the rule](../reminders/spec.md#the-rule), the handler's three steps
   and its cases, and
   [how it uses `core/notify`](../reminders/spec.md#how-reminders-uses-corenotify),
   with the channel `tasks`. A missed reminder shows late, once.
3. A done or deleted task, or one with no reminder, has no alarm.
4. The **reminder number** of a task with a reminder is (due day × 8 +
   `repeat`) × 1440 + reminder time in minutes: (20773 × 8 + 1) × 1440 +
   540 = 239306940 for an every-day task due Mon 16 Nov at 09:00. A
   task with no reminder has none. A change of the due day, the repeat
   or the time changes it, so the entries of the phone-only file that
   were written for the old one count as missing.

| Change | What follows |
|---|---|
| A new due day, time or repeat, **Remind me** turned on, a task opened again, or an Undo | The mark is now. The snooze ends. Its notification goes. |
| A new title or list only | Nothing more. A notification on screen keeps the old title. |
| **Remind me** turned off | No alarm. The snooze, the entries and the notification go. |
| Done on a task without a repeat | Done. The snooze, the entries and the notification go. |
| Done on a repeating task | The next due day. The mark is now, the snooze ends, the notification goes. It reminds on the new day at the same time. |
| **Snooze 10 min**, a press that is current | As in [Reminders](../reminders/spec.md#the-rule). |
| A delete: a task, a list, or the done tasks | Their notifications, snoozes and entries go. **Undo** counts from now. |
| The copy of a task under a new ID at a start ([Backup contents](#backup-contents), point 5) | The copy takes the old task's mark and snooze. So a reminder that is still to show shows late, once, and a snooze that runs ends with its notification, both under the new ID. The old task's entries and notification go, and a reminder that was on screen does not show again. With no mark to take, the copy's mark is now. |

### The notification

As [Reminders' notification](../reminders/spec.md#the-notification):
the title, the words "Missed: 09:00" and "Snoozed. It was due at
09:00.", one per task with the task's `id` as its key, no end, and the
same rules for who sees the title. Differences:

1. On time, the text is "Due today", and the repeat after it: "Due
   today · Every day".
2. A tap opens Tasks, after the app lock, on the task's list with its
   form open. If the task is deleted or not stored, Today. While a dialog
   of a backup or a restore shows, this waits until that is closed.
3. **Done** (action `done`) carries as its value the task's reminder
   number when the notification was shown. **Snooze 10 min** (action
   `snooze`, value 10) is as in Reminders. Both follow
   [ADR 0034](../../adr/0034-notification-buttons.md): a button does
   what it did when it was shown.
4. A press is current when its time is `showing`. **Done** is current
   only when its value is also the task's reminder number now, so the
   task is open, has a reminder, and has the same due day, repeat and
   time.
5. The review at every start removes a notification when its task is
   deleted, not stored, done or has no reminder; when its time is not
   the task's `showing`; or when the value of its **Done** button, where
   it has one, is not the task's reminder number. With no mark for that
   number on this phone, a time that is the task's reminder moment counts
   as `showing`: the storage may have refused what was written as it
   showed. Except when the time is not `showing`, it also removes the
   task's `showing`. So a press that another app kept from that
   notification is not current.
6. The channel: id `tasks`, name "Task reminders", description "Shows a
   task's reminder at its time.", Urgent at the start, as Reminders.

## When things go wrong

### Every stored value has limits

Every column above, and every value of the phone-only file, has its
limits in its table, also the rules that join two columns. The form
never writes a value outside them. A restore refuses a record with any
value outside them and rolls back ([Backup contents](#backup-contents)).
Only a name or a title that an older version stored with a space at an
end, or as empty, is cleaned instead (point 7 there).
A count is not a limit of a value: a restore can bring more than 100
lists or 5,000 tasks.

### Stopped between two writes

Tasks writes to two places: the database, one transaction per action,
and the phone-only file. The database comes first and is the truth.
Then its notification goes, then `notify.sync()`. Two exceptions. An
action that brings a task back to a reminder, **Undo** or opening a done
task again, writes the entries first, for the reminder number the task
will have. If Tasks stops before the database write, the task does not
have that number, so the entries count for nothing, and old ones can
never count again. And the copy of records at a start writes its
copies' entries before its transaction ends. If Tasks stops before that
end, no copy is stored, so those entries count for nothing, and the old
tasks keep theirs. At every start, the
review and the `AlarmSource` repair the rest from the database: they
remove a notification that does not fit, drop the entries of a task
that is done, deleted or not stored, and give a task with no mark the
minute before the start.

| Action | Writes, in order | If Tasks stops after the database write |
|---|---|---|
| Save a task | The task; then mark now, no snooze, no `showing` | The task is saved. If its reminder number changed, the old entries count as missing, so the next start removes the old notification and its **Done** is not current. A change of the title or the list alone writes no entries. |
| A tick, or **Done** on the notification | The task, done or moved; then the entries go, or the mark is now | The next start sets no alarm for a done task, and the new one for a moved task. The review removes the notification. A second press is not current. |
| A delete: a task, a list with its tasks, the done tasks | One transaction marks them all deleted; then their entries go | They are deleted. The next start removes their notifications. **Undo** is gone with the snackbar. |
| **Undo**, or a done task opened again | The entries: mark now, no snooze, no `showing`, for the number the task will have; then the records | If it stops after the entries, the records are as they were and the entries count for nothing. After the database write, nothing is left to do. |
| A restore | One transaction; then for each task it took: mark now, no snooze, no `showing`, and its notification goes | A task the restore took with the same reminder number keeps the mark it had on this phone, so its reminder can show late, once. Any other task gets the minute before that start. |
| The copy of records under new IDs at a start ([Backup contents](#backup-contents), point 5) | One transaction copies them and marks the old ones deleted. Before it ends, each copy gets its old task's mark and snooze, with no `showing`. After it, the old tasks' entries go | If it stops before the transaction ends, the records are as they were, the old tasks keep their entries, and the next start copies again. After it, the copies are stored with their entries, and the old ones are deleted. The next start removes the old notifications and drops the old tasks' entries. |
| **Snooze 10 min** | One write of the phone-only file | Nothing is half done. |
| The alarm handler | As [Reminders' handler](../reminders/spec.md#the-rule) | As there: a reminder is never lost, and can show once more. |

### A write fails

| What fails | What follows |
|---|---|
| Saving the form | Nothing changes. The form stays open with what was typed, and says above its buttons: "Could not save the task. Try again." A snackbar would go away by itself. The form scrolls to the words, as it does to those of a count that is full, and they stay until the next Save. |
| Saving a list's name, in **New list** or **Rename** | Nothing changes. The dialog stays open with the name, and says under the field: "Could not save the list. Try again." |
| A tick, a delete, an Undo | Nothing changes. The row stays as it was. A snackbar: "Could not change your tasks. Try again." |
| The phone-only file, after the database | The database change stays. Entries written for an old reminder number, or for a task that is done, deleted or not stored, count as missing: the mark is the current minute, with no snooze and no `showing`. So an old snooze never fires for a new due day. At a start the mark is the minute before, because Android may have started Tasks for that very reminder. |
| A press on **Done** or **Snooze 10 min** | Nothing more changes: no snooze and no alarm. The notification stays with its buttons, so the press can come again ([notifications.md](../../architecture/notifications.md#buttons-on-a-notification), point 8). |
| The alarm handler | The notice of `core/notify` takes its place. The next reminder still comes. |
| Reading the database for a screen | `ShkErrorState`: "Could not open your tasks." |
| A restore | It rolls back, as in [Water](../water/spec.md#reading-data-version-1). |
| The copy of records under new IDs at a start | No record changes, and the old tasks keep their entries. The next start tries again. |

### A press twice or late

| Press | What follows |
|---|---|
| **Save** or **Delete** twice, in the form or in a list's name dialog | Each takes one press at a time and closes after it: one task or list is saved, or one task is deleted. |
| A tick twice, before the row shows the change | A tick carries the due day and the repeat its row showed. It counts only while the task is open with both. A repeating task moves one date; a done task is done once. |
| A cleared tick twice | The task is open once. |
| A tick on a task deleted in that moment | Nothing. The row goes. |
| **Done** on a notification twice, or on an old one | Not current: it only removes its own notification, never a newer one. |
| **Done** after the task's reminder was turned off, or its time changed | Not current: the task's reminder number is not the one it carries. |
| **Snooze 10 min** twice | As in Reminders: the snooze stays at its first end. |
| **Done** or **Snooze 10 min** on the old task's notification, handled after the copy of a task under a new ID ([Backup contents](#backup-contents), point 5) | Not current: the old task is deleted. It only removes its notification. The copy is not ticked or snoozed. |
| **Undo** after the records changed again | It acts only on the records of its own snackbar, and only on those whose `changeNumber` is still the one the action's write gave them. Every write gives a record a new one ([data.md](../../architecture/data.md#the-change-number)), also when `updatedAt` stays at its last value. A record changed since then, by an edit, a tick or a restore, stays as it is. |
| A dialog's **Delete** twice | One delete. The dialog closes at the first. |
| A tap on the notification of a deleted task | Today opens. |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| The phone moves to another time zone | Due days stay the same dates. Today is the date in the new zone, so a task can become overdue, or not yet. A 09:00 reminder comes at 09:00 there. One that showed can show again further west, as in [Reminders](../reminders/spec.md#examples). |
| Summer time starts or ends | As in Reminders: 02:30 becomes 03:30 on the day it does not exist; on the day it happens twice, the first. At 03:10 on the first day, 02:30 is still to come: the form takes it, and it rings at 03:30. |
| The clock is set forward past a reminder | It shows at once, late: "Missed: 09:00". |
| The clock is set back | The mark is never later than now, so a reminder can show again. `updatedAt` still moves forward. A new `doneAt` can be earlier than an older one, and the order of Done can be wrong. |
| Midnight, or a change of time, date or zone, while a screen is open | The screens take the new date: a task due today moves to Overdue. |
| **Done** on a repeating task while the clock is wrong | The next date counts from the phone's today at the press. A clock far ahead skips dates. Changing the due date puts it right. |
| The form open across a change | The checks use the clock at Save: "That time has passed." The date picker starts at today when it opens. |

## The recovery key

As in [Reminders](../reminders/spec.md#the-recovery-key) and
[ADR 0035](../../adr/0035-recovery-key-when-first-needed.md): only a
backup, a restore, the app lock or turning on sync needs it. Tasks is
set up on its own, or with **I already have one**, or with **Get the
keys from** an app that keeps the key
([ADR 0041](../../adr/0041-the-handover-between-apps.md)).

## Backup contents

Tasks follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).
Two types, named after their tables. The record fields travel in the
container. Deleted records are in the backup too, with their content.
Numbers are big-endian.

`task_list`, 2 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 2 | n, the name's length in bytes, unsigned, 1 to 240 |
| 2 | n | The name, in UTF-8 |

`task`, 40 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `listId`: the 16 bytes of the list's ID, as the [container writes an ID](../../architecture/backup-format.md#record), or 16 zero bytes for Inbox |
| 16 | 1 | `repeat`, `00` to `04` |
| 17 | 1 | `weekdays`, `00`, or `01` to `7f` for every week |
| 18 | 4 | `dueDay`, int32, -1 for none |
| 22 | 4 | `repeatFrom`, int32, -1 for none |
| 26 | 4 | `remindMinute`, int32, -1 for none |
| 30 | 8 | `doneAt`, int64, -1 for none |
| 38 | 2 | n, the title's length in bytes, unsigned, 1 to 800 |
| 40 | n | The title, in UTF-8 |

"Home", and "Call the bank" in Inbox, due 2026-11-16, no reminder, done
at 14:05 in Tbilisi:

```text
0004 486f6d65
00000000000000000000000000000000 00 00 00005125 ffffffff ffffffff 000001a1e3d130e0 000d 43616c6c207468652062616e6b
```

1. Writing is as in [Water](../water/spec.md#writing): every record
   once, no files. A deleted record whose own ID is not a version 4
   UUID is left out (point 5).
2. The restore takes the records in one transaction, through
   `RecordWriter.takeFromBackup`. It rolls back at: another type name; a
   length other than 2 + n or 40 + n; a name or title that is not UTF-8
   or breaks its limits, but for point 7; any value outside the limits of
   [the tables](#data), which include a repeat without a due day, days
   for a repeat other than every week, a `repeatFrom` missing or out of
   place, a due day that is not a date of its repeat, a reminder without
   a due day, and a `listId` that is neither zero nor a version 4 UUID;
   a record ID that is not a version 4 UUID, which `takeFromBackup` does
   not check; a record time outside its limits
   ([data.md](../../architecture/data.md#records-from-a-backup)); an ID
   that is there twice in one type; or a File entry.
3. After a restore, each task it took counts from that moment: its
   snooze ends and its notification goes. `notify.sync()` follows in the
   same step, as in [Water](../water/spec.md#after-a-restore).
4. A task with a 20-byte title takes 39 + 4 + 60 = 103 bytes in the
   body. 5,000 tasks take about 515 KB.
5. Tasks 1.0.0 did not check a record's own ID, so it could take a list
   or a task whose ID is not a version 4 UUID from a backup that Tasks
   did not make. No phone takes such a record now: a backup that holds
   one fails its check, and a task saved into such a list breaks the
   limits of its table. So at every start, Tasks gives each such list
   and task that is not deleted a copy with a new ID, and marks the old
   one deleted, in one transaction. A copy keeps the name, or the list,
   title, dates, repeat, reminder time and done time. Its ID and its
   `updatedAt` are new, but it keeps the old one's `createdAt`
   ([data.md](../../architecture/data.md#a-copy-under-a-new-id)), so
   where a screen sorts by age, it keeps its place. Only among records
   made in the same millisecond can the new ID move it. A copy takes
   its old task's mark and snooze, and the old task's entries and
   notification go
   ([Reminders of a task](#reminders-of-a-task), the table of changes).
   A record that breaks a limit of
   [the tables](#data) is not copied, so that no start fails on it. A
   backup and sync leave out a deleted record whose own ID is not a
   version 4 UUID. One that is not deleted stays in, so the check of a
   backup that holds it refuses it. A backup made before the copy holds
   it too, and stays refused. Each phone that holds such a record makes
   its own copy, with its own new ID: two phones that both hold it end
   with two copies once sync or a restore brings one phone's copy to
   the other. On a phone that never took such a record, the start finds
   none and writes nothing.
6. Tasks 1.0.0 stamped a record with the phone's clock. So a clock
   before 1970 or past the year 9999 gave a list or a task a
   `createdAt`, `updatedAt` or `deletedAt` that no record can hold. A
   backup that holds one fails its check, and other phones skip it in
   sync. So at every start, before the copy of point 5, Tasks makes a
   time before 1970 into 0, and a time past the year 9999 into the time
   of the repair
   ([data.md](../../architecture/data.md#the-repair-of-times-outside-the-limits)), deleted
   records too. The record gets a new change number, so sync sends it.
   Nothing else in it changes, so no reminder moves. If a repair is
   refused, for example because the phone's storage is full, the next
   start repairs the rest
   ([ADR 0049](../../adr/0049-repair-of-record-times-outside-the-limits.md)).
7. Tasks 1.1.1 and older could store a name or a title that starts with
   an invisible character in another form: with a space at its start, or
   empty. A backup that holds one failed its check, and other phones skip
   it in sync. So at every start, with the repair of point 6, Tasks
   cleans such a text as a typed one, and one that is left empty becomes
   "?". The record keeps its `updatedAt` and gets a new change number, so
   sync sends it. What was ticked or deleted since that start waits for
   the next one, so its **Undo** still works. A restore takes such a text
   from a backup, without the spaces at its ends, or as "?" if it is empty
   ([ADR 0061](../../adr/0061-texts-that-sqlite-stored-in-another-form.md)).

## Sync

Tasks syncs through the Sync app, as
[Water does](../water/spec.md#sync). Each part of Water's section holds
for Tasks, with "Tasks" for "Water", except what this section says. Sync
is off at first.

### What syncs

1. Every list and every task, deleted ones too, but for a deleted one
   whose own ID is not a version 4 UUID
   ([Backup contents](#backup-contents), point 5). A deleted list keeps
   its name and a deleted task its title: Tasks does not wipe
   ([Deletion markers](../../architecture/sync-protocol.md#deletion-markers),
   point 3).
2. A sealed record holds the list or the task as a backup holds it, in
   data version 1 ([Backup contents](#backup-contents)). A record that
   breaks a limit of a backup is skipped as "not valid". Its length
   gives away the length of the name or the title in bytes: the rest is
   fixed, and nothing pads it
   ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1).
3. Two versions of one record follow the protocol's
   [conflict rules](../../architecture/sync-protocol.md#conflict-rules):
   the later edit wins as a whole. A tick, **Done** on the notification
   and a cleared tick change the task, so they go to every phone. Done
   on two phones on different days keeps the later write.
4. A task names its list, and records may arrive in any order. A task
   whose list has not come yet, or is deleted, shows in Inbox
   ([Table `task`](#table-task), point 2), and goes back to its list
   when the list comes. Tasks never changes a task because its list is
   deleted
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 10). So a list deleted on one phone while a task is added to it
   on another leaves that task in Inbox on every phone. The tasks that
   **Delete list** deleted come as deleted tasks, each a record of its
   own.
5. Tasks stores no files. It never holds a record back: every change
   goes in the next batch.
6. Sync can bring more than 100 lists or 5,000 tasks, as a restore can
   ([The task form](#the-task-form), rule 4).
7. Today, Lists and the open list show what came at once: they read the
   database through flows. A form whose task came deleted closes
   ([The task form](#the-task-form), rule 7). A save of a form that was
   open while a new version came writes only what changed in the form,
   so the other parts stay as they came. A new due date keeps the
   repeat that came, counted from it. A reminder time or a repeat never
   brings back a due date that the new version removed
   ([The task form](#the-task-form), rule 8).

### Every phone reminds

The protocol decided it
([Decided by the owner](../../architecture/sync-protocol.md#decided-by-the-owner)):
every phone that has Tasks reminds. The mark, the snooze and `showing`
are entries of [this phone only](#on-this-phone-only), and never sync.
So **Snooze 10 min** on one phone does nothing on another, where the
reminder still shows. **Done** is different from Reminders': it changes
the task, so once another phone takes the task, done or moved to its
next date, its notification there goes too. To silence one phone, the
user turns off Tasks' notifications there.

Once a page of a fetch is written, the entries follow what it brought,
as [after a restore](#backup-contents). The owner decided that a task
from another phone counts from the moment this phone takes it:

| What came for a task | What follows on this phone |
|---|---|
| It is new here, comes back after a delete, or is open again after Done | It counts from now: its mark is the current minute, with no snooze. |
| A new due day, repeat, days or reminder time, also a repeating task that **Done** moved to its next date | As an edit here: the mark is now, the snooze ends, and its notification goes. |
| It is done, or deleted | As a tick or a delete here: its notification, snooze and entries go. |
| A new title or list only | Nothing more. A notification on screen keeps the old title. |
| The same as stored, or a version that loses | Nothing. |

A list has no entries, so nothing follows a list.

1. "Now" is the moment the step after the page starts. The check of
   point 4 and the entries are done in one turn of the one lock of the
   handler, the presses and the app's own writes, and then the
   notifications go. Then `notify.sync()` follows. After the last page
   of a fetch it follows again, also when nothing changed.
2. Of several versions of one task in one fetch, the entries follow the
   last one if any of them would be followed.
3. So a reminder time that passed before this phone took the task does
   not show on this phone.
4. The step follows only a task that is stored as the version that
   came, or a newer one, with the due day, repeat, days, reminder time,
   done and delete it came with. A page that rolled back left an older
   version. A write made on this phone in the meantime that moves the
   entries already moved them: a save with a new due day, repeat, days
   or time, a tick, **Done**, a cleared tick, a delete, **Undo** or a
   restore. So the step leaves that task alone, also when a later edit
   brings back what came. A new title or list made here moves none, so
   it does not stop the step.

### Settings

Settings gets the section **Sync** of `core/sync-client`, between
Backup and Security, as in
[Reminders](../reminders/spec.md#settings), with the app's name in its
words: "Install the Sync app to sync Tasks."

### Pokes

As in [Water](../water/spec.md#pokes): while sync is on, Tasks pokes the
Sync app after each write of its own that changed a list or a task: a
save of the form, a tick, a cleared tick, **Done** on the notification,
a delete of a task, of a list or of the done tasks, **New list**,
**Rename**, **Undo**, and a restore. Also when sync is turned on.
**Snooze 10 min** and the handler change only this phone's entries, so
they poke nothing.

### The courier provider

As [Water's](../water/spec.md#the-courier-provider), with the authority
`app.shkriuss.tasks.courier`.

### If something goes wrong

As in [Water](../water/spec.md#if-something-goes-wrong), and:

1. **Tasks stopped between a page and the step after it.** The page is
   written, but the step no longer knows what came. The entries count
   only for the reminder number they were written for
   ([On this phone only](#on-this-phone-only)), so most of it follows
   when Tasks next sets its alarms, at the latest at its next start. A
   task that came new, open again, or with a new due day, repeat or
   time gets the current minute of that moment as its mark, or at a
   start the minute before it, with no snooze. One that came done or
   deleted loses its entries. The review removes the notifications that
   no longer fit. Only a task that came with new days, or a new day its
   repeat counts from, with the same due day, repeat and time, keeps its
   whole entry until its next change: its mark, a snooze set on this
   phone, and its notification on screen.
2. **A page that fails** rolls back, and the entries stay as they were.
   The Sync app sends the page again.
3. **A restore while sync is on.** As in Water, and the entries follow
   the restore ([Backup contents](#backup-contents), point 3).

## TalkBack

As in Water and Reminders, and:

1. A task row is one item: "Pay rent, due today at 10:00, every month,
   Home, not done". In a list, without the list's name. A done task:
   "Water the plants, done on Monday 16 November". Its actions: "Mark
   as done" (or "Mark as not done") and "Edit".
2. A list row is one item: "Home, 4 open tasks".
3. Overdue, Today and Done are headings.
4. The day chips, the form's errors and the notification line are as in
   [Reminders](../reminders/spec.md#talkback). The snackbars are read,
   with **Undo**.
5. The notification buttons have only their visible text.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/design` | `ShkListItem` gets an optional tick box at its start (`checked`, `onCheckedChange`), a touch target of its own of at least 48dp, beside the row's tap. TalkBack still reads the row as one item: the state after its text and the tick as an action, in the app's words (`checkedDescription`, `checkActionLabel`). With none, every row stays as it is. A sample in Catalog, tests and screenshots. |

`core/notify` lacks nothing: a button carries a whole number, the
review sees each button's value, and an alarm in the past fires late.

## Out of scope for version 1

- Subtasks, checklists, a note on a task, priorities, tags, an order by
  hand, colours or icons for lists, archived lists, search, sharing.
- Every N days, an end date, a due time without a reminder, a reminder
  before the due day, several reminders, other snooze lengths.
- A history of the dates a repeating task was done.
- Reminders before the first unlock after a restart
  ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md),
  point 5).
- Widgets, tiles, shortcuts, Wear OS, Georgian, and "restore as it
  was".

## Decided by the owner

The app: lists, due dates, repeating tasks, and an optional reminder per
task. The owner asked this page to say, for every value and action,
what its limits are and what happens when Tasks stops between two
writes, when a write fails, when a press comes twice or late, and when
the clock or the time zone changes
([When things go wrong](#when-things-go-wrong)). And five answers:

1. Three destinations: Today, which opens first, Lists and Settings.
2. Done on a repeating task moves the same task to its next date after
   today. Dates that were missed are skipped.
3. A reminder is a time on the due day, and needs a due date.
4. Deleting a list deletes its tasks, after a question, with **Undo**.
   Inbox is fixed: it cannot be renamed or deleted.
5. The buttons **Done** and **Snooze 10 min**, as in Reminders.

For the screens, six more:

6. A save of the form that fails says so in the form, above its
   buttons, not in a snackbar, which would go away by itself
   ([A write fails](#a-write-fails)).
7. A row in a list says its due day, "Today" or its date, and not the
   list's name ([A list](#a-list), point 2). A date has its year only
   when it is not this year, as in Reminders.
8. Today leaves out a section with no task. "Nothing due today." shows
   only when both are empty ([Today](#today), points 3 and 6).
9. In the form's list dialog, a tap chooses a list. Its one button is
   **Cancel** ([The task form](#the-task-form), point 2).
10. The field of a list's name asks the keyboard not to learn what is
    typed, as the title does ([Lists](#lists), point 2).
11. The line on Today for a channel turned off names the channel, "Task
    reminders", not the app ([Today](#today), point 2).

For sync, two more:

12. A task that comes from another phone new, back after a delete, open
    again, or with a new due day, repeat, days or reminder time, counts
    from the moment this phone takes it, as after a restore. A time that
    passed before then does not show on this phone
    ([Every phone reminds](#every-phone-reminds)).
13. **Done** on the notification stays a tick: it changes the task, so
    it reaches every phone, and the notification goes there too. It is
    the exception to the protocol's row "Which settings stay on one
    device" ([Every phone reminds](#every-phone-reminds)).

For the records that Tasks 1.0.0 took, three more:

14. A list or a task that Tasks 1.0.0 took with an own ID that is not a
    version 4 UUID gets a copy with a new ID at a start, and the old one
    is marked deleted. Backups and sync leave the deleted old one out.
    No version after 1.0.0 takes it, from a backup or from sync, so in a
    backup it would only make the check fail. No list or task is lost,
    and no ID is changed or hard-deleted
    ([Backup contents](#backup-contents), point 5).
15. The copy takes over the old task's reminder state. A missed reminder
    shows late, once, and a running snooze ends with its notification,
    under the new ID. A notification already on screen still goes
    ([Reminders of a task](#reminders-of-a-task), the table of changes).
    A **Done** or **Snooze 10 min** on it that Tasks handles after the
    copy only removes it ([A press twice or late](#a-press-twice-or-late)).
16. The copy keeps the old one's `createdAt`, so it keeps its place
    where a screen sorts by age. Its ID and its `updatedAt` are new
    ([Backup contents](#backup-contents), point 5).

For the app lock, one more:

17. The row **App lock** of Settings says "Needs repair" while
    Tasks cannot read whether the app lock is on and the phone has a
    screen lock, as the app lock screen of `core/security` does
    ([Settings screen](../water/spec.md#settings-screen) of Water).

For closing the form, one more:

18. Back, a swipe down or a tap outside a form with a change, or one
    whose save was refused, asks "Discard your changes?" first, as in
    Meals. **Cancel** never asks
    ([The task form](#the-task-form), rule 9).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. Inbox is not a record, so two phones never make two of it.
2. Limits: a title 1 to 200 code points, a list name 1 to 60, at most
   100 lists and 5,000 tasks made in the form; a restore can bring more.
3. A missed reminder shows late, once, as in Reminders.
4. Lists are sorted by name. Two lists may have the same name.
5. The form is a bottom sheet at every width.
6. A new task from Today is due today, in Inbox; from a list, in that
   list with no due day. A reminder starts at 09:00, or at the next full
   hour today.
7. Done tasks stay under Done until deleted. Clearing a tick opens a
   task again.
8. A tick carries the due day and the repeat it is for; **Done** carries
   the reminder number. The phone-only entries carry it too.
9. The channel starts at Urgent, as in Reminders.
10. The optional tick box of `ShkListItem`.
11. The words of every screen, dialog and notification.
12. A fixed binary content. The type names are the table names.
13. A task that sync brings back after a delete, or open again, counts
    from then, as after **Undo**.
14. Of several versions of one task in one fetch, the entries follow the
    last one if any of them would be followed.
15. The step after a page follows only a task stored as the version that
    came, or a newer one, whose due day, repeat, days, reminder time,
    done and delete are still as they came. Tasks keeps what came in
    memory until that step, so a stop before it loses that, as
    [If something goes wrong](#if-something-goes-wrong), point 1, says.
16. **Snooze 10 min** and the handler poke nothing. **Done** on the
    notification pokes: it changes the task.
17. A reminder time, or a repeat chosen in the form, saved on a task
    whose due date sync removed while the form was open is not written.
    The form asks for a due date instead
    ([The task form](#the-task-form), rule 8).

## Open

1. **Sync.** Decided: every phone that has Tasks reminds, and marks,
   snoozes and `showing` stay on one phone
   ([Every phone reminds](#every-phone-reminds)).
2. **Titles of deleted tasks and names of deleted lists** stay in the
   database and backups as deletion markers until a purge exists
   ([data.md](../../architecture/data.md#rules-for-daos), rule 4).
3. **"Local only" for a watch**, as
   [Water's open item 9](../water/spec.md#open).
4. **How TalkBack reads "Snooze 10 min"** on the button.
5. **Many missed reminders at once.** Android shows at most 50
   notifications of one app at a time. It drops the next one and does
   not tell the app, as
   [Reminders' open item 5](../reminders/spec.md#open) says. Tasks
   counts it as shown and moves its mark, so it does not show later. The
   task stays on Today, under Today or Overdue, until it is ticked.
6. **A list and a task with one ID.** Kept as a known limit by the
   owner: a backup or record made with the user's own keys could bring
   one in, and one of the two would not sync
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
