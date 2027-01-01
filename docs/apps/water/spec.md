# Water: specification

What Water does, screen by screen, what it stores, how it reminds, and
what goes into its backup. The app is built from this page.

- Status: built. Water 1.1.1 is released. The data and the logic, the
  view models and the backup content are in `android/feature/water`, the
  screens in its package `ui`, and the app module is `android/app/water`.
  What Water needed in shared modules is under
  [Changes to shared modules](#changes-to-shared-modules). The user guide
  is [water.md](../../user/water.md).
- The owner's decisions on this page are under
  [Decided by the owner](#decided-by-the-owner). Everything else this
  page chose is listed under [Assumptions](#assumptions), which the owner
  accepted.
- If this page is wrong, or silent on something that is not small, the
  fix is a change to this page first, agreed with the owner, as the build
  prompt of [PROMPTS.md](../../development/PROMPTS.md#2-build) says.
- Package name: `app.shkriuss.water`. App name in keys and backups:
  `water`.
- Three decision records come from this page. The owner accepted all
  three:
  - [0034](../../adr/0034-notification-buttons.md): buttons on
    notifications, for every app.
  - [0035](../../adr/0035-recovery-key-when-first-needed.md): the
    recovery key comes when it is first needed, for every app.
  - [0036](../../adr/0036-app-settings-as-records.md): an app's settings
    are records. It decides point 4 of
    [0004](../../adr/0004-room-on-system-sqlite-no-sqlcipher.md) again.

The page ends with what the owner [decided](#decided-by-the-owner), every
[assumption](#assumptions) and everything still [open](#open).

## What Water is for

Water helps you drink enough during the day: you log each drink with one
tap and see how close you are to your daily goal. It can remind you at a
steady rhythm during the hours you choose, and it keeps everything on
your phone, with no account and no network. If you turn on sync, the
Sync app carries your records, encrypted, to your other phones.

## At a glance

| Part | Choice |
|---|---|
| Screens | Today, History (with one day open), Settings |
| Stored | Drinks, the daily goal, and the settings, in a Room database. The first change in Settings makes a settings record. A restore or sync can bring another, and the newest counts ([The settings in use](#the-settings-in-use)). |
| Units | Millilitres or US fluid ounces. Stored as whole millilitres. |
| Reminders | Every 30 minutes to 3 hours, between "From" and "Until", counted from your last drink. None once the goal is met. One alarm at a time. |
| Notification buttons | **Drank** (the first quick amount) and **Later** (15 minutes) |
| Missed reminders | Skipped. Never shown more than a minute late. |
| First start | Straight to Today. No setup. |
| Recovery key | Only when first needed: a backup, a restore, the app lock, turning on sync |
| Backup | Data version 1. Three record types. No files. |
| Sync | Off at first. Every record, through the Sync app, with the recovery key ([Sync](#sync)) |
| Permissions | Three from `core/notify`, two from `core/security`. Nothing else. |
| Network | None. Water declares no network permission. The Sync app carries what syncs. |

## Words used on this page

- **Drink.** One amount of water you logged, with its day and time. In
  the code it is an `intake` record.
- **Quick amount.** One of the three amounts on the buttons of Today.
- **Goal.** How much you want to drink in one day.
- **Reminder hours.** From the time "From" to the time "Until", each
  day. Outside them are the quiet hours: no reminder comes then.
- **Interval.** How long Water waits between reminders.
- **Day.** One calendar day of the phone's clock, from midnight to
  midnight.
- **Snooze.** What **Later** sets: one reminder 15 minutes from now.
- **The count.** The moment from which Water counts the interval
  ([When the next reminder comes](#when-the-next-reminder-comes)).

## Screens

### Navigation

1. Water has one activity, `WaterActivity`. Every screen of Water is
   inside `AppLockGate`, inside `ShkTheme`
   ([security-screens.md](../../architecture/security-screens.md#what-an-app-does-for-the-app-lock)).
2. Three destinations, in `ShkNavigationScaffold`:
   - **Today**, the start screen,
   - **History**,
   - **Settings**.
3. Under 600dp they are in a navigation bar along the bottom. From 600dp
   they are in a navigation rail along the start edge
   ([ADR 0024](../../adr/0024-own-adaptive-layouts.md)).
4. Each destination keeps its scroll position and its open day when you
   switch between them.
5. Back from History or Settings goes to Today. Back from Today leaves
   the app.
6. The screens of the recovery key and the app lock are activities of
   `core/security`. Settings opens them
   ([Settings](#settings-screen)).
7. Water does not use Navigation 3. The chosen destination is saved
   state of the screen, the open day is in History's ViewModel, and Back
   works through Activity Compose's `BackHandler`. The owner decided this
   ([ADR 0003](../../adr/0003-kotlin-compose-material-3-navigation-3.md),
   point 2).

Window widths, as in [ADR 0024](../../adr/0024-own-adaptive-layouts.md):
compact under 600dp (phones), medium from 600dp (small tablets, a phone
on its side), expanded from 840dp (the Pixel Tablet).

### Today

What you see first, every time.

From top to bottom, in one column:

1. **Top bar**: "Today".
2. **Summary**:
   - the total of today, large: "1,250 ml",
   - under it: "of 2,000 ml · 62%",
   - a progress bar, full at 100% and more,
   - when the total reaches the goal: a check icon and the words "Goal
     reached". The words are always there with the icon. Colour is never
     the only sign.
3. **Quick add**: three buttons with the quick amounts, "+150 ml",
   "+250 ml", "+500 ml", and a fourth, "Other amount".
   - A tap on a quick amount logs a drink of that amount, now.
   - "Other amount" opens [Add a drink](#add-a-drink-and-edit-a-drink).
4. **Reminder line**, only while reminders are on. See the table below.
5. **Drinks today**: a section header, then one row per drink, newest
   first. Each row shows the time and the amount: "14:05 · 250 ml". A
   tap opens [Edit a drink](#add-a-drink-and-edit-a-drink).
   - With no drinks: "No drinks yet today."

After each new drink a snackbar says "Added 250 ml", with **Undo**. Undo
marks that drink as deleted. If a sheet opens while a snackbar shows, the
snackbar moves into the sheet, under the buttons, and goes back to the
screen with the sheet.

A quick amount, a delete or an **Undo** that the database refuses, as on
a full disk, changes nothing: the snackbar says "Could not change your
drinks. Try again.", with no **Undo**.

The reminder line:

| State | The line says | Button |
|---|---|---|
| A reminder is due later today | "Next reminder at 14:30" | None |
| The goal is met | "Goal reached. No more reminders today." | None |
| No reminder fits in the rest of today | "No more reminders today." | None |
| Notifications not asked yet (`NotAsked`) | "Reminders are on, but Water may not show notifications yet." | **Allow**, which starts [the question](#asking-for-notifications) |
| Notifications not allowed (`Denied`) | "Notifications are off for Water. Reminders are silent." | **Open settings**: Android's notification page for Water |
| The channel is off (`ChannelOff`) | "Drink reminders are turned off in Android's settings. Reminders are silent." | **Open settings**: Android's page for the channel |

- The states are the ones of
  [notifications.md](../../architecture/notifications.md#the-permission-and-the-states).
  The screen asks for the state each time it comes to the front.
- The three lines about notifications come before the three about the
  next reminder: while reminders are silent, "Next reminder at 14:30"
  would hide it.
- When no reminder fits between "From" and "Until" on any day, the line
  says "No more reminders today." (owner's decision).
  Settings says why ([Settings](#settings-screen)).
- `NotAsked` can happen after a restore: the reminders come back on from
  the backup, and Android has not asked yet on this phone.

At midnight, while the screen is open, Today moves to the new day by
itself. After a change of the phone's clock or time zone it moves within
one minute, and at once when Water comes to the front. Today, History, an
open Day, Settings and the reminder line take today's date from one
place (`WaterToday`), so they never disagree about which day is today.

Layout by width:

| Width | Layout |
|---|---|
| Compact | One column that scrolls. The four buttons are two rows of two. At a large font they take one row each. |
| Medium | The same column, with tablet margins. The four buttons are one row, and wrap to more rows when they do not fit. |
| Expanded | Two panes side by side. The start pane holds the summary, the buttons and the reminder line. The end pane holds "Drinks today". Each pane scrolls on its own. |

### Add a drink and edit a drink

One bottom sheet (`ShkBottomSheet`) for both.

**Add a drink** opens from "Other amount" on Today and from "Add a
drink" on a [Day](#day).

1. Title: "Add a drink".
2. **Amount**: a number field, with the unit after it ("ml" or "fl oz").
   Whole numbers only. Empty at the start.
3. **Time**: a row that shows the time, for example "14:05". A tap opens
   `ShkTimePicker`.
   - Today: the time starts at now.
   - Another day: the time starts at 12:00.
4. Buttons: **Save** and **Cancel**.

**Edit a drink** opens from a drink's row.

1. Title: "Edit drink".
2. The same two fields, filled in with the drink.
3. Buttons: **Save**, **Cancel**, and **Delete**.
4. Delete closes the sheet. A snackbar says "Drink deleted", with
   **Undo**. Undo brings the drink back.

Rules:

1. The amount must be from 1 to 3,000 ml (1 to 101 fl oz). Otherwise the
   field says "Enter an amount from 1 to 3,000 ml." under it, in the
   unit shown, and Save does nothing.
2. On today, the time cannot be later than now. The time row then says
   "That time has not come yet." and Save does nothing.
3. The day of a drink cannot be changed. To move a drink to another day,
   add it on that day first, then delete it. Deleting first can take
   that day out of History, which starts at the first day with a drink.
4. Save with no change closes the sheet and writes nothing.
5. A Save that the database refuses, as on a full disk, changes nothing.
   The sheet opens again with what was typed, and says above its
   buttons: "Could not save the drink. Try again." The sheet scrolls to
   the words, and they stay until the next Save. If another sheet or
   another day opens before you see it, that one stays, and the snackbar
   says "Could not change your drinks. Try again."
6. **Undo** of a new drink also closes the sheet that is open on that
   drink. What was typed there is gone with the drink.

On every width the sheet is a bottom sheet. From 600dp it is no wider
than the design system's sheet allows.

### History

One row per day, newest first: every day from the day of your first
drink to today. Days with no drink are rows too, with "0 ml".

Each row shows:

- the day: "Today", "Yesterday", or the weekday and date in the phone's
  format, such as "Thu, 12 Nov",
- under it, the total and that day's goal: "1,800 of 2,000 ml",
- at the end, when the goal was met: a check icon and "Goal reached".

A tap opens that [Day](#day).

With no drink ever: "No history yet. The drinks you log show here."

Layout by width:

| Width | Layout |
|---|---|
| Compact and medium | One pane. A tap opens the day in place of the list, with Back in its top bar. Back returns to the list, at the same place. |
| Expanded | `ShkListDetailScaffold`: the list, 360dp wide, and the open day beside it. With no day open, the second pane says "Choose a day." |

### Day

One day from History, today included.

1. Top bar: the full date, for example "Thursday, 12 November 2026", or
   "Today".
2. The same summary as Today, with the goal of that day.
3. A button **Add a drink**, which opens
   [Add a drink](#add-a-drink-and-edit-a-drink) for that day.
4. The drinks of that day, newest first, as on Today. A tap edits a
   drink. With no drinks: "No drinks on this day."
5. The same snackbars as Today after a new drink, a delete, or a change
   that the database refuses. When you open another day, the snackbar
   goes. A refusal stays: you may have left the day before it came.

The goal shown is the goal that day had
([The goal of a day](#the-goal-of-a-day)). A change of the goal never
changes how a past day looks.

An open Day keeps showing the day that was opened. After midnight it is
no longer today: its title is the full date, and the header of its list
is "Drinks", not "Drinks today".

### When the database cannot be read

1. Today, History and an open [Day](#day) show `ShkErrorState`, "Could
   not open your drinks.", in place of what they hold. The top bar
   stays. A sheet that is open stays, with what you typed, and so does a
   snackbar with its **Undo**. A **Save** or an **Undo** that fails
   meanwhile says so, as on a full disk
   ([Today](#today), [Add a drink](#add-a-drink-and-edit-a-drink)).
2. [Settings](#settings-screen) shows the same in place of Drinking and
   Reminders. Backup, Security and About stay. Sync stays too, if Water
   could read its `sync_` tables once since it started. Otherwise Sync is
   missing until Water comes to the front again and can read them
   ([The line](#the-line)).
3. Water reads again every two seconds. Once a read works, each screen
   shows what it holds, with no tap, and follows each change again.
4. If Room fails at the moment it starts to watch the tables for
   changes, each screen keeps the message until Water starts again. It
   would show old data as current otherwise.

### A damaged file

`water.db` is damaged when SQLite says so: the phone's storage changed
or lost bytes of it. Water then never deletes it, and reads and writes
no more of it.

1. The full screen shows `ShkErrorState` in place of every screen,
   sheet and dialog of Water, as soon as a read or a write finds the
   damage, and at each start until you chose. It is behind the app lock,
   as every screen is.
   - Title: "The file with your drinks is damaged".
   - Text: "Water cannot open it. It is still on this phone. Nothing was
     deleted." Then: "Until you choose, you cannot use Water, and
     reminders may not come."
   - Two buttons: **Try again**, and under it **Start empty**.
2. **Try again** checks the whole file once more, and changes nothing in
   it. "Checking the file" shows meanwhile. If the file is fine now, as
   after a fault that passed, Water starts again and opens as usual. If
   not, the question comes back.
3. **Start empty** asks "Start empty?": "Water starts with no drinks and
   with its first settings. Then restore your latest backup, or turn on
   sync, in Settings." Then: "The damaged file stays on this phone until
   you delete it in Settings." Buttons: **Cancel** and **Start empty**.
   Water then starts again. Before it opens a database, it puts the
   damaged file aside, with the files SQLite keeps beside it.
4. The keys and the app lock stay as they are. Sync is off, since its
   state was in the damaged file ([On and off](#on-and-off)).
5. [Settings](#settings-screen) starts with the section **Damaged
   file** while one was put aside. The row "Delete the damaged file",
   with "Put aside on 22 December 2026, 2.4 MB" under it, asks "Delete
   the damaged file?": "It holds the drinks you had until 22 December
   2026, and Water cannot open it. Delete it once you have your drinks
   back. You cannot undo this." Buttons: **Cancel** and **Delete**.
   Each file that was put aside has a row of its own, the newest first.
   Water never deletes one by itself.
6. Water starts again by ending its process and opening its screen. With
   the app lock on, you unlock it once more. What was typed and not
   saved is lost.
7. `water.db` also counts as damaged if it is empty or gone while its
   write-ahead file, where SQLite writes each change first, still holds
   something. All of the above is the same, with these words:
   - The question: "The file with your drinks is empty or gone". "Only a
     file with your latest changes is still on this phone, and Water
     cannot open it alone. Water deleted nothing." Then: "Until you
     choose, you cannot use Water, and reminders may not come."
   - "Start empty?" ends with "The file with your latest changes stays
     on this phone until you delete it in Settings."
   - "Delete the damaged file?": "It holds the latest changes to your
     drinks until 22 December 2026, and Water cannot open it alone.
     Delete it once you have your drinks back. You cannot undo this."

8. If nothing is left of an empty or missing `water.db`, it counts as
   damaged too, as long as Water had one: an empty file in Water's own
   storage notes that. All of the above is the same, but for this:
   - The question: "The file with your drinks is empty or gone".
     "Nothing of it is left on this phone. Water did not delete it."
     Then: "Until you choose, you cannot use Water, and reminders may
     not come."
   - "Start empty?" says only "Water starts with no drinks and with its
     first settings. Then restore your latest backup, or turn on sync,
     in Settings."
   - Nothing goes aside, so Settings has no section **Damaged file**
     for it.

How it works is in
[data.md](../../architecture/data.md#a-damaged-file), and why in
[ADR 0051](../../adr/0051-a-damaged-database-is-kept.md).

### Settings screen

One column of list items under section headers. Each item shows its
current value under its name. A tap opens a dialog, unless it is said
otherwise below.

**Drinking**

| Item | Shows | Opens |
|---|---|---|
| Daily goal | "2,000 ml" | A dialog with a number field. Under it: "The new goal counts from today. Past days keep theirs." |
| Unit | "Millilitres (ml)" | A dialog with two choices: "Millilitres (ml)" and "US fluid ounces (fl oz)" |
| Quick amounts | "150 ml, 250 ml, 500 ml" | A dialog with three number fields: "First", "Second", "Third". Under them: "The first amount is also the one that a reminder's Drank button adds." |

- The daily goal is from 500 to 10,000 ml (17 to 338 fl oz). Otherwise
  the field says "Enter a goal from 500 to 10,000 ml." under it, in the
  unit in use: "Enter a goal from 17 to 338 fl oz." The dialog keeps the
  old goal. The owner decided the words.
- Setting the goal to the value today already has writes nothing
  ([Changing the goal](#the-goal-of-a-day)).
- A field of these dialogs that you do not change keeps its stored
  millilitres, as the drink sheet does. In fluid ounces the field shows
  a rounded number: the goal 2,000 ml shows as 68 fl oz. Saving the
  dialog with "68" still in the field keeps 2,000 ml, and does not store
  2,011 ml. The same holds for each quick amount by itself.
- Each quick amount is from 1 to 3,000 ml (1 to 101 fl oz). Otherwise
  the field that is wrong says "Enter an amount from 1 to 3,000 ml."
  under it, the same words as the drink sheet, in the unit in use: "Enter
  an amount from 1 to 101 fl oz." The dialog keeps the old amounts. The
  owner decided the words.

**Reminders**

| Item | Shows | Opens |
|---|---|---|
| Remind me to drink | A switch | Nothing. The switch turns reminders on and off. Turning it on may start [the question](#asking-for-notifications). |
| Every | "1 hour" | A dialog with six choices: 30 minutes, 45 minutes, 1 hour, 1 hour 30 minutes, 2 hours, 3 hours |
| From | "08:00" | `ShkTimePicker` |
| Until | "22:00" | `ShkTimePicker` |

- Under these items, while reminders are on: the same line and button as
  the [reminder line of Today](#today), for the four states of the
  notification permission. When notifications are allowed (`Ready`), it
  is the line about the next reminder, such as "Next reminder at 14:30",
  so a change of "Every", "From" or "Until" shows at once what it does
  (owner's decision).
- "Every", "From" and "Until" can be changed while reminders are off.
- "Until" must be at least 30 minutes after "From". A change of "Until",
  or a change of "From", that would leave less than 30 minutes between
  them is refused: the picker's dialog says "Until must be at least 30
  minutes after From." and keeps the old time. The owner accepted the
  rule for "From".
- When no reminder fits between "From" and "Until" (the interval is
  longer than the hours), a line says: "No reminder fits between From and
  Until. Choose a shorter interval or longer hours." It does not block
  the change.

**Backup**

| Item | Opens |
|---|---|
| A note, only while the app has no recovery key | Nothing. It is text, not a button ([The recovery key when first needed](#the-recovery-key-when-first-needed)). |
| Make a backup | The first-need dialog if there is no recovery key, otherwise Android's "create document" screen ([Backup and restore screens](#backup-and-restore-screens)) |
| Restore a backup | The first-need dialog if there is no recovery key, otherwise Android's "open document" screen |

**Sync**

| Item | Shows | Opens |
|---|---|---|
| Sync with your server | A switch | Nothing. Turning it on without a recovery key opens the first-need dialog first ([Sync](#sync)). |
| A line, only while sync is on | Where sync stands, such as "Synced today at 14:05." ([The line](#the-line)) | Nothing. It is text, not a button. |
| Open Sync | | The Sync app, only while it is installed and passes the check of the suite. Hidden otherwise. |

**Security**

| Item | Shows | Opens |
|---|---|---|
| Recovery key | "Not set up", "Setup not finished", "Set up" or "Could not be read now" | The security screen of `core/security` (`SecurityScreens.securityIntent`), always |
| App lock | "Off", "On" or "Needs repair" | The first-need dialog if there is no recovery key, otherwise the app lock screen (`SecurityScreens.appLockIntent`) |

- While Water cannot read how the recovery key stands, as on a phone
  whose storage fails, "Recovery key" keeps what it showed, or says
  "Could not be read now" if it showed nothing yet. The security screen
  says what to do. Everything else in Settings shows. Owner's decision.
- "App lock" says "On" only while the app lock is on. After a reset,
  when the phone's screen lock was removed, it says "Off", as the notice
  of `core/security` does ("so the app lock is off"). Owner's decision.
- "App lock" says "Needs repair" while Water cannot read whether the
  app lock is on and the phone has a screen lock, as the app lock screen
  of `core/security` does. The app lock then works as if it were on.
  Without a screen lock it says "Off": the app lock cannot be on then.
  Owner's decision.

**About**

| Item | Shows | Opens |
|---|---|---|
| Version | "1.0.0" | Nothing |
| Licences | | The [Licences](#licences) screen |

Layout: one column on every width, in the screen margins of the design
system. Dialogs are `ShkDialog`s.

The dialogs (owner's decisions):

1. Each dialog's title is the name of its item, such as "Daily goal".
2. Its buttons are **Save** and **Cancel**, as in the drink sheet.
3. In "Unit" and "Every", the choice takes effect on **Save**.
4. In "Daily goal" and "Quick amounts", **Save** checks what was typed
   first. A value outside its limits is named under its field, and the
   dialog stays open. **Cancel** keeps the old value.
5. "From" and "Until" are `ShkTimePicker`s. When a time is refused, the
   picker stays open with the time typed and says why, and the setting
   keeps its old time. The time can be changed, or the picker cancelled.
6. A number field shows its unit after the number, "ml" or "fl oz", as
   the drink sheet does.

A change that the database refuses, as on a full disk, keeps the old
value, and a snackbar says "Could not save the setting. Try again." The
switch "Remind me to drink" then stays as it was, and starts no
[question](#asking-for-notifications).

Two more rules of the owner:

- Nothing of the sections Backup and Security shows until Water has
  looked at the keys once, so no row says "Not set up" for a moment in
  an app that has its recovery key.
- About: Version shows the version name of the installed app, such as
  `1.0.0`.

### Asking for notifications

When you turn on "Remind me to drink", or tap **Allow** on the reminder
line, and Android has not asked yet (`NotAsked`):

1. A dialog, "Allow notifications", explains: "Water reminds you with a
   notification. Android asks next whether Water may show
   notifications." Buttons: **Continue** and **Not now**. The owner chose
   the title.
2. **Continue** starts Android's own question for
   `Notify.PERMISSION`. When the answer is in, Water calls
   `notify.permissionAnswered()`.
3. **Not now** closes the dialog. The switch stays on, and the line says
   that notifications are not allowed yet.

After one "no", Water never asks again. The line offers **Open
settings** instead, as
[notifications.md](../../architecture/notifications.md#the-permission-and-the-states)
says.

### Backup and restore screens

Built with `core/backup`: its `BackupRunner` gives each step, its
`BackupViewModel` says which one shows, and its `BackupFlow` draws it.
Each step is one dialog. Water gives its name and the words "42 drinks";
every other word is the same in each app. `WaterScreens` draws the
dialogs once, after the destinations, so they do not depend on the
destination that shows.

A backup or a restore belongs to Water, not to one screen. It goes on when
Android ends the screen, as when you tap a reminder meanwhile, and the
next screen shows the same dialog. While a dialog shows, no other backup
or restore begins. A dialog that says how it ended stays until **OK**,
also over a stop of Water: the next start shows it, over the screen that
opens, and with the app lock on only after you unlocked Water
([backup-format.md](../../architecture/backup-format.md#work-that-goes-on)).

Make a backup:

1. With no recovery key: the
   [first-need dialog](#the-recovery-key-when-first-needed).
2. Android's "create document" screen opens, with the suggested name,
   for example `water-2026-11-13.shkbackup`
   ([backup-format.md](../../architecture/backup-format.md#the-system-file-picker)).
3. While it writes: a dialog with a progress circle, "Writing the
   backup". It has no button, and a tap outside it or Back does nothing.
4. **Water reads the file again and checks it to its last byte**,
   everything a restore checks: "Checking the backup". The owner decided
   this: after every backup, by itself
   ([Decided by the owner](#decided-by-the-owner)).
5. At the end, one dialog, with **OK**:

   | What happened | Title | Text |
   |---|---|---|
   | Written, and the file passed the check | Backup written | "The backup is written and checked. It holds 42 drinks." |
   | Written, but the file does not pass the check | This backup cannot be used | "Water wrote the file, but could not read it back as a whole backup. Make the backup again, in another place." Water does not delete the file. |
   | Written, but the file could not be read again, the keys could not be used for the check, as when the phone was locked meanwhile, or what was read is not the backup just written (when it was made and its counts differ), such as an older copy a storage app hands back | Backup written, not checked | "The backup is written. Water could not read the file again to check it. To check it, choose Restore a backup, pick the file, and cancel at the question." |
   | Writing failed | The backup could not be written | "Writing the file failed, for example because the storage is full. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with Restore a backup first." |
   | Water was stopped before the backup had ended, or before you closed the dialog of one that failed. The next start says so. | The backup was not finished | "Water may have been closed before the backup was done. Make it again. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with Restore a backup first." |
   | "Not ready", or the keys cannot be used now | No backup was made | "Water cannot use its keys now. Open Recovery key in Settings, then try again. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with Restore a backup first." |

Restore a backup:

1. With no recovery key: the first-need dialog, in its form for a
   restore.
2. Android's "open document" screen opens.
3. Water checks the whole file first: "Checking the backup".
4. A dialog asks: "Restore this backup?" It shows when the backup was
   made, in the phone's format, and how many drinks it holds: "Made on 13
   November 2026, 14:05. It holds 42 drinks." It says: "A restore cannot
   undo a deletion or an edit you made after the backup." Buttons:
   **Restore** and **Cancel**. Cancel changes nothing.
5. While it restores: "Restoring the backup", with the progress circle.
6. At the end, with **OK**: "Backup restored", "For every record, the
   newest edit stays." Or one of these:

   | What happened | Title | Text. Each also says "Nothing in Water has changed." |
   |---|---|---|
   | The file is no backup | Not a backup | "The file is something else, for example a photo. Pick the backup file." |
   | A newer version made it | Made by a newer version of Water | "The backup comes from a newer version of Water than the one on this phone. Update Water, then restore." |
   | A backup of another app | Backup of another app | "This is a backup of the app “notes”. Open the app the backup is from." |
   | Made with other recovery words | Needs another recovery key | "The backup was made with other recovery words than Water has. The short name of the key it needs is b19d376f. Restore it in an app that is set up with those words." |
   | Water has no keys, or cannot use them now | No keys | "Water is not set up with a recovery key yet, or the phone was locked. Set up the recovery key, unlock the phone, and try again." |
   | The file is cut short or was changed | Damaged or changed | "The file is cut short or was changed. Use another copy of the backup." |
   | Reading the file failed | The file could not be read | "Try again." |
   | The backup could not be put aside on the phone, or the database refused the records, as on a full disk | Not enough room on the phone | "A restore needs free room for about the size of the backup." |
   | Water's own code refuses a record | Water cannot read this backup | "It holds something this version of Water cannot read." |

   The first six are the answers of
   [backup-format.md](../../architecture/backup-format.md#the-answers), in
   the words of [backup.md](../../user/backup.md). The last three are its
   three failures.

7. If Water was stopped before the restore had ended, or before you
   closed the dialog of one that failed, the next start says "The restore
   was not finished", "Water may have been closed before the restore was
   done. Restore the same backup again. For every record, the newest edit
   stays." A stop before **Restore** says nothing: nothing has changed.

"How many drinks" is the number of `intake` records in the file that are
not deleted. Goals and settings are not drinks. `core/backup` counts the
records of each type name, without looking into them
([backup-format.md](../../architecture/backup-format.md#checking-a-backup)).

There is no item to check a file on its own. To check an older file,
start **Restore a backup**: it checks first, and **Cancel** at the
question changes nothing.

While the app lock is on and locks when Water leaves the screen, the
file picker locks Water. The result of the picker waits for the system
prompt, or, if it arrives first, the work goes on and its dialog shows
after the prompt
([security-screens.md](../../architecture/security-screens.md#pickers-and-the-share-sheet)).

### Licences

A list of every third-party part that ships in Water, by name. A tap
shows its notice in full. Built from
[third-party.md](../../development/third-party.md).

1. Settings opens it in its own place, with Back in its top bar. Back
   goes to Settings.
2. One row per part, with its name and the name of its licence under it,
   sorted by name. One part is one project, not one file of it: the
   AndroidX libraries are one row.
3. A tap opens the part's notice: whose it is and where it comes from,
   and then the full text of its licence, byte for byte as its source has
   it.
4. Under 840dp the notice opens in place of the list, with Back. From
   840dp it opens beside the list, as a [Day](#day) of History does.
   With none open, the second pane says "Choose a part."
5. "Ships" means: it is in the release APK. Today these are seven parts.
   A library that the build removes, because nothing in Water uses it,
   is not listed. third-party.md names those too.
6. The names, the notices and the licence texts are not translated.

### Every screen

1. Light theme and the true-black dark theme. No dynamic colour.
2. Orientation is never locked. Turning the phone keeps what you typed.
3. At font scale 2.0, text wraps and nothing is cut or covered. Buttons
   wrap to more rows. No row has a fixed height.
4. Every touch target is at least 48dp.
5. Every text is a string resource. Amounts and counts use plurals.
6. Screenshot tests for every screen and dialog, in the four standard
   configurations: phone light at font scale 1.0, phone dark at 2.0,
   tablet light at 2.0 and tablet dark at 1.0.

## Data model

### The database

1. One Room database, `water.db`, version 2, built with
   `systemSqliteDatabaseBuilder` ([data.md](../../architecture/data.md)).
   Version 2 adds the seven `sync_` tables. The step from version 1
   creates them empty and changes no record.
2. Three record tables, `intake`, `goal` and `settings`, the table
   `change_counter`, and the seven `sync_` tables of `core/sync-client`
   ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)). These
   hold the state of sync on this phone. They are not records, and no
   DAO of Water reads or writes them.
3. Every record table has the record fields `id`, `createdAt`,
   `updatedAt`, `deletedAt` and the local `changeNumber`, with its unique
   index.
4. All writes go through one `RecordWriter` per table. Deleting only
   marks. Nothing is ever purged in version 1.0.
5. Every read that shows records filters out deleted ones.
6. At every start, Water repairs each record stored with a time or a
   day outside its limits. An older version stored such a record while
   the phone's clock was before 1970 or past the year 9999. A time
   before 1970 becomes 0, and a time past the year 9999 becomes the time
   of the repair
   ([data.md](../../architecture/data.md#the-repair-of-times-outside-the-limits)).
   The `day` of a drink and the `fromDay` of a goal move to the nearest
   day from 1970-01-01 to 9999-12-31, and times within the limits stay.
   The record gets a new change number, so sync sends it. Until it is repaired, every backup says "This backup
   cannot be used", and other devices skip the record in sync. Two
   goals can then start on the same day: the rule of
   [The goal of a day](#the-goal-of-a-day) picks the one that counts.
   If a repair is refused, for example because the phone's storage is
   full, the next start repairs the rest
   ([ADR 0049](../../adr/0049-repair-of-record-times-outside-the-limits.md)).

### Table `intake`

One row per drink.

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `amountMl` | `INTEGER NOT NULL` | The amount, in whole millilitres | 1 to 3,000 |
| `day` | `INTEGER NOT NULL` | The day of the drink: days since 1970-01-01 (`LocalDate.toEpochDay`) | 0 to 2,932,896: 1970-01-01 to 9999-12-31 |
| `minuteOfDay` | `INTEGER NOT NULL` | The time of the drink: minutes after midnight | 0 to 1439 |

- Index on `day`, for the total of one day.
- Day and time are stored as the phone's clock showed them when you
  logged the drink, or as you set them. They are not a moment in UTC. So
  after a trip to another time zone, your history stays as you saw it.
- A drink logged now takes today's day and the current minute.
- Order within a day: by `minuteOfDay`, newest first, then by
  `createdAt`.

### Table `goal`

One row per change of the goal.

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `amountMl` | `INTEGER NOT NULL` | The daily goal, in whole millilitres | 500 to 10,000 |
| `fromDay` | `INTEGER NOT NULL` | The first day this goal counts for, as `intake.day` | 0 to 2,932,896, as `intake.day` |

#### The goal of a day

1. Take the goals that are not deleted and whose `fromDay` is that day or
   earlier.
2. The one with the latest `fromDay` counts. If two have the same
   `fromDay`, the one with the later `updatedAt` counts. If they also
   have the same `updatedAt`, the one with the larger `id` counts, on
   every device ([Open](#open), item 7). Only a restore, sync or the
   repair of goals stored outside the limits
   ([The database](#the-database), point 6) can bring such a tie.
3. If there is none, the goal is 2,000 ml.

Changing the goal:

1. If the goal that counts for today has `fromDay` today, it is updated.
2. Otherwise a new goal is created with `fromDay` today.
3. So a change counts from today, and past days keep the goal they had.
4. Setting the goal to the value that today's goal already has writes
   nothing. The owner accepted this.

### Table `settings`

The settings that belong to your data
([ADR 0036](../../adr/0036-app-settings-as-records.md)).

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `unit` | `INTEGER NOT NULL` | 0 for millilitres, 1 for US fluid ounces | 0 or 1 |
| `cup1Ml` | `INTEGER NOT NULL` | The first quick amount, in millilitres | 1 to 3,000 |
| `cup2Ml` | `INTEGER NOT NULL` | The second quick amount | 1 to 3,000 |
| `cup3Ml` | `INTEGER NOT NULL` | The third quick amount | 1 to 3,000 |
| `remindersOn` | `INTEGER NOT NULL` | 1 if reminders are on, 0 if not | 0 or 1 |
| `intervalMinutes` | `INTEGER NOT NULL` | The interval | 30, 45, 60, 90, 120 or 180 |
| `fromMinute` | `INTEGER NOT NULL` | "From", in minutes after midnight | 0 to 1409 |
| `untilMinute` | `INTEGER NOT NULL` | "Until", in minutes after midnight | `fromMinute` + 30 to 1439 |

#### The settings in use

1. The settings in use are those of the record that is not deleted and
   has the latest `updatedAt`. Of two with the same `updatedAt`, the one
   with the larger `id` counts, on every device ([Open](#open), item 7).
2. With no such record, the defaults count: millilitres, 150, 250 and
   500 ml, reminders off, every 60 minutes, from 08:00 until 22:00.
3. The first change in Settings creates the record, with the defaults
   and that change. Every later change updates the record in use.
4. Water never deletes a settings record.
5. Why this rule: a restore, or sync, can bring a second settings
   record with another `id`. The newest edit then counts, as for every
   other record ([backup-format.md](../../architecture/backup-format.md#the-restore-rule)).

### On this phone only

Some state belongs to this phone and is not your data. It is not a
record, not in a backup and not synced
([ADR 0036](../../adr/0036-app-settings-as-records.md), point 3).

| What | Where |
|---|---|
| The bookkeeping of reminders: when the last reminder was shown, when **Later** was last pressed, the time of a snooze, which reminder is showing now, the time of the alarm Water set last, and the time of the last alarm that reached Water's handler (the last two, for [rule 7](#when-the-next-reminder-comes)) | One small file of Android's preferences, `app.shkriuss.water`, in Water's private storage. Times only. No amount and no text. |
| The alarms that are registered, the time each alarm last fired, and whether Android's question for notifications was answered | `core/notify`'s own file ([notifications.md](../../architecture/notifications.md#what-goes-where)) |
| The three settings of the app lock. Whether the app lock is on is not one of them: it is which hardware key wraps the `file-key` keyset ([crypto-design.md](../../security/crypto-design.md#the-app-lock)) | `core/security`'s own file ([ADR 0032](../../adr/0032-app-lock-settings-in-android-preferences.md)) |
| Keys | `core/crypto` ([crypto-design.md](../../security/crypto-design.md#where-keys-are-stored)) |
| Copies of keyset files that could not be read, kept before the file is written again | `core/crypto`'s folder `shk-keys-set-aside/` ([data-inventory.md](../../security/data-inventory.md#on-the-phone)) |
| The records of a backup while a restore runs, not encrypted. Deleted when the restore ends, and at every start | `core/backup`'s folder `shk-restore/` ([data-inventory.md](../../security/data-inventory.md#on-the-phone)) |
| What the next start says of the last backup or restore, until you close its dialog: which of the two began, how far it came, and the counts of the dialog. No name of the file | `core/backup`'s file `shk-backup-mark` ([data-inventory.md](../../security/data-inventory.md#on-the-phone)) |
| Whether sync is on, and where it stands: the cursor, what is to be sent, the counts of skipped records | The seven `sync_` tables in `water.db` ([Sync](#sync)) |

Everything Water stores, file by file, is in the
[data inventory](../../security/data-inventory.md#water-appshkriusswater).
The rows and their words are the owner's
([Decided by the owner](#decided-by-the-owner)).

### Files

Water stores no files and has no table with a wrapped file key.

1. Water never asks `core/crypto` for a file key.
2. A start over after a setup that stopped can still leave the keyset
   `file-key-old`. Until it is gone, `core/crypto` refuses a backup
   ("not ready") and the app lock
   ([crypto-design.md](../../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key)).
3. So when Water starts, and when it comes back from a screen of
   `core/security`, it asks `fileKeyMoveIsPending()`. If that is true and
   the app has its keys from a recovery key, it calls
   `finishFileKeyMove()` at once. No row of Water holds a file key, so
   there is nothing to move.
4. **Only because Water stores no files.** Water may finish a pending
   move at once only because no row of Water holds a wrapped file key. A
   later version of Water that stores files must first change what
   `WaterBackup` says about files. It must seal every file key again
   under the new `file-key`, as
   [crypto-design.md](../../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key)
   says, before anything calls `finishFileKeyMove()`. Otherwise the files
   sealed with the old key can never be opened again: they are lost.
5. The code carries the same warning where Water says that it stores no
   files (`WaterBackup`), and as a comment on the call to
   `finishFileKeyMove()`, in `BackupRunner` of `core/backup`. There is
   one such call. It runs when Water starts, each time its screen starts,
   which is also the way back from a screen of `core/security`, and
   before Water goes on after the first-need dialog.

## Units

1. Two units: **millilitres** (ml), the default, and **US fluid ounces**
   (fl oz).
2. Every amount is stored in whole millilitres. The unit changes only
   what is shown and how amounts are typed.
3. 1 US fluid ounce is 29.5735295625 ml.
4. Shown amounts are whole numbers, rounded to the nearest. 2,000 ml
   shows as 68 fl oz.
5. A typed amount in fluid ounces is turned into millilitres and rounded
   to the nearest millilitre: 8 fl oz is stored as 237 ml. It shows as 8
   fl oz again.
6. Numbers are written in the phone's number format, for example
   "1,250".
7. Limits in each unit:

   | What | Millilitres | US fluid ounces |
   |---|---|---|
   | One drink, one quick amount | 1 to 3,000 | 1 to 101 |
   | Daily goal | 500 to 10,000 | 17 to 338 |

8. The percentage is the total divided by the goal, times 100, rounded
   down: 1,250 of 2,000 ml is 62%. It can pass 100%.
9. Defaults of the quick amounts: 150, 250 and 500 ml, or 5, 8 and 16 fl
   oz (148, 237 and 473 ml). When you change the unit and all three
   quick amounts are still the defaults of the old unit, they become the
   defaults of the new one. Amounts you chose yourself stay as they are.
10. Times are shown in the phone's 12-hour or 24-hour format.
11. A day starts at midnight on the phone's clock.
12. Water keeps the days from 1 January 1970 to 31 December 9999, the
    days a backup takes. When the phone's clock shows a date before
    1970 or after 9999, today is the nearer of those two days. Today,
    History, the goal and the reminders all use it. A drink logged now
    is saved on it at the clock's minute, and a reminder counts the
    drinks of that day. Reminders still come at their times on the
    clock. A reminder shown before 1970 stays until 1 January 1970
    ends, and one shown after 9999 until the clock's next midnight.
    Before 1970, the evening of 31 December 1969 and 1 January 1970
    are one day in Water. If the clock is still wrong when it reaches
    its own 1 January, the drinks of that evening still count. The
    count of the reminders starts at the latest of them, so that day
    may have no reminder. A change of such a drink is refused, as a
    time that has not come yet, until the clock passes its time.

## Reminders

### What you set

In Settings: "Remind me to drink" (off at the start), "Every", "From"
and "Until" ([Settings](#settings-screen)).

### When the next reminder comes

Water keeps one alarm at a time, with the id `next-drink`. Every change
moves it.

The rule:

1. **The count** starts at the latest of these four, all of today:
   - "From",
   - the time of your latest drink,
   - the time the last reminder was shown,
   - the time you last pressed **Later**.
2. **The next reminder** is the first of "the count + 1 interval",
   "the count + 2 intervals", and so on, that is later than now.
3. **A snooze comes first, while Later is the latest.** A snooze holds
   only while the press of **Later** is still the latest of the four.
   While it holds and its time is later than now, the next reminder is
   at the snooze time.
   - A drink timed at or after the press of **Later** ends the snooze.
     The drink is then the latest of the four, so the next reminder is 1
     interval after it.
   - A drink entered with an earlier time does not end it. The press of
     **Later** is still the latest.
   - The owner decided this
     ([Decided by the owner](#decided-by-the-owner)).
4. **Only inside the reminder hours, and only until the goal is met.**
   If the next reminder would come after "Until", or today's goal is met,
   there is no more reminder today. The next one is tomorrow at "From" +
   1 interval.
5. Reminders off: no alarm.
6. If "From" + 1 interval is after "Until", no reminder fits on any
   day: no alarm. Settings says so.
7. **A reminder that is due and has not reached the handler stays for
   one minute.** Water set its alarm, its time came less than a minute
   ago, and the alarm has not reached Water's handler yet. While the
   rule still gives it (nothing answered it), it is still the next
   reminder, and the alarm stays. A reminder Water set no alarm for never
   comes this way. The owner decided this ([Open](#open), item 3).
   - Why: when Android starts Water's process for an alarm, the start of
     the app moves the alarms before the alarm reaches the handler. So
     does any change in those seconds. Without this point, the rule would
     already give the next time, and the reminder would be lost. Without
     a running process, that is the usual case.
   - So a reminder can come up to one minute late, for example right
     after an unlock.
   - If the clock was set back, the last alarm that reached the handler
     can lie later than now. Water forgets it then, so the alarm it sets
     next still comes this way. `core/notify` forgets its own fired
     times that lie ahead in the same way.

Times count in whole minutes of real time since the start of the day. On
most days that is the clock's minute. On the days the clocks change, an
interval and the 15 minutes of **Later** are real time, and the hour
that comes twice counts twice. "From", "Until" and the time of a drink
are clock times: in the hour that comes twice they are the first of the
two, and in the hour that does not exist they move forward, as the clock
does. A press of **Later** at 12:22:40 counts as 12:22, and its snooze
comes at 12:37. On the day the clocks go forward, reminder hours that
hold less real time than one interval have no reminder: the next one
comes the day after.

"The time of your latest drink" is the latest `minuteOfDay` among
today's drinks that are not deleted, as you entered it. A reminder
shown, or a **Later** pressed, counts only if it was today.

Each case, with reminder hours from 08:00 until 22:00 and every hour:

| Case | The next reminder | Example |
|---|---|---|
| The start of reminder hours, no drink since then | "From" + 1 interval | 09:00 |
| A drink is logged: on Today, on a Day, with **Drank**, or by an edit | 1 interval after the drink, if it is now the latest of the four | A drink at 10:20: next at 11:20 |
| A drink is logged with an earlier time | The count does not move back: the latest of the four still counts | At 11:00 you add a drink for 09:30. The last reminder was at 10:30. Next at 11:30. |
| The latest drink is deleted, or its time is made earlier | The count falls back to the latest of the four that is left | |
| A reminder is shown and not answered, or swiped away | 1 interval after that reminder. It replaces the old notification. | Shown at 11:20: next at 12:20 |
| **Later** at time t | t + 15 minutes. If that reminder is not answered either, 1 interval after it. | **Later** at 12:22: next at 12:37, then 13:37 |
| A drink timed at or after the press of **Later**, while a snooze is set | The snooze ends. 1 interval after the drink. | **Later** at 12:22, then a drink at 12:30: no reminder at 12:37, next at 13:30 |
| A drink entered with an earlier time, while a snooze is set | The snooze holds: the press of **Later** is still the latest of the four. After the snooze, 1 interval after it. | **Later** at 12:22, then at 12:25 you add a drink for 11:00: next at 12:37, then 13:37 |
| **Later** when t + 15 minutes is after "Until" | No snooze. The count moves to t, and t + 1 interval is after "Until" too, so none today. Tomorrow at "From" + 1 interval. | **Later** at 21:50: next tomorrow at 09:00 |
| The next time is after "Until" | None today. Tomorrow at "From" + 1 interval. | Last drink at 21:30: next tomorrow at 09:00 |
| The goal is met | None today. Tomorrow at "From" + 1 interval. The shown reminder is removed. | |
| A drink is deleted or changed, and the goal is no longer met | The rule again, from now | |
| A restart of the phone | Nothing before the first unlock ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md)). After the unlock, reminders whose time passed more than a minute ago are skipped, and so is such a snooze ([rule 7](#when-the-next-reminder-comes)). The next one is the first "the count + n intervals" after the unlock. | Last reminder at 10:00, phone off from 10:30 to 12:20: no reminder at 11:00 or 12:00, next at 13:00 |
| The alarm's time comes while Water starts, or while something changes | The reminder still comes, if the change does not answer it ([rule 7](#when-the-next-reminder-comes)) | Alarm for 11:20. Android starts Water for it at 11:20:01: the reminder shows |
| The alarm reaches the handler more than a minute late | Skipped, as a missed reminder. 1 interval after it. | Alarm for 11:20 comes at 11:21:05: no reminder, next at 12:20 |
| The alarm reaches the handler before its time, because the clock was just set back | Nothing shows and nothing is stored. `core/notify` sets the alarm again, and the reminder comes at its time. | Alarm for 09:00, clock set back to 08:55: the reminder comes at 09:00 |
| Water was stopped with **Force stop** | The same as a restart, from the moment Water is opened again | |
| Reminders turned on, or "Every", "From" or "Until" changed | The rule again, from now | Turned on at 14:10, last drink at 13:50: next at 14:50 |
| The time zone or the clock changed | The rule again, in the new local time. A reminder on screen from an earlier day is removed. One of today is shown again, with no new sound, with today's numbers, the amount its **Drank** button had, and the new midnight as its end: also after the clock moved within the day, as Android counts the end from the moment of the post. One in the hidden form of the app lock stays as it is, and so does one whose **Drank** amount Water cannot read back, such as one shown before an update. | |
| The hour that comes twice when summer time ends | Real minutes: an interval is one interval of real time | Every 30 minutes from 02:00, turned on at the second 02:05: next at the second 02:30 |
| Midnight | A new day: the count starts at "From" of the new day | |

"Answered" means **Drank**, **Later**, or a drink logged in the app.
Tapping the notification opens Today. It removes the notification and
does not move the count.

### What a reminder shows

1. Title: "Time for some water".
2. Text: today's total and goal, in your unit: "1,250 of 2,000 ml today".
3. Two buttons: **Drank 250 ml** and **Later**
   ([Buttons](#buttons-on-a-reminder)).
4. A tap opens Water on Today. The screen starts anew, so it is on
   Today even when Water was open on another destination; an open sheet
   or an open day of History closes.
5. One reminder at a time. A new one replaces the old one.
6. The reminder is removed when:
   - a drink is logged anywhere: any new drink, on any day, at any time.
     A change, a delete or an Undo removes it only when the goal is then
     met,
   - reminders are turned off,
   - the goal is met,
   - midnight comes, at the end of Water's day ([Units](#units), point
     12). Android's notification timeout removes it, so yesterday's
     numbers never show as today's,
   - Water starts, or the clock or the time zone changes, and it is from
     an earlier day, or it is not the reminder Water stored as showing:
     Water stopped before it removed or replaced it.
7. While the app lock hides the text of notifications, the reminder
   shows only the channel's name and the fixed text of `core/notify`,
   and no buttons
   ([notifications.md](../../architecture/notifications.md#while-the-app-lock-is-on)).

The channel:

| Field | Value |
|---|---|
| Id | `drink-reminders`. It never changes. |
| Name | "Drink reminders" |
| Description | "Reminds you to drink during the hours you choose." |
| Importance at the start | Default: with sound. You can change it in Android's settings. |

### Buttons on a reminder

Two buttons. They follow
[ADR 0034](../../adr/0034-notification-buttons.md), which sets the same
rules for every app.

**Drank 250 ml**:

1. Logs one drink of the amount on the button, now (today's day, the
   current minute).
2. The amount is the first quick amount at the moment the reminder was
   shown, in the unit of that moment. If you change your quick amounts
   later, the reminder already shown still logs what its button says.
   The next reminder shows the new first amount.
3. Removes the reminder, once the drink is stored. The next one comes 1
   interval later, or none if the goal is now met.
4. If the drink cannot be stored, nothing changes: the reminder stays
   with its buttons, and **Drank** can be pressed again.

**Later**:

1. Sets a snooze 15 minutes from now. If that is after "Until", it sets
   no snooze, and no more reminder comes today.
2. Moves the count to now, and removes the reminder.
3. 15 minutes later the reminder comes again, with the numbers of that
   moment.

Rules for both:

1. **On the lock screen**, a button first asks you to unlock the phone.
   Without the unlock it does nothing. Android does this
   (`setAuthenticationRequired`).
2. **While the app lock hides the text**, the reminder has no buttons.
   When the app lock hides a reminder that is already showing, its
   buttons go with the text. A tap opens Water behind its lock screen.
3. **While the app lock is on and the text is shown** (the switch "Show
   the text in notifications" on the app lock screen is on), the
   buttons work without the app lock's prompt. They change records,
   which need no prompt, and the phone must be unlocked
   ([crypto-design.md](../../security/crypto-design.md#what-works-while-an-app-is-locked)).
4. **Each button works once**, and only while its reminder is the one
   showing. A press on an older reminder only removes it. It never
   removes a newer one: an older reminder that is still on screen has the
   same key, so the newer one has replaced it already.
5. **No undo in the notification.** A drink logged with **Drank** is an
   ordinary drink. It is at the top of Today's list at once. To undo it:
   1. Open Water. Today shows the drink at the top, with its time.
   2. Tap it.
   3. Tap **Delete**. The snackbar offers **Undo** if you deleted the
      wrong one.
6. The button sends its press to a receiver of Water that is not
   exported. The press carries the action, the time of the reminder and,
   for **Drank**, the amount in millilitres. No text.

### Missed reminders

The owner decided: a missed reminder is skipped, never shown late.

1. A reminder whose time passed while the phone was off, before the
   first unlock after a restart, while Water was force-stopped, or while
   its profile or Private Space was stopped, is not shown later. Only one
   whose time passed less than a minute before the phone is back still
   comes ([rule 7](#when-the-next-reminder-comes)).
2. The next reminder comes at the time the rule gives after the phone
   is back ([the table](#when-the-next-reminder-comes)).
3. So right after you unlock the phone, no old reminder appears.

An alarm that is due while Water moves its alarm, in the same seconds,
is not missed: it stays for one minute ([rule 7](#when-the-next-reminder-comes),
owner's decision).

### How Water uses `core/notify`

As [notifications.md](../../architecture/notifications.md#what-an-app-does)
says:

1. The app class is a `NotifyHost` and builds one `Notify` with the
   channel `drink-reminders`, an `AlarmSource`, an `AlarmHandler`,
   `Clock.System`, and `hidesText = appLock::hidesNotificationText`.
2. **`AlarmSource`**: names `next-drink` at the time of
   [the rule](#when-the-next-reminder-comes), or nothing, and writes that
   time into the phone-only file. It never names a time in the past,
   except a reminder that is due and has not reached the handler yet, for
   one minute ([rule 7](#when-the-next-reminder-comes)).
3. **`AlarmHandler`**, when `next-drink` fires at its time T:
   1. If T is still to come by its own reading of the clock, it shows
      nothing and writes nothing: the clock was set back in that moment,
      and `core/notify` sets the alarm again for T.
   2. Then it writes into the phone-only file: the last alarm that
      reached the handler is T. So if anything after this fails, the
      rule never names T again, and the next reminder still comes.
   3. If the rule no longer gives T, it shows nothing. That is the case
      when reminders are off, today's goal is met, T is outside today's
      reminder hours, something answered the reminder in the same
      moment, or the alarm came more than a minute late.
   4. Otherwise it writes: last reminder shown at T, the reminder showing
      now is T, no snooze. Then it shows the reminder.
   5. If anything after the first write fails, it writes that the
      reminder showing now is T, as `core/notify` puts its notice in the
      reminder's place. A press on an older reminder is then not current,
      and leaves the notice.
   6. Doing it twice gives the same result: the second time the rule no
      longer gives T, and the reminder already shows.
4. Water calls `notify.sync()` after every change that can move the
   alarm:
   - a drink added, changed, deleted or brought back,
   - a goal or setting changed,
   - a button pressed,
   - a restore.
5. **When the handler fails**, `core/notify` shows a notice in place of
   the reminder: "Drink reminders" and "A reminder could not be shown.
   Open the app to see it.", with no buttons and no numbers. A tap opens
   Water. The next reminder still comes, and replaces the notice. Until
   then the notice stays, also after midnight. The
   owner decided this, for every app
   ([notifications.md](../../architecture/notifications.md#how-alarms-are-kept-right)).
6. It is all in `WaterReminders`, in `android/feature/water`. The app
   class passes it to `Notify` as the `AlarmSource`, the `AlarmHandler`,
   the `ButtonHandler` and the `ShownReview`, which looks at the reminder
   on screen at every start and after a change of the time ([What a
   reminder shows](#what-a-reminder-shows), point 6). The repository
   calls it after every write
   that changed something. It removes a reminder that is answered, and
   calls `notify.sync()`. The handler, a press and that call take turns
   on one lock, so a drink logged in the very moment a reminder is due
   never leaves that reminder on screen.

The limits of Android (after a restart, Private Space, other profiles,
force stop) are the ones in [reminders.md](../../user/reminders.md).

## Settings

Every setting, its default, and where it is kept.

| Setting | Default | Choices or limits | Kept in | In a backup |
|---|---|---|---|---|
| Daily goal | 2,000 ml | 500 to 10,000 ml | `goal` | Yes |
| Unit | Millilitres | Millilitres, US fluid ounces | `settings` | Yes |
| Quick amounts | 150, 250, 500 ml | 1 to 3,000 ml each | `settings` | Yes |
| Remind me to drink | Off | On, off | `settings` | Yes |
| Every | 1 hour | 30 min, 45 min, 1 h, 1 h 30 min, 2 h, 3 h | `settings` | Yes |
| From | 08:00 | Any minute, up to 23:29 | `settings` | Yes |
| Until | 22:00 | At least 30 minutes after "From", up to 23:59 | `settings` | Yes |
| App lock | Off | On, off. Not a setting in a file: it is which hardware key wraps the `file-key` keyset ([crypto-design.md](../../security/crypto-design.md#the-app-lock)) | `core/crypto`'s key files | No |
| "Lock the app" | When it leaves the screen | When it leaves the screen, or 1, 5 or 15 minutes, or 1 hour after, as in [app-lock.md](../../user/app-lock.md#when-the-app-locks) | `core/security`'s file | No |
| "Show the text in notifications", "Hide in recent apps and block screenshots" | Off | On, off | `core/security`'s file | No |
| Reminder bookkeeping | | | Water's phone-only file | No |
| Sync with your server | Off | On, off. State of this phone, not a record ([Sync](#sync)) | `sync_state` in `water.db` | No |

- A change takes effect at once. There is no Save button in Settings.
- A setting that comes back with a restore follows the restore rule:
  the newest edit wins ([The settings in use](#the-settings-in-use)).
- Reminder hours cannot cross midnight. "Until" is on the same day as
  "From".

## The recovery key when first needed

The owner decided: Water opens straight on Today, and the recovery key
comes only when something needs it. This is the rule for every app, in
[ADR 0035](../../adr/0035-recovery-key-when-first-needed.md).

Logging drinks, reminders and everything on Today and History need no
recovery key. Four things do:

- making a backup,
- restoring a backup,
- turning on the app lock,
- turning on sync.

### At the first start

1. Water opens on Today, with the defaults. No welcome screen, no setup.
2. Nothing outside Settings mentions the recovery key.

### What Settings shows before it

| Where | No recovery key | A setup that stopped | Set up |
|---|---|---|---|
| Backup, at the top | A note: "Backups are locked with a recovery key. You set it up when you make your first backup." | A note: "Finish setting up your recovery key to make backups." | No note |
| Security, "Recovery key" | "Not set up" | "Setup not finished" | "Set up" |
| Security, "App lock" | "Off" | "Off" | "Off" or "On" |

- In each column, "App lock" says "Needs repair" instead while Water
  cannot read whether the app lock is on and the phone has a screen
  lock ([Settings screen](#settings-screen)).
- "Recovery key" can say "Could not be read now" instead
  ([Settings screen](#settings-screen)). Backup then has no note.
- "Make a backup" and "Restore a backup" stay enabled. They lead to the
  dialog below.
- "Recovery key" always opens the security screen, where the key can
  also be created at any time.

### What you see at that moment

**Make a backup**, **App lock** or **Sync with your server**, with no
recovery key:

1. A dialog, "Set up your recovery key first":
   - For a backup: "A backup is locked with your recovery key: 24 words
     that you write on paper. Only these words open your backups, on
     this phone or on a new one. If you lose them, nobody can open your
     backups."
   - For the app lock: "The app lock needs your recovery key: 24 words
     that you write on paper. They are the way back in if the app lock
     cannot be opened."
   - For sync: "Sync locks every record with your recovery key: 24
     words that you write on paper. Every phone that syncs this app
     needs the same words."
   - Under it, for all three: "If another shkriuss app already has your
     recovery key, tap I already have one and enter the same words."
     The owner decided it for every app
     ([Reminders' spec](../reminders/spec.md#the-recovery-key)).
2. Buttons:
   - **Create a recovery key**: opens "Create a recovery key"
     (`SecurityScreens.createIntent`).
   - **I already have one**: opens "Enter your recovery key"
     (`SecurityScreens.enterIntent`). For example, words you made in
     another app of the suite, or on your old phone.
   - **Not now**: closes the dialog.
   - For sync, **I already have one** comes first and **Create a
     recovery key** second: every phone that syncs needs the same
     words, and a new key would not sync with a server that uses the
     words of another phone (owner's decision).
3. When another app of the suite keeps a recovery key on this phone,
   the dialog also says: "Another app of the suite keeps a recovery key
   on this phone. This app can get its own keys from it, with no words
   to type. It never gets the words." Under it, one button for each
   such app, **Get the keys from Reminders**, opens "Get the keys"
   (`SecurityScreens.getKeysIntent`,
   [ADR 0041](../../adr/0041-the-handover-between-apps.md)). When the
   apps keep different recovery keys, each button also names the key's
   short name.

**Restore a backup**, with no recovery key:

1. A dialog, "Enter your recovery key first": "A backup opens only with
   the 24 words of the recovery key it was made with."
2. Buttons: **Enter the words** (`SecurityScreens.enterIntent`) and
   **Cancel**.
3. There is no "create" here: a new recovery key can never open an old
   backup.
4. The same sentence and **Get the keys from** buttons as in step 3
   above follow, when another app of the suite keeps a recovery key.

**Any of the four**, after a setup that stopped:

1. A dialog, "Finish your recovery key": "Setting up your recovery key
   did not finish."
2. Buttons: **Open the security screen** (`SecurityScreens.securityIntent`),
   which offers to finish or start over, and **Not now**.

After the flow:

1. When the flow ends and the app has its keys from a recovery key,
   Water goes on with what you started, without another tap:
   - Make a backup: Android's "create document" screen.
   - Restore a backup: Android's "open document" screen.
   - App lock: the app lock screen.
   - Sync with your server: sync turns on.
2. When you leave the flow before the end, you are back in Settings and
   nothing else happens. Settings shows the new state.
3. Before it goes on, Water finishes a pending file key move
   ([Files](#files)).

The dialog, its words and the "go on after" are built once, in
`core/security`, so every app shows the same: `RecoveryKeyFirstNeed`,
with `RecoveryKeyNeed` for which of the four it is for
([security-screens.md](../../architecture/security-screens.md#the-recovery-key-when-first-needed)).
Water passes it from the rows "Make a backup", "Restore a backup" and
"App lock", and from the switch "Sync with your server".

- "The flow ends" means: the screen that a button of the dialog opened
  has closed, however it was closed. Water then reads the keys again.
- The dialog can never show while the app lock is on: the app lock needs
  the recovery key.

## Backup contents

Water follows [backup-format.md](../../architecture/backup-format.md).
This section is the part that the format leaves to each app.

### The data version

**Water writes data version 1.** It reads data version 1.

Water raises it, as
[backup-format.md](../../architecture/backup-format.md#the-data-version)
says, when an older Water could not use what a newer one writes: a new
record type, a changed content, or wider limits for a value.

### Record types

| Type name | Table | Content length |
|---|---|---|
| `intake` | `intake` | 12 bytes |
| `goal` | `goal` | 8 bytes |
| `settings` | `settings` | 26 bytes |

- The four record fields travel in the container, as for every app. The
  content holds the other columns.
- Every number is big-endian. "int32" is a signed 32-bit number. A flag
  or a unit is one byte.
- Deleted records are in the backup too, with their full content.

### Content of `intake`

| Offset | Size | Content |
|---|---|---|
| 0 | 4 | `amountMl`, int32, 1 to 3,000 |
| 4 | 4 | `day`, int32, days since 1970-01-01 |
| 8 | 4 | `minuteOfDay`, int32, 0 to 1439 |

Example: 250 ml on 2026-11-13 at 14:05.

```text
000000fa 00005122 0000034d
```

### Content of `goal`

| Offset | Size | Content |
|---|---|---|
| 0 | 4 | `amountMl`, int32, 500 to 10,000 |
| 4 | 4 | `fromDay`, int32, days since 1970-01-01 |

Example: 2,500 ml from 2026-11-13.

```text
000009c4 00005122
```

### Content of `settings`

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `unit`: `00` millilitres, `01` US fluid ounces |
| 1 | 4 | `cup1Ml`, int32, 1 to 3,000 |
| 5 | 4 | `cup2Ml`, int32, 1 to 3,000 |
| 9 | 4 | `cup3Ml`, int32, 1 to 3,000 |
| 13 | 1 | `remindersOn`: `00` off, `01` on |
| 14 | 4 | `intervalMinutes`, int32: 30, 45, 60, 90, 120 or 180 |
| 18 | 4 | `fromMinute`, int32, 0 to 1409 |
| 22 | 4 | `untilMinute`, int32, `fromMinute` + 30 to 1439 |

Example: fluid ounces, quick amounts 148, 237 and 473 ml, reminders on,
every 90 minutes, from 07:30 until 21:00.

```text
01 00000094 000000ed 000001d9 01 0000005a 000001c2 000004ec
```

### Writing

1. `BackupContent.dataVersion` is 1.
2. `list` gives every record of the three tables, deleted ones too,
   each once. The order of the tables does not matter.
3. Water lists no files, and tells the backup it left out 0 files.

### Reading data version 1

Water's `restore` takes the records in one write transaction, through
`RecordWriter.takeFromBackup`. It stops, and the transaction rolls back
so that nothing changes, when it meets:

1. a type name other than the three,
2. a content of another length than its type's,
3. a value outside its limits in the tables above, a day among them,
4. a `createdAt`, `updatedAt` or `deletedAt` that no record can hold
   ([data.md](../../architecture/data.md#record-fields)),
5. a record ID that is not a version 4 UUID, which `takeFromBackup`
   does not check,
6. a second record with the same ID in one type,
7. a File entry. Water has no files.

This is the third failure of
[backup-format.md](../../architecture/backup-format.md#the-answers): "the
app's own code that fails while it takes the records". The screen says
that this backup holds something this version of Water cannot read.

### Not in a backup

- The phone-only file of reminder bookkeeping, `core/notify`'s file, the
  app lock's file and the mark of the last backup
  ([On this phone only](#on-this-phone-only)).
- Keys and the recovery key
  ([backup-format.md](../../architecture/backup-format.md#what-an-app-puts-in)).
- Change numbers.

### After a restore

1. Water calls `notify.sync()`. The reminders follow the settings in use
   at once: the alarm moves to the time
   [the rule](#when-the-next-reminder-comes) gives now.
   - A reminder that is showing and no longer fits is removed: when,
     with the restored data, reminders are off, today's goal is met, or
     the reminder is from another day. These are the conditions an edit
     has ([What a reminder shows](#what-a-reminder-shows), point 6).
   - A restored drink was not logged now. So it does not answer a
     reminder by itself.
   - The restore and this step are one: `WaterBackupContent` runs it
     inside the restore, which does not stop when its screen is gone
     (`WaterReminders.afterRestore`).
   - If the database refuses a read in this step, the restore still
     stands, since its records are written. A reminder that is showing
     then stays until the next change, and so does the alarm. The step
     after a change in Water does the same.
2. Today and History show the restored drinks at once: their screens
   read the database through flows.
3. If the backup turned reminders on and Android has not asked on this
   phone yet, the reminder line says so and offers **Allow**.

### Size

A drink takes 39 + 6 + 12 = 57 bytes in the body. Ten drinks a day for
a year is about 208 KB, before the 16 bytes per MiB of the stream.
Backups of Water are small. Progress and a backup while the screen is
off do not matter for Water.

## Sync

Water syncs through the Sync app, as
[sync-protocol.md](../../architecture/sync-protocol.md) says. Water has
no network: it hands sealed records to the Sync app on the phone, and
takes sealed records from it. Sync is off at first.

### What syncs

1. Every record of Water: drinks, goals and every settings record,
   deleted ones too. No setting is kept per device
   ([ADR 0009](../../adr/0009-sync-protocol-and-server.md), point 25).
   So the reminder settings reach every phone, and every phone that
   has Water with reminders on reminds.
2. A sealed record holds the record as a backup holds it, in data
   version 1 ([Backup contents](#backup-contents)). A record that
   breaks a limit of a backup is skipped as "not valid".
3. Two versions of one record follow the protocol's
   [conflict rules](../../architecture/sync-protocol.md#conflict-rules).
   Of two settings records, or two goals of one day, with the same
   `updatedAt`, the larger `id` counts, as it does now
   (that page's point 13).
4. No record of Water names another record. So no record waits for
   another one to come.
5. Water stores no files and does not wipe deleted records. It never
   holds a record back: every change goes in the next batch.
6. After the last page of a fetch, the reminders follow the data, as
   [after a restore](#after-a-restore), point 1. But if the database
   refuses a read in this step, sync does the step again at the next
   call of the Sync app. A drink that came from another phone does not
   answer a reminder by itself: Drank on one phone does not take away
   the reminder on another. The next change, or the next fetch, moves
   the alarm. The protocol accepts this
   ([Open questions](../../architecture/sync-protocol.md#open-questions),
   question 4).
7. Today and History show what came at once: their screens read the
   database through flows.

### On and off

1. **Sync with your server** in Settings. Off at first.
2. Turning it on, with keys from a recovery key: sync is on at once,
   and Water tells the Sync app (a poke).
3. Turning it on with no recovery key, or a setup that stopped: the
   [first-need dialog](#what-you-see-at-that-moment) for sync. Once
   the flow ends with keys, sync turns on, without another tap. If
   not, the switch stays off.
4. Turning it off: Water gives the Sync app nothing more and takes
   nothing. What is on the server and on other phones stays.
5. Turned on again later, Water takes up where it stopped. If the Sync
   app has joined another server since, or the server started anew,
   Water compares everything with it
   ([The cursor](../../architecture/sync-protocol.md#the-cursor)).
6. On and off are state of this phone, in `sync_state`. They are not a
   record, not in a backup and not synced
   ([Turning sync on](../../architecture/sync-protocol.md#turning-sync-on-in-a-data-app)).
7. Taps on the switch are written in the order they were made, as the
   other settings are.

### The line

While sync is on, one line under the switch says where sync stands.
Water reads it each time it comes to the front, which is also the way
back from the Sync app, and after a tap on the switch: Sync's [`state`](../../architecture/sync-protocol.md#what-state-gives),
a call on the phone, and what Water's own `sync_` tables hold. That read
changes nothing: it is not the `status` call of the Sync app. The
section shows once Water has read its own tables, together with Backup
and Security, so that no row moves under a finger. If that first read
fails, as when the database cannot be read, Backup and Security show
without Sync, so that the recovery key and a restore stay within reach;
Sync shows once a later read works. The line shows once
the Sync app has answered. A read that a tap on the switch overtakes
changes nothing: the switch keeps the tapped value. The line is the
first that applies:

| When | Line |
|---|---|
| The Sync app is not installed | "Install the Sync app to sync Water." |
| It fails the check of the suite, or answers that it speaks another version | "Update both apps, Water and Sync." |
| It gives no answer | "Sync is not running. Open Sync once." |
| Water cannot use its keys now | "Water cannot use its keys now." |
| `state` byte 19 is `01`: not joined | "Sync has not joined a server. Open Sync to join one." |
| A call of the Sync app came, and none named Water's recovery key | "Water has another recovery key than your server, so nothing of Water syncs." |
| Water stopped sending: a record of a newer Water came | "Another phone has a newer Water. Update Water." |
| Water stopped sending: the server refused Water's key | "The server names a newer recovery key. Enter it in Water." |
| `state` byte 19 is `02` | "Update the Sync app." |
| It is `03` | "Update your server." |
| It is `04`: the clock | "This phone's clock is off by 7 minutes. Set the time in Android's settings." |
| It is `05`: a fault | "Sync has a fault: the server refused a request. Open Sync." |
| It is `06`: the day's limit | "The server's limit for today is used. Sync goes on at 04:00." |
| It is `07`: full | "The server is full. Changes wait on this phone." |
| It is `08` | "Could not reach the server. Sync tries again later." |
| A comparison of everything runs | "Comparing everything." |
| Water has changes to send | "Has changes to send." |
| A run ended well for Water | "Synced today at 14:05.", "Synced yesterday at 09:10." or "Synced on Mon 16 Nov." |
| Otherwise | "Not synced yet." |

1. The clock's offset and the end of the day's limit come in `state`
   byte 20. The offset is said in whole minutes, rounded up, below 2
   hours; in whole hours below 2 days; then in whole days: "7 minutes",
   "2 hours". The end of the wait is shown on the phone's clock.
2. `state` byte 28 is about files. Water has none, so it never shows.
3. Where the server's current key ID leaves Water, as "Water waits for
   the server to take its new recovery key", is known only in a call of
   the Sync app. Sync's [Apps](../sync/spec.md#apps) shows it. One case
   Water knows itself: a call came, and no call named Water's current
   key, which Water keeps from the first call that does. So the server
   syncs with another recovery key, as when Water made a new one at the
   first-need dialog while the server uses the words of another phone.
   Nothing of Water syncs then. Water refuses the words of another
   recovery key while it has keys, and the screens of a new recovery
   key are not built ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 2), so the line says what is wrong and asks for nothing.
4. "Install the Sync app" counts only the Sync app of the same build
   kind: `app.shkriuss.sync` for Water, `app.shkriuss.sync.preview`
   for a preview.
5. The times are in the phone's time zone when the line is read.
6. The line is text. TalkBack reads it after the switch.

### Open Sync

1. **Open Sync** shows while the Sync app of the same build kind is
   installed and passes the check of the suite: one signer, with the
   same certificate as Water.
2. A tap checks it again and opens its launcher screen. If the check
   fails now, nothing opens: another app could stand in Sync's place
   and ask for the recovery words.

### Pokes

1. While sync is on, Water pokes the Sync app after each write of its
   own that changed something: a drink, a goal, a setting, Undo, and a
   restore. Also when sync is turned on.
2. A poke runs off the main thread, and nothing waits for it. A poke
   that gets no answer is lost, and loses nothing: Sync's next run asks
   every app for its `status`
   ([When the Sync app runs](../../architecture/sync-protocol.md#when-the-sync-app-runs)).
3. What sync itself writes is not poked.

### The courier provider

1. Water answers the calls of
   [What a data app answers](../../architecture/sync-protocol.md#what-a-data-app-answers)
   in one content provider of `core/sync-client`, with the authority
   `app.shkriuss.water.courier`.
2. It is exported with no permission, as every courier provider is
   ([No permission of our own](../../architecture/sync-protocol.md#no-permission-of-our-own)).
   Its check runs first. It answers only `app.shkriuss.sync`, or
   `app.shkriuss.sync.preview` exactly for a preview of Water, of the
   calling user, with one signer and the same certificate as Water.
   Any other caller gets no answer.
3. Water calls the Sync app's provider (`poke`, `state`) only when the
   Sync app declares that authority and passes the same check.
4. Water names the Sync app's two courier authorities in its
   `<queries>`, so that Android lets it see the Sync app.
5. The calls work while Water is locked, and while the phone is locked
   after the first unlock: the `record` keyset is under the Background
   key ([crypto-design.md](../../security/crypto-design.md#what-works-while-an-app-is-locked)).

### If something goes wrong

1. **Water stopped between two writes.** Each call of the Sync app is
   one transaction of `water.db`, or can be done twice. A stop loses
   nothing: the next run asks again.
2. **A write fails**, as on a full disk. A courier call that fails
   writes nothing, and the Sync app tries again in its next run. The
   switch shows what is stored.
3. **A tap twice or late.** Two taps on the switch are written in their
   order. A first-need flow that ends after the user left Settings
   still turns sync on: the user asked for it.
4. **The clock or the time zone changes.** Records keep their times.
   Sync refuses to run while the phone's clock is more than 5 minutes
   off, and the line says so.
5. **A restore while sync is on.** The restored records are written
   with new change numbers, so they are sent, and the newest edit of
   each record wins on every phone.

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.POST_NOTIFICATIONS` | `core/notify` | To show reminders. The user allows it or not. |
| `android.permission.USE_EXACT_ALARM` | `core/notify` | To remind at the exact minute ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md)) |
| `android.permission.RECEIVE_BOOT_COMPLETED` | `core/notify` | To set the alarm again after a restart |
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt of the app lock and the recovery key ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | To hide other apps' windows over the security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission. No network permission (hard rule 4). No storage
   permission: backups go through the system pickers.
2. `app.shkriuss.water.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which
   `androidx.core` adds, is removed in Water's manifest, as Catalog does
   ([permissions.md](../../security/permissions.md#catalog-appshkriusscatalog)).
3. Android backup and device-to-device transfer are turned off. The
   backup file is the only backup ([backup.md](../../user/backup.md)).
4. Exported: `WaterActivity`, the launcher screen, and the two parts of
   the handover between apps from `core/security`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)): the
   handover screen and the status provider, authority
   `app.shkriuss.water.keeper`. Both are open to every app, with no
   permission, but answer only apps of the suite signed with the same
   key. Any other app gets nothing.
   Also the courier provider of `core/sync-client`, authority
   `app.shkriuss.water.courier`, which answers only the Sync app
   ([The courier provider](#the-courier-provider)).
   `androidx.profileinstaller` adds a receiver that is exported to callers
   with `android.permission.DUMP`, for developer tools. Water's manifest
   removes it (owner's decision). The start-up profile
   is still installed when the app starts.
5. Receivers, none exported:
   - the two of `core/notify`,
   - a third one for the buttons of a notification, in `core/notify`
     ([ADR 0034](../../adr/0034-notification-buttons.md)),
   - the screen-off receiver of the app lock, registered at runtime.
6. `<queries>` names the authorities of the Sync app's courier,
   `app.shkriuss.sync.courier` and `app.shkriuss.sync.preview.courier`,
   besides the handover screens of the suite. A query is no permission.
7. [permissions.md](../../security/permissions.md) lists all of this
   under Water. Water's allow list in the APK rules check holds the five
   permissions, and the check makes sure that an app with a screen of
   `core/security` requests both of its permissions
   ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)).

## TalkBack and accessibility

1. **Units in words.** What TalkBack reads uses the full unit, through
   plurals: "250 millilitres", "8 fluid ounces". The screen shows "ml"
   and "fl oz".
2. **Summary as one item.** The total, the goal, the percentage and the
   bar are read together: "1,250 of 2,000 millilitres today, 62
   percent". When met, "Goal reached" follows. The bar is not a second
   item.
3. **Quick amounts.** Each button is read "Add 250 millilitres". "Other
   amount" is read as it is.
4. **Changes are announced.** The snackbars after an add and a delete
   are read, with their Undo action. So are the words after a change
   that could not be saved.
5. **A drink row is one item**: "14:05, 250 millilitres". Its action is
   "Edit".
6. **A History row is one item**: "Thursday 12 November, 1,800 of 2,000
   millilitres, goal reached".
7. **Headings.** Section headers are headings, so TalkBack can jump
   between them.
8. **Not colour alone.** "Goal reached" is always text. The check icon
   next to it is decorative and has no label.
9. **Times** are read in the phone's 12-hour or 24-hour format.
10. **The reminder line and its button** are read in order after the
    quick amounts.
11. **Focus after a sheet or dialog closes** returns to the element that
    opened it.
12. **The sync line** is read after the switch "Sync with your server",
    as text. It changes only when Settings reads it again, so it is not
    announced.
13. **Notification buttons** have only their visible text. Whether
    TalkBack reads "ml" well there is [open](#open).
14. Automated accessibility checks on an emulator do not exist yet, for
    Catalog either. They need the AndroidX test runner and new
    dependencies, which are owner-only files
    ([ADR 0028](../../adr/0028-instrumented-tests-own-runner-and-shell-steps.md)).
    Unit tests check the same rules: touch targets, labels, headings and
    items read as one. **Water 1.0 has no accessibility checks on an
    emulator**, by the owner's decision ([Open](#open), item 8).

## Out of scope for version 1.0

- Kinds of drinks: coffee, tea, juice, caffeine, and how much each one
  counts.
- Goal advice from weight, activity or weather. Water gives no health
  advice.
- Charts, weekly or monthly statistics, averages, streaks, badges.
- Home screen widgets, quick settings tiles, app shortcuts, Wear OS.
- Health Connect, CSV export or import, or any file other than the
  backup.
- More than three quick amounts, or names and icons for them.
- Reminder hours that cross midnight. A day that starts at another time
  than midnight. Different hours on different weekdays. Reminders at
  fixed times.
- Reminders before the first unlock after a restart
  ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md),
  point 5).
- Moving a drink to another day. Add it on that day, then delete it.
- UK fluid ounces, litres or cups as units.
- An undo button in the notification.
- In Water, for sync: **Compare everything**, the counts of skipped
  records and the progress of a run. The Sync app shows them
  ([Apps](../sync/spec.md#apps)).
- Georgian. All text is in string resources, ready for it.
- "Restore as it was"
  ([backup-format.md](../../architecture/backup-format.md#open-questions),
  open question 1).
- Reminders to make a backup, and a "last backup" date.

## Changes to shared modules

Water needed these. All are built.

| Module | Change |
|---|---|
| `core/testing` | The check that every screen of an app is behind the app lock: `AppLockCheck`, its app classes and `MergedManifest` ([security-screens.md](../../architecture/security-screens.md#every-screen-is-behind-the-gate)). |
| `core/security` | `AppLockGate` tags its lock screen with `LOCK_SCREEN_TEST_TAG`, so the check can find it. Nothing that shows changes. |
| `core/design` | `ShkProgressBar`, a progress bar with a value from 0 to 1. Features cannot draw Material 3's own. With its page in Catalog, its screenshots and its tests. |
| `core/design` | Four optional additions, each with a default that leaves every existing use as it was, a sample in Catalog and tests: a dialog button that keeps the dialog open (`ShkDialogAction.closesDialog`), a time refused in the time picker with its reason (`ShkTimePicker`'s `refuse`), a unit after the text of a field (`ShkTextField`'s `suffix`), and an icon at the end of a list row (`ShkListItem`'s `trailingIcon`). |
| `core/testing` | The check that every sheet and dialog of an app is behind the app lock: an app class whose app lock is on and open (`AppLockOnForTests`), and `AppLockCheck.checkLockedNow` ([security-screens.md](../../architecture/security-screens.md#every-screen-is-behind-the-gate)). |
| `core/notify` | Buttons on a notification: a third receiver, not exported, the rules of [ADR 0034](../../adr/0034-notification-buttons.md), no buttons in the hidden form, and a timeout for a notification. `ManifestTest` and [permissions.md](../../security/permissions.md) follow. Also the notice when an app's handler fails, by the owner's decision. |
| `core/notify` | Test fixtures, `NotifyTestDevice`, so that Water's tests check the reminders without naming Android's alarm and notification classes (`NotifyBoundaryTest`), and the rule of the APK rules check that keeps them out of every app (owner's decision). |
| `core/security` | The first-need dialog of [ADR 0035](../../adr/0035-recovery-key-when-first-needed.md), `RecoveryKeyFirstNeed`, with its Catalog page. |
| The APK rules check | Water's allow list of five permissions, and the rule of ADR 0033. |
| `core/backup` | How many records of each type name are not deleted, on `ExportResult.Written` and `BackupSummary`, so that a screen can say how many drinks a backup holds. The file format does not change (owner's decision). |
| `core/design` | Two additions (owner's decision), each with a sample in Catalog and tests: `ShkProgressDialog`, a dialog with a progress circle and no button, and an optional third button for `ShkDialog` (`otherAction`), whose default leaves every existing dialog as it was. |
| `core/testing` | App classes with no recovery key (`NewAppForTests`) and with a setup that stopped (`StoppedSetupAppForTests`), and `TestDocuments`, the documents of the file picker for unit tests. |
| `core/sync-client` | For [Sync](#sync): the courier provider of every data app, declared once in its manifest, which checks the caller and passes each call to the app's `SyncClient` (`CourierProvider`, `CourierHost`); and the calls of a data app to the Sync app, `poke` and `state` (`SyncAppCalls`). |
| `core/data`, `core/security`, `core/design` | For [a damaged file](#a-damaged-file), in every data app: the database file that no damage deletes (`DatabaseFile`), the question and the section of Settings (`DamagedFileGate`, `DamagedFileSection`), and an optional second button for `ShkErrorState`, with a sample in Catalog. |
| `core/security` | For [Sync](#sync): the first-need dialog for sync (`RecoveryKeyNeed.SYNC`), with its sentence; and the check of the Sync app, for a caller of the courier provider and before a call to the Sync app (`isSyncApp`, `syncAppLaunchIntent`). |

## Decided by the owner

The owner's decisions on this page. Each is built into the page above.

| Question | Decision |
|---|---|
| The first start | Straight to Today. No setup screens. The recovery key comes when it is first needed. This is the pattern for every later app. The owner asked what the user sees at that moment, and what Settings shows before it ([The recovery key when first needed](#the-recovery-key-when-first-needed), [ADR 0035](../../adr/0035-recovery-key-when-first-needed.md)). |
| How reminders are timed | Every chosen interval inside the reminder hours, counted from the last drink. None once the goal is met. One alarm at a time. The owner asked for the exact next time in each case ([When the next reminder comes](#when-the-next-reminder-comes)). |
| Buttons on a reminder | **Drank** with the first quick amount, and **Later** for 15 minutes. The owner asked for rules on the app lock, the lock screen, the amount and undo, for every later app ([Buttons on a reminder](#buttons-on-a-reminder), [ADR 0034](../../adr/0034-notification-buttons.md)). |
| Missed reminders | Skipped. Never shown late. |
| Reminder settings and sync | Reminder settings are a record, so with sync they reach every device, and every device reminds. No setting is per device ([ADR 0009](../../adr/0009-sync-protocol-and-server.md), point 25; [Open](#open), item 6). |
| Sync in Water | The section is written into this page together with the code. One **Sync** section in Settings: a switch, one line from Sync's `state` and Water's own tables, and **Open Sync**. With no recovery key, the switch opens the first-need dialog, whose form for sync offers **I already have one** first ([What you see at that moment](#what-you-see-at-that-moment)). No screen of its own: **Compare everything** and the counts stay in the Sync app ([Sync](#sync)). Assumptions 19 to 25 accepted as written. |
| The decision records and the assumptions | [ADR 0034](../../adr/0034-notification-buttons.md), [ADR 0035](../../adr/0035-recovery-key-when-first-needed.md) and [ADR 0036](../../adr/0036-app-settings-as-records.md) accepted. The 18 [assumptions](#assumptions) accepted as written. |
| The file key move | Water may finish a pending move at once only because it stores no files. A later version that stores files must take this call out first, or files sealed with the old key are lost. The spec says so under [Files](#files), and the code carries the same warning as a comment on that call. |
| A drink while a snooze is set | A snooze holds only while the press of **Later** is still the latest of the four. A drink timed at or after the press ends it; a drink entered with an earlier time does not. Rule 3 and two rows of [the table](#when-the-next-reminder-comes) say so. |
| The screens | Water does not use Navigation 3 ([Navigation](#navigation), item 7, and [ADR 0003](../../adr/0003-kotlin-compose-material-3-navigation-3.md), point 2). Four optional additions to `core/design`, whose defaults change nothing that exists, each announced by TalkBack where it shows an error, with a sample in Catalog. The dialogs of Settings have **Save** and **Cancel**. History's "Goal reached" has its check at the end of the row. The owner confirmed five more choices: the three destination icons are drawn for the suite; on a phone the four buttons of Today take a row each when one does not fit in half the width; the navigation bar stays while a day is open; Version shows the installed version name; TalkBack's words for a row or a button are given by Water where the spec names them. |
| Reminders | **A handler that fails**: `core/notify` shows a notice in place of the reminder, for every app: the channel's name and "A reminder could not be shown. Open the app to see it.", no buttons, no content of the app, and a tap opens the app. The next reminder still comes and replaces it ([How Water uses core/notify](#how-water-uses-corenotify), point 5; [Open](#open), item 2). **An alarm that is due while Water moves it**: a grace of one minute. A reminder Water set an alarm for stays the next one until one minute after its time, unless its handler ran or something answered it; the handler shows it only while the rule still gives its time ([rule 7](#when-the-next-reminder-comes); [Open](#open), item 3). Without it most reminders would be lost: when Android starts Water for an alarm, the start of the app moves the alarm first. **The reminder line**: Settings shows the same line as Today, also "Next reminder at 14:30" while notifications are allowed; Today says "No more reminders today." when no reminder fits between "From" and "Until" on any day. **The dialog before Android's question** has the title "Allow notifications". |
| Limits and ties | The words for a goal and for a quick amount outside their limits ([Settings screen](#settings-screen)). Three rules, accepted: on the same `updatedAt` the larger `id` counts, which the sync design keeps ([Open](#open), item 7); a change of "From" that leaves less than 30 minutes before "Until" is refused, like a change of "Until"; setting the goal to the value it already has writes nothing. The receiver of `androidx.profileinstaller` is removed from Water's manifest ([Permissions](#permissions)). |
| Backup and restore | **When a backup is checked**: after every backup, by itself. Water reads the file again and checks it to its last byte. There is no item to check a file on its own; **Restore a backup** checks first and can be cancelled ([Backup and restore screens](#backup-and-restore-screens); [Open](#open), item 4). **How many drinks a backup holds**: `core/backup` counts the records of each type name that are not deleted, and Water shows the count of `intake`. No change to the file format. **Two dialogs the design system lacked**: `ShkProgressDialog` and a third button for `ShkDialog`, added to `core/design`. The owner also accepted: the same progress dialog while a restore runs; the three outcomes of the check after a backup, and that Water does not delete a file that fails it; which reminder "no longer fits" after a restore ([After a restore](#after-a-restore)); "Off" for the app lock after a reset; that Water goes on when the flow's screen closes and the keys are there, however it was closed; that the first-need dialog is checked behind the app lock in `core/security`, because it can never show while the app lock is on; Licences as one entry per project, opened in place of Settings; and the words of the dialogs. |
| A backup or a restore that was not finished | It belongs to the app and goes on when its screen is gone. If Android stopped Water before the end, the next start says "The backup was not finished" or "The restore was not finished", in every app with a backup. For this, a small file on the phone notes what was running and the counts of its dialog, until **OK** ([Backup and restore screens](#backup-and-restore-screens)). |
| The app lock that cannot be read | Settings says "Needs repair" in the row "App lock", as the app lock screen does, and not "Off" ([Settings screen](#settings-screen)). Reminders, Tasks and Notes show the same row. |
| A recovery key that cannot be read | Settings says "Could not be read now" in the row "Recovery key", and leaves nothing out ([Settings screen](#settings-screen)). Reminders, Tasks, Notes, Budget and Meals show the same row. |
| A change that cannot be saved | Nothing changes, and Water says so. A Save of a drink opens the sheet again with what was typed: "Could not save the drink. Try again." A quick amount, a delete or an Undo: "Could not change your drinks. Try again." A setting: "Could not save the setting. Try again." ([Today](#today), [Add a drink](#add-a-drink-and-edit-a-drink), [Settings screen](#settings-screen)). |
| A clock before 1970 or after 9999 | Today is held to the days Water keeps, 1 January 1970 to 31 December 9999, as Budget holds its dates. A drink or a goal is saved on that day, not refused ([Units](#units), point 12). When the clock stays wrong past its midnight, the drinks of 31 December 1969 count for its 1 January, which may then have no reminder: accepted, and the reminder rule does not change. |
| Water 1.0.0 | **Accessibility checks on an emulator**: none for Water 1.0 ([Open](#open), item 8). **Two tables of this page**: the app lock's on and off is not in `core/security`'s file but is which key wraps `file-key`, and "Lock the app" starts at "When it leaves the screen" ([Settings](#settings)); "On this phone only" names `core/notify`'s fired times and its question flag, the set-aside key files and the restore staging folder ([On this phone only](#on-this-phone-only)). **Reminders and a watch**: a known problem of 1.0.0, decided after its release ([Open](#open), item 9). |
| A damaged file | Kept, never deleted by the app, and never read in part. The app says so in place of its screens, with **Try again** and **Start empty** ([A damaged file](#a-damaged-file), [ADR 0051](../../adr/0051-a-damaged-database-is-kept.md)). The owner approved the screens and the words, for every data app. No rescue of the records that can still be read. |

## Assumptions

Choices this page made without a decision by the owner on that point.
The owner accepted them as written. A later reader may still object to
each one.

1. Three destinations: Today, History, Settings.
2. Defaults: goal 2,000 ml, quick amounts 150, 250 and 500 ml,
   millilitres, reminders off, every hour, from 08:00 until 22:00.
3. Limits: a drink 1 to 3,000 ml, a goal 500 to 10,000 ml, reminder
   hours at least 30 minutes long, six intervals from 30 minutes to 3
   hours.
4. Two units: millilitres and US fluid ounces. Stored in whole
   millilitres, shown in whole units.
5. A drink is stored with its local day and time, as entered, not as a
   moment in UTC.
6. The goal is a record per change, with the day it counts from, so
   past days keep their goal.
7. The settings are a record. A restore or sync can bring another,
   and the newest edit counts. This needs
   [ADR 0036](../../adr/0036-app-settings-as-records.md).
8. The reminder bookkeeping is in a small Android preferences file, on
   this phone only.
9. History shows every day from the first drink, empty days too.
10. A drink's time can be changed, its day cannot. A time after now is
    refused for today.
11. The snooze is 15 minutes and cannot be changed.
12. The notification has no buttons while its text is hidden, and every
    button needs the phone unlocked.
13. A drink logged with **Drank** is undone in the app, not in the
    notification.
14. The reminder is removed at midnight.
15. Backup content is a fixed binary layout, not a serialization
    library. `kotlinx.serialization` is named in
    [ADR 0003](../../adr/0003-kotlin-compose-material-3-navigation-3.md)
    but is not in the build.
16. The backup type names are the table names.
17. Water finishes a pending file key move at once, because it has no
    files. A version that stores files must take this out first
    ([Files](#files)).
18. The percentage is rounded down.
19. Water's sync line shows what Water knows itself and what Sync's
    `state` says. Where the server's key ID leaves Water, but for
    assumption 24, Sync's Apps shows it ([The line](#the-line)).
20. The line is read each time Water comes to the front, not only on
    Settings.
21. The section Sync shows once Water has read its own tables, together
    with Backup and Security; if that read fails, Backup and Security show
    without it. The line shows once the Sync app answered.
22. The clock's offset is said in whole minutes below 2 hours, in hours
    below 2 days, then in days, as Sync says it.
23. A first-need flow for sync that ends after the user left Settings
    still turns sync on.
24. "Water has another recovery key than your server, so nothing of
    Water syncs." shows once a call of the Sync app came and none named
    Water's key.
25. **Open Sync** is hidden while the Sync app is not installed or fails
    the check of the suite.

## Open

What is left, with what decides it.

1. **Navigation 3 or not.** Decided: Water does not use it
   ([Decided by the owner](#decided-by-the-owner)).
2. **What the user sees when the alarm handler fails.** Decided: a
   notice from `core/notify` in place of the reminder, and the
   next reminder still comes
   ([How Water uses core/notify](#how-water-uses-corenotify), point 5).
3. **An alarm that is due while Water moves it.** Decided:
   a grace of one minute ([rule 7](#when-the-next-reminder-comes)), with
   tests (`NextReminderTest` in `feature/water`, and `WaterRemindersTest`
   in `feature/water` and in `app/water`).
4. **When a backup is checked.** Decided: after every
   backup, by itself, and before every restore
   ([Backup and restore screens](#backup-and-restore-screens);
   [backup-format.md](../../architecture/backup-format.md#open-questions),
   open question 2).
5. **How TalkBack reads "ml" and "fl oz" on the notification buttons.**
   Still open. No check on a phone has noted it yet.
6. **Reminder settings with sync.** Decided: every record syncs, the
   reminder settings too, and every device that has Water reminds
   ([ADR 0009](../../adr/0009-sync-protocol-and-server.md), point 25;
   [What syncs](#what-syncs)).
7. **Ties in sync**, for two settings records or two goals with the same
   `updatedAt`
   ([backup-format.md](../../architecture/backup-format.md#the-restore-rule)).
   Decided: the larger `id` counts, on every device
   ([sync-protocol.md](../../architecture/sync-protocol.md#conflict-rules),
   point 13).
8. **Accessibility checks on an emulator.** Whether Water 1.0 needs them.
   They need the AndroidX test runner and owner-only changes
   ([TalkBack](#talkback-and-accessibility), point 13). **Decided by the
   owner**: no accessibility checks on an emulator for Water 1.0.
9. **Reminders "local only", or a setting for it.** A reminder's text and
   buttons reach another app only if the user gave that app notification
   access. Such an app can pass them on to a watch. Marking a reminder
   "local only" would not hide it from apps with notification access. It
   only asks apps that pass notifications to a watch not to pass it.
   Today, with the app lock on, a reminder shows its hidden form, without
   amounts and without buttons, unless "Show the text in notifications"
   is on. Whether Water marks its reminders local only, or offers a
   setting for it, the owner decides after the release of 1.0.0.
10. **Two records of different types with one ID.** Kept as a known
    limit by the owner: a backup or record made with the user's own keys
    could bring one in, and one of the two would not sync
    ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
    question 13).
11. **A record stored with an ID that is not a version 4 UUID.** Kept as
    a known limit by the owner. Water makes no such ID, but Water 1.0.2
    and older take one from a backup made with the user's own keys.
    While a phone holds such a record, deleted or not, each backup it
    makes says "This backup cannot be used", a backup that holds the
    record cannot be restored, and other devices skip the record in sync
    ([Reading data version 1](#reading-data-version-1), point 5).
