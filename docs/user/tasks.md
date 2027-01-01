# Tasks

Tasks keeps the things you have to do, in lists, with a due date if you
want one, a repeat, and a reminder on the due day. Everything stays on
your phone, with no account and no network. If you turn on sync, the
Sync app carries your lists and tasks, locked with your recovery key, to
your own server and your other phones.

How a task's reminder shows, and what happens to reminders after a
restart, in Private Space and in another profile, is in
[Reminders and notifications](reminders.md#what-tasks-does). This page
is the guide to the Tasks app.

## Install it

1. Install it with Obtainium, as [Install with Obtainium](install.md)
   says. In **Filter release titles by regular expression**, type
   `^tasks-v`.
2. Check it with AppVerifier, as [Verify with AppVerifier](verify.md)
   says. Its package name is `app.shkriuss.tasks`.

Tasks needs Android 15 or newer.

## The first start

1. Open Tasks. It opens on **Today**, which says "Nothing due today."
   There is no setup and no welcome screen.
2. Tap **Add a task** to make your first one.

Tasks asks for your recovery key only when something needs it: a
backup, a restore, the app lock or sync
([Your recovery key](recovery-key.md)).

Tasks has three places, in a bar along the bottom of the screen:
**Today**, **Lists** and **Settings**. On a tablet, or a phone on its
side, the bar is a rail along the side. Each place keeps where you were
when you switch. **Back** from Lists or Settings goes to Today. Back
from an open list goes to Lists.

## Today

**Today** shows what you have to do now, in two sections:

- **Overdue**: tasks that are not done and were due before today,
  oldest first.
- **Today**: tasks due today. Those with a reminder come first, by
  time.

A section with no task is left out. With neither, Today says "Nothing
due today."

Each row has a tick box and the title. Under the title are the list,
the date if the task is overdue, the reminder time and the repeat:
"Home · 09:00 · Every day", or "Inbox · Mon 16 Nov · Every week". The
year shows when it is not this year.

While a task has a reminder still to come and Tasks cannot show
notifications, a line at the top says so, with a button:

| The line says | Button |
|---|---|
| "Tasks may not show notifications yet." | **Allow** |
| "Notifications are off for Tasks. Your reminders are silent." | **Open settings** |
| "Task reminders are turned off in Android's settings. Your reminders are silent." | **Open settings** |

**Add a task** on Today makes a task due today, in Inbox.

## Lists

**Lists** shows **Inbox** first, then your lists by name. Each row says
how many of its tasks are not done: "4 open". Inbox holds the tasks that
are in no list. It cannot be renamed or deleted.

1. To make a list, tap **New list**, type a **Name**, and tap **Save**.
2. Tap a list to open it. On a phone it opens in place of Lists. On a
   tablet held sideways it opens beside Lists.

## A list

An open list shows its tasks that are not done first: those with a due
day, soonest first, then those without one. Under the title of each row
are the due day, "Today" or its date, the reminder time and the repeat:
"Today · 09:00 · Every day". Below them, under **Done**, are the tasks
you ticked, the last one first: "Done Mon 16 Nov".

With no task, the list says "No tasks in this list. Tap Add a task to
make one." **Add a task** in a list makes a task in that list, with no
due date.

The menu at the top of a list, **More options**:

- **Rename**: give the list a new name.
- **Delete list**: Tasks asks "Delete the list Home?" and says how many
  tasks it deletes with it, or "The list is empty." Tap **Delete**. A
  message says "List deleted". Tap **Undo** to bring the list and its
  tasks back.
- **Delete done tasks**, while the list has any: Tasks asks, for
  example, "Delete 12 done tasks?" Tap **Delete**. A message says "12
  tasks deleted". Tap **Undo** to bring them back.

In Inbox, the menu has only **Delete done tasks**, while Inbox has done
tasks.

## Add a task

1. Tap **Add a task**. The form **New task** slides up, with the
   keyboard on **Title**.
2. Type the title.
3. **List** shows the list the task goes in. Tap it to choose another.
4. **Due date**: tap **Add a due date**, or tap the date to change it.
   **Remove** removes the due date, with its repeat and its reminder.
5. With a due date, choose the **Repeat**: **Once**, **Every day**,
   **Every week**, **Every month** or **Every year**. For Every week,
   tap the days under **Days**. A line shows the next dates, such as
   "Dates: Wed 18 Nov, Fri 20 Nov, Mon 23 Nov, …".
6. With a due date, tick **Remind me** for a reminder on the due day,
   and tap **Time** to choose its time.
7. Tap **Save**. A message says "Task added".

After a save that sets a reminder, while Android has not asked yet
whether Tasks may show notifications, Tasks explains in a dialog,
"Allow notifications". Tap **Continue**. Android then asks. Tap
**Allow**. If you tap **Not now**, the dialog comes again after your
next save with a reminder. The task is saved either way.

Good to know:

- A title has 1 to 200 characters: "Enter a title." or "A title has at
  most 200 characters." A list's name has 1 to 60: "Enter a name." or
  "A name has at most 60 characters."
- Tasks asks your keyboard not to learn the words of a title or a name.
  The keyboard still suggests words.
- The due date can be from today to 31 December 2100.
- A reminder starts at 09:00. When the task is due today and 09:00 has
  passed, it starts at the next full hour. A reminder whose time has
  passed is refused: "That time has passed."
- Every week needs at least one day: "Choose at least one day."
- A repeat counts from the date you choose. For Every week, the task is
  due on the first chosen day from that date on.
- Every month on the 31st comes on the last day of a shorter month.
  Every year on 29 February comes on 28 February in a year without it.
- A reminder counts from the minute you save it.
- Tasks keeps up to 5,000 tasks and 100 lists: "Tasks keeps 5,000 tasks.
  Delete some to add more." and "Tasks keeps 100 lists. Delete one to
  add another."
- If a save fails, the form stays open with what you typed, and says
  "Could not save the task. Try again."

## Tick a task

Tap the tick box of a task when you have done it.

1. A task with no repeat is done. It moves under **Done** in its list. A
   message says "Task done".
2. A task that repeats moves to its next date after today, or after its
   due date if you tick it early, and stays not done. A message says
   when, for example "Next: Wed 18 Nov". Dates you missed are skipped.
3. Tap **Undo** in the message to put the task back, with its due date.
   Its reminder counts from that moment: a time that has passed does not
   remind you again, and a snooze is gone. If you still want a reminder,
   set a later time.
4. To open a done task again, clear its tick under **Done**.

## Change or delete a task

1. Tap a task. The form **Edit task** opens. For a done task, it says
   when, for example "Done on Mon 16 Nov."
2. Change it, and tap **Save**. A new due date, repeat or time counts
   from now: a snooze ends, and its notification goes. A new title or
   list alone leaves its notification as it is.
3. Or tap **Delete**. A message says "Task deleted". Tap **Undo** to
   bring it back.
4. **Cancel** closes the form and changes nothing. **Back**, a swipe down
   or a tap outside the form does the same. From its next version on,
   Tasks then asks "Discard your changes?" first if you changed
   something, or if the form says that it could not be saved. Tap **Keep
   editing** to go back to the form, or **Discard**. A tap on a
   notification of Tasks never asks: the open form closes, and what you
   typed is gone.

## Settings

Tasks has no settings of its own. The snooze is always 10 minutes.

**Backup**: **Make a backup** and **Restore a backup**
([Back up and restore](#back-up-and-restore)).

**Sync**: **Sync with your server**, and **Open Sync**
([Sync](#sync)).

**Security**: **Recovery key** and **App lock**
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

**About**: the version, and **Licences**, which lists everything made by
others that is inside Tasks, with its licence.

## Notifications

A task with a due date and a reminder time reminds you on its due day,
at that time, also while the screen is off. The notification has the
task's title, the text "Due today" with the repeat after it, and two
buttons, **Done** and **Snooze 10 min**. A done task has no reminder.

1. **Done** does what a tick does: the task is done, or a task that
   repeats moves to its next date, and reminds you there at the same
   time.
2. **Snooze 10 min**: it shows again 10 minutes later, with "Snoozed. It
   was due at 09:00."
3. A swipe, or no answer, leaves the task as it is.
4. On the lock screen, a button first asks you to unlock the phone.
5. A button works once, and only on the newest notification of its
   task.
6. When you update Tasks, Android takes its reminders off the screen. The
   tasks stay under **Today**. So answer your reminders first
   ([After an update of an app](reminders.md#after-an-update-of-an-app)).

A tap on the notification opens Tasks, after the app lock, on the task's
list with the task open. If you deleted the task, Tasks opens on
**Today**.

A missed reminder shows late, once: "Missed: 09:00", or "Missed: Mon 16
Nov, 09:00" when it was another day. The details, and the times when it
happens, are in
[Reminders and notifications](reminders.md#what-tasks-does).

Times are the phone's local time. A due date stays the same date in
another time zone, and a 09:00 reminder comes at 09:00 there. When the
clock jumps forward for summer time, a time that does not exist that day
comes later by the jump: 02:30 comes at 03:30. Until 03:30 it is still
to come, so you can still set it at 03:10.

Who else can see a reminder:

- On the lock screen, Android shows its title only if your phone's
  setting allows it.
- A task's title and buttons reach another app only if you gave that
  app notification access. Such an app can pass them on to a watch. It
  can also press the buttons, without the phone's unlock, while the
  reminder shows.
- With the app lock on, a reminder shows only "Task reminders" and "The
  app lock hides this notification. Open the app to see it.", without
  its title and without buttons. Unless you turn on **Show the text in
  notifications** on the app lock screen.
- If you turned on Android's notification history, Android keeps the
  notifications of the last 24 hours there, with their titles, also
  after you deleted the task.

## Back up and restore

A backup is one file that holds your lists and tasks. You choose where
it goes. How backups work for every app is in
[Back up and restore](backup.md).

Make a backup:

1. In **Settings**, tap **Make a backup**.
2. The first time, Tasks asks you to set up your recovery key. If Water,
   or another app of the suite, keeps your recovery key on this phone,
   tap **Get the keys from Water**. You type no words
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
   If it has your key but does not keep it, tap **I already have one**
   and enter the same 24 words. Otherwise tap **Create a recovery key**.
3. Android's file picker opens, with a name such as
   `tasks-2026-11-16.shkbackup`. Pick a place and tap **Save**.
4. Tasks writes the file, reads it again and checks it. It says "Backup
   written" and how many tasks the backup holds.

Restore a backup:

1. In **Settings**, tap **Restore a backup**, and pick the file.
2. Tasks checks the whole file first. It asks "Restore this backup?",
   with when it was made and how many tasks it holds.
3. Tap **Restore**, or **Cancel** to change nothing.

For every list and task, the newest edit stays. A restore cannot undo a
deletion or an edit you made after the backup. Only an edit that this
phone never had, made on a phone whose clock was ahead, can win over it
([What a restore does](backup.md#what-a-restore-does)).

After a restore, each task the restore took counts from that moment. A
reminder time that passed before the restore does not show late. Its
snooze ends, and its notification goes. A task whose list is deleted
shows in Inbox. It goes back to its list if the list comes back.

Restore on a new phone:

1. Install Tasks, open **Settings** and tap **Restore a backup**. Tasks
   says "Enter your recovery key first".
2. Tap **Enter the words**, and type your 24 words. The file picker then
   opens by itself.
3. Pick the file, and tap **Restore** at the question. Your lists and
   tasks are back.
4. If a task has a reminder to come, Today says "Tasks may not show
   notifications yet." Tap **Allow**, then **Continue**, then **Allow**
   in Android's question.

In Tasks' backup: every list, with its name, and every task, with its
title, list, due date, repeat, days of the week, reminder time and when
it was done, and the deleted ones, marked as deleted. Not in it: the app
lock and its settings, what this phone remembers of each reminder, such
as a snooze, and your recovery key.

## Sync

Sync keeps Tasks the same on your phones, through a sync server of your
own and the Sync app of shkriuss.app. Tasks 1.0.0 cannot sync, and
cannot allow a phone to join a server: update Tasks first. It works as
[in Water](water.md#sync).

1. Set up your recovery key in Tasks
   ([Your recovery key](recovery-key.md)). If a phone of yours syncs
   already, enter its 24 words. Sync can join once Tasks has the key.
2. Install the Sync app, open it and join your server
   ([Sync](sync.md#before-you-start)).
3. In Tasks, open **Settings** and turn on **Sync with your server**. If
   Tasks has no recovery key yet, it asks you to create one or to enter
   your 24 words first. Every phone that syncs needs the same 24 words.
4. Do the same on your other phones.

- Your lists and tasks sync, deleted ones too, with their names and
  titles. Tasks locks each one with your recovery key before the Sync
  app takes it. The server never sees a title, a name or a date. It can
  see how long each title and name is, and when a task changes, as
  [Privacy](privacy.md#sync-and-your-server) says.
- A tick is a change of the task, so it syncs: a task you tick on one
  phone is done on the others too, and its reminder there goes. A
  repeating task moves to its next date on every phone. If you tick the
  same task on two phones, the later tick counts.
- Every phone with Tasks shows each reminder. **Snooze 10 min** on one
  phone does nothing on the others. To keep one phone quiet, turn off
  Tasks' notifications on that phone in Android's settings.
- A task that comes from another phone counts from the moment this phone
  gets it. If its reminder time has already passed by then, it does not
  show on this phone. A new due date, repeat, days or time from another
  phone, and a tick there that moves a repeating task to its next date,
  end a snooze on this phone, as a change you make here does. A new
  title or list alone changes nothing more.
- If another phone removes the due date of a task while you change only
  its reminder time here, **Save** does not bring the due date back. The
  form shows "No due date" and says "This task has no due date now. Add
  one to set a reminder." Add a due date, turn on **Remind me**, choose
  the time again, and tap **Save**. Or tap **Cancel**.
- If another phone removes the due date of a task while you choose a
  repeat for it here, **Save** does not bring the due date back either. The
  form shows "No due date" and says "This task has no due date now. Add
  one to repeat it." Add a due date, choose the repeat again, and tap
  **Save**. Or tap **Cancel**.
- If you change only the due date of a task here while another phone
  changes its repeat, **Save** keeps that repeat and counts it from
  your new date. A repeat that another phone removed does not come
  back. If you change only the repeat or the days, they count from the
  due date as it is now. New days are not saved if the other phone made
  the repeat something other than **Every week**.
- If another phone moves the due date of a task while you change only
  its reminder time here, the time counts on the new due date. If it
  has passed there, **Save** says "That time has passed." and the form
  shows the new due date. The same happens when you change the due
  date, the repeat or the days here and another phone changes another
  of them: the form shows the due date that **Save** would give.
  Choose a later time, or another date.
- A task can come before its list. It shows in Inbox until the list
  comes, then goes back to its list. If you delete a list on one phone
  while you add a task to it on another, that task stays in Inbox on
  every phone.
- The line under the switch, **Open Sync**, turning sync off, and a
  recovery key that is not your server's work as
  [in Water](water.md#sync), with "Tasks" for "Water".
- Tasks itself still has no network permission. The Sync app moves what
  syncs.

## The recovery key and the app lock

- **Recovery key** opens the security screen. Create your 24 words
  there, enter them, get the keys from another app that keeps them, or
  see them again
  ([Your recovery key](recovery-key.md)). If another app of the suite
  already has your recovery key, tap **I have a recovery key** there and
  enter the same words. Use the same words in every app
  ([One key for every app](recovery-key.md#one-key-for-every-app)).
- **App lock** makes Tasks ask for your fingerprint, or your phone's
  PIN, pattern or password, before it shows anything
  ([The app lock](app-lock.md)). It needs the recovery key. Tasks still
  shows your reminders at their time while it is locked.
- A fault of the phone's storage can damage the small files that hold
  Tasks' keys, or take them away. Your tasks need none of these keys. But
  a backup does, and says "Tasks cannot use its keys now". Then tap
  **Recovery key**: the screen says what is wrong, and has a button for
  your 24 words, which bring the keys back
  ([If a key file is damaged or missing](recovery-key.md#if-a-key-file-is-damaged-or-missing)).

## If the file with your tasks is damaged

In Tasks 1.0.0, Android deletes a damaged file, and Tasks starts empty
without a word. Then only a backup has your tasks. If you still have
that version, make a backup now, then update Tasks
([Back up and restore](#back-up-and-restore)).

Tasks keeps your tasks in one file on the phone. A fault of the phone's
storage can damage it. Tasks then shows "The file with your tasks is
damaged" in place of its screens. The file is still on the phone, and
nothing was deleted. Until you choose, you cannot use Tasks, and reminders may not come.

1. Tap **Try again**. Tasks checks the file once more. If the fault
   passed, Tasks opens as usual.
2. If the same screen comes back, restart the phone, open Tasks, and tap
   **Try again** once more.
3. If that does not help, tap **Start empty**, and **Start empty** again
   in the question. Tasks closes, opens again, and is empty. The damaged
   file is put aside. It is not deleted.
4. In Tasks, open **Settings**. Tap **Restore a backup** to bring back
   your latest backup ([Back up and restore](#back-up-and-restore)). Or
   turn sync on again: it is off after this ([Sync](#sync)). What is in
   neither is only in the damaged file.
5. When you have your tasks back, delete the damaged file: in
   **Settings**, under **Damaged file**, tap **Delete the damaged
   file**. It holds the tasks you had until that day. You cannot undo
   this.

If Tasks does not open again by itself after step 3, open it yourself.
With the app lock on, you unlock Tasks once more.

A fault can also leave that file empty, or take it away. A second file
often holds your latest changes. If that one is still on the phone,
Tasks shows "The file with your tasks is empty or gone", and the steps
are the same. Tasks deletes nothing. But it cannot open the second file
alone. If that one is empty or gone too, Tasks shows the same screen,
and says "Nothing of it is left on this phone." **Start empty** then
leaves nothing to delete in Settings.

Tasks knows that it had the file from a small mark in its own storage.
If a fault takes that mark away too, Tasks cannot tell this from its
first start, and starts empty. Tasks 1.0.0 makes no such mark. Tasks
1.1.0 makes it at its first start, so it does not notice a file that was
lost before that.

## TalkBack

- Each task row is one item, such as "Pay rent, due today at 10:00,
  every month, Home, not done". In a list it leaves out the list's name.
  A done task: "Water the plants, done on Monday 16 November". Its
  actions are "Mark as done", or "Mark as not done", and "Edit".
- Each row of Lists is one item, such as "Home, 4 open tasks".
- **Overdue**, **Today** and **Done** are headings, so you can jump
  between them. So are the section headers of Settings.
- A day of the week in the form reads the whole day: "Monday,
  selected".
- The errors of the form are read out.
- The line about notifications and its button come before the tasks.
- The messages after a tick, a save or a deletion are read out, with
  **Undo** where they have one.
- The buttons of a notification have only their visible text.

## Permissions

Tasks asks Android for five permissions, and no other:

| Permission | What it is for | Who decides |
|---|---|---|
| Notifications | To show a task's reminder | You. Tasks explains after a save that sets a reminder, then Android asks. |
| Alarms at an exact time | To show a reminder at its minute | Android, at install |
| Run at start-up | To set the reminders again after a restart | Android, at install |
| Use biometric hardware | To show Android's own prompt for the app lock and your recovery key | Android, at install |
| Hide other apps' windows | To hide other apps' windows over the recovery key screens and the lock screen | Android, at install |

Tasks has no network permission and no storage permission. It reaches
only the one file you pick. The details are in
[permissions.md](../security/permissions.md#tasks-appshkriusstasks).

## Your data

Everything Tasks stores stays on your phone, in Tasks' own storage. It
sends nothing over the network, has no account and tracks nothing. With
sync on, it hands your lists and tasks, locked with your recovery key,
to the Sync app ([Sync](#sync)). What it stores, file by file, and what can leave the phone, is in the
[data inventory](../security/data-inventory.md#tasks-appshkriusstasks).

A deleted task stays as a marked row, with its title, and a deleted
list with its name, until you clear Tasks' storage. Backups you make
after the deletion hold them too, marked as deleted.

To delete everything: in Android's Settings, open **Apps**, then
**Tasks**, **Storage**, and tap **Clear storage**. That also deletes
Tasks' keys. A backup then opens only with your 24 words, or
after another app that keeps your recovery key on this phone gives
Tasks its keys
([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

With sync on, your lists and tasks, deleted ones too, also stay on your
server and on your other phones. Deleting them on another phone keeps
them there, and on the server, as deleted, with their names and titles.

To delete them everywhere, you delete the whole server. It holds what
every app syncs, not only Tasks, and there is no way to delete only
Tasks' items from it. So these steps also delete the server's copy of
your drinks, reminders, notes, files, budget, meals and photos, and
stop sync for every app. Your apps keep what is on your phones. Before
you start, check that each other app's items are on a phone you keep,
or in a backup, and that no file in Notes and no photo in Meals says
"Not on this phone".

1. Close the server from the Sync app.
2. In your Cloudflare account, delete the server's Worker, its
   database and its bucket ([Privacy](privacy.md#sync-and-your-server), point 6).
3. On each phone, clear Tasks' storage as above.
4. Delete the backup files you made, where you put them.

## Known problems

Version 1.1.1 has these known problems and limits.

Not known yet:

1. How TalkBack reads "Snooze 10 min" on the button of a notification.
2. Whether TalkBack goes back to the item that opened a sheet or a
   dialog, when it closes. Tasks does nothing of its own for it.

Limits of reminders:

3. Android shows at most 50 notifications of one app at a time. With
   about that many reminders on the screen, the next one does not show,
   and Tasks cannot tell. It counts it as shown, so it does not come
   later. The task stays under **Today** until you tick it. So swipe away
   the reminders you have seen, and look at **Today** after the phone was
   off for long.
4. No reminder comes after a restart until you unlock the phone once.
   Tasks cannot run before that. Then a missed reminder shows late.
5. No reminder comes while Tasks' profile or Private Space is stopped,
   or after **Force stop**, until Tasks runs again. Then a missed
   reminder shows late, once.
6. After you set the clock back, or move to a time zone further west, a
   reminder that showed can show again.
7. On the night the clocks go back, a task you restore, bring back with
   **Undo** or open again in the hour that repeats (02:00 to 03:00 in
   Central Europe) can remind at once as "Missed", if its time in that
   hour already went by once.
8. A task's title and buttons reach apps you gave notification access.
   Such an app can pass them on to a watch, and can press the buttons
   without the phone's unlock while the reminder shows. Tasks does not mark its reminders "local
   only". Whether it should is not decided yet.
9. With the app lock off, the lock screen shows a task's title if your
   phone's setting allows it.
10. With Android's notification history on, a task's title stays there
    for 24 hours, also after you delete the task. Turn the history off in
    Android's notification settings if you do not want that.
11. A keyboard can ignore the request not to learn the words of a title
    or a name.

Limits of the clock:

12. A tick on a task that repeats counts from the phone's date. If the
    phone's clock is far ahead, dates are skipped. Change the due date
    to put it right.
13. After you set the clock back, the order under **Done** can be wrong.

Limits of the recovery key:

14. Tasks sees only the apps of the suite that keep your recovery key
    and are signed like it. If another app has your key but does not
    keep it on this phone, tap **I already have one** yourself, and enter
    the same words. If it keeps it, Tasks offers **Get the keys from**
    that app ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

Limits of the app lock:

15. If you choose a time in **Lock the app** and turn the screen off
    from another app, Tasks may stay unlocked until that time has passed
    ([The app lock](app-lock.md#when-the-app-locks)).
16. The app lock hides your tasks. It does not encrypt them. Android's
    own encryption protects them, with your screen lock.

Limits of backups:

17. A restore keeps the newest edit of each list and task. It cannot
    bring back exactly how Tasks was on the day of the backup.
18. Some storage apps do not let Tasks read a file again right away, or
    hand back an older copy. Tasks then says "Backup written, not
    checked". Check such a file with **Restore a backup**, and tap
    **Cancel** at the question.
19. A deleted task stays in Tasks' storage, with its title, and a
    deleted list with its name, marked as deleted, until you clear
    Tasks' storage. Backups you make after the deletion hold them too.
    Clearing the storage does not change backup files you already made:
    delete those where you put them. Tasks cannot yet remove deleted
    tasks and lists for good.
20. A backup that Tasks 1.0.0 made cannot be restored if it holds a list
    or a task whose ID is not of the form Tasks makes. Tasks never makes
    one, but 1.0.0 took one from a backup made with your own keys,
    outside the apps. On the phone, your lists and tasks stay: when
    Tasks starts after the update, it gives each such list and task that
    is not deleted a copy with a new ID, and deletes the old one. A
    reminder of such a task that is on screen then goes, and does not
    show again. A snoozed one still comes at the end of its snooze. The
    old ones, and those of this kind that were deleted before, stay on
    the phone, marked as deleted, but go into no backup and no sync.
    Open Tasks once, then make a new backup. A list or task that breaks
    a limit of Tasks, such as a title over 200 characters, is not
    copied: while it is not deleted, a new backup still cannot be
    restored.
    If two of your phones held the same list or task, you have it twice
    after sync ([Back up and restore](backup.md#known-problems), point 2).

Other:

21. When the phone's storage is completely full, a save, a tick, a
    delete or an **Undo** can fail. Tasks says so, and what was saved
    before stays. A restore says "Not enough room on the phone" and
    changes nothing. **Done** and **Snooze 10 min** then do nothing, and
    the notification stays, so you can press them again. A reminder that
    showed can show a second time when Tasks starts again. A reminder
    that you saved then may not show late if the phone was off at its
    time. A change in the app lock's settings can be lost when Tasks
    stops. Free some room on the phone.
22. Never type your real recovery words into a preview build of a pull
    request. Use test words.
23. No accessibility checks run on an emulator for Tasks. A TalkBack
    pass on a phone stands in for them.
24. Two dialogs have no screenshot test, because a test cannot reach
    them: "No backup was made" and the answer "No keys" of a restore.
    Their words were not checked at a large font size.
25. If you swipe the form away while it saves, and open another form
    before that save fails, Tasks does not say that the first save
    failed, and what you typed in the first form is gone.

Not in version 1.1.1:

- Subtasks, checklists, a note on a task, priorities, tags, an order you
  choose by hand, colours or icons for lists, archived lists, search and
  sharing.
- Every N days, an end date, a due time without a reminder, a reminder
  before the due day, several reminders, and other snooze lengths.
- A history of the dates a repeating task was done.
- Widgets, tiles, shortcuts and a watch app.
- Other languages than English.
