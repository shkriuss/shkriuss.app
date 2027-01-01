# Tasks changelog

Tasks (`app.shkriuss.tasks`) keeps the things you have to do, in lists,
with a due date, a repeat and a reminder if you want them. Its
specification is
[docs/apps/tasks/spec.md](../../../docs/apps/tasks/spec.md).

## Unreleased

- If a tool gave the phone a language or a calendar that Android's
  settings do not offer, such as Toki Pona or the Chinese calendar,
  Tasks closed each time you opened it, and a reminder came without the
  title of its task. Now both work.
- If you tapped **Save** or **Cancel** twice quickly in the form of a
  task, Tasks could stop answering your taps until you turned the
  phone or closed Tasks. Nothing was lost. Now the form always closes.
- The same could happen, very rarely, if you swiped the form away while
  Tasks was saving, and the phone refused the save in that very moment,
  as when its storage is full. Now the form comes back and says so.
- It could also happen, very rarely, if the keyboard closed just as you
  swiped the form away. Now the form comes back up, and you can swipe it
  away again.
- If the phone's storage fails and Tasks cannot read its keys,
  **Settings** still shows **Backup**, **Sync** and **Security**. The
  row **Recovery key** then says "Could not be read now", and a tap on
  it opens the screen that says what to do. Before, the three sections
  were missing, and nothing said why.
- If Android stopped Tasks while a date picker, a time picker or the
  choice of a list was open in the task form, it opened by itself over
  the next task you added or opened. The time picker still showed the
  time you had typed before. Now it goes with its form. Nothing was
  saved without your **Save**.
- If you changed something in the form of a task and then closed it
  with **Back**, a swipe down or a tap outside it, the change was gone
  without a question. That also happened, rarely, if the phone could not
  save it in that moment. Now Tasks asks "Discard your changes?", with
  **Discard** and **Keep editing**. **Cancel** still closes the form at
  once.
- If you opened a task right after you ticked or deleted another, the form
  covered the message with **Undo** until it was gone. Now the message
  shows under the form, and covers none of its buttons.
- If a save failed in the form of a task on a small screen, or with large
  text, the words "Could not save the task. Try again." could be out of
  sight. Now the form scrolls to them.
- If you tapped a reminder while Tasks wrote a backup, the backup could
  stop half way, and nothing said so. An older backup that you saved
  over was then lost. Now Tasks finishes the backup, shows how it ended,
  and then opens the task. The same for a restore.
- If Tasks is closed before a backup or a restore is done, for example
  because you swipe it away, it says so when you open it again.
- If a title or a list name that you pasted started with an invisible
  character and a space, every backup said "This backup cannot be used"
  until you found it and typed it again. Tasks now keeps such a text as
  you pasted it, mends the ones it stored before when it starts, and
  restores the backups that hold one. One that was left empty and needs
  a name is then called "?".
- If another app cut an emoji in half, and you paste that text, Tasks
  puts a "?" in the place of the half. Before, the character after it
  could change.
- If you turned the phone while you typed the title of a new task, or
  opened a list to rename it, the cursor stood before the first letter,
  and you went on typing there. Now it stands after the text. The same
  goes for a field that the **Next** key of the keyboard takes you to,
  such as the minute of a time.

## 1.1.1 (2026-12-30)

Released as `tasks-v1.1.1`.

Answer the reminders on your screen before you update. Android takes an
app's notifications off the screen when the app is updated. The task is
then under **Today** until you tick it
([After an update of an app](../../../docs/user/reminders.md#after-an-update-of-an-app)).

Update Tasks on all your phones. The order does not matter: phones with
this version and with 1.1.0 go on syncing with each other. This version
opens the same backups as 1.1.0, also those of older versions.

- If the phone's storage is full when you save a task with a reminder, and
  Android then stops Tasks, the reminder now shows when its time comes.
  Before, it did not show, and nothing said so. If the phone is off at
  that time, or not unlocked yet after a restart, the reminder can still
  stay silent. The task stays under **Today** all the same. So free some
  room on the phone.
- If the storage is still full when that reminder shows, and Android then
  stops Tasks, it now stays on screen until you answer it. Before, it went
  away when Tasks started again.
- If Android stops Tasks right after a reminder, while the phone's storage
  is full and Tasks cannot read its data, that reminder now stays on
  screen. Before, it went away when Tasks started again.
- If Android could not read the key files for a moment while Tasks
  started, Tasks could delete one of them, or the keys of the phone that
  open them. After that, the app lock could be off, a backup could fail,
  or Tasks asked for your 24 recovery words again. Now Tasks leaves them
  as they are.
- If key files of Tasks are missing, for example after a fault of the
  phone's storage, the security screen now always has a button for your
  24 words, and they bring your keys back, also if the files went missing
  before this update. Before, the button was not there if the phone kept
  the recovery key, and Tasks could offer to create a new recovery key as
  in a new app. So if **Make a backup** says "No backup was made" each
  time, open **Recovery key** in Settings: Tasks 1.1.0 and older could,
  very rarely, delete such a file themselves.
- If a key file of Tasks is damaged, your 24 words now repair it also
  when no other key file opens. If the phone cannot read a key file any
  more, the security screen says so, and your 24 words make the file
  again. Before, the right words were refused. This does not help if none
  of them opened any more before this update.
- If key files of Tasks went missing, or the phone's screen lock was
  removed while the app lock was on, and you no longer have your 24
  words, Tasks can now go on with a new recovery key. The security
  screen then has the button **I do not have those words**, and warns
  first. What you typed stays. Before, a new recovery key mostly needed
  clearing Tasks' storage.
- If the phone fails once to open the recovery key that it keeps, or the
  key file of the app lock, Tasks now asks you to try again. Only when
  that fails too does it say that the file is damaged. Before, Tasks
  said so at once.
- If the phone keeps another recovery key than the one Tasks uses, **Show
  the recovery key** now says that these are not the words of this app.
  You can then enter the words of this app, and the phone keeps those.
  Tasks no longer gives another app its keys from the other one. This can
  happen only after key files went missing. Before, Tasks showed those
  words as its own.
- If the phone has no room left while you set up the recovery key, or
  turn the app lock on or off, Tasks now says that it did not work, and
  you can try again. Before, Tasks closed.
- If Android cannot delete what a stopped change of a key file left
  behind, Tasks now opens all the same, and tries again at each start.
  Before, Tasks closed at each start.
- If Tasks locked while its app lock screen was open, that screen now asks
  for the system prompt again when you come back. Before, it stayed
  without a prompt and without its settings until you closed it and opened
  it again.
- If the phone cannot open or make a file of the database, for example
  because it is full, Tasks now says that it could not open your tasks.
  Before, Tasks could close without a message.
- If you had tapped **Start empty** and the phone could not read a folder
  for a moment, Tasks could open your tasks all the same, and put them
  aside at a later start, with what you added since. Now Tasks asks again
  first.

## 1.1.0 (2026-12-26)

Released as `tasks-v1.1.0`.

- If the file with your tasks is damaged, Tasks no longer deletes it.
  It says so in place of its screens, with two buttons. **Try again**
  checks the file once more. **Start empty** puts it aside and starts
  with no tasks, so that you can restore a backup or turn on sync.
  Settings then has the section **Damaged file**, where you delete it
  once you no longer need it. Before, Android deleted the damaged
  file, and Tasks started empty without a word.
- If the file with your tasks is empty or gone, but the file with your
  latest changes is still on the phone, Tasks says so, with the same
  two buttons, and keeps what is left. Before, Tasks started empty
  without a word, and the latest changes were deleted.
- If nothing is left of that file either, Tasks now says so too, in
  place of its screens, with the same two buttons. It can tell this
  only after it has opened the file once with this version. Before,
  Tasks started empty without a word.
- **Make a backup** over an older backup file now leaves the older
  file as it is when Tasks cannot read your tasks. Before, Tasks
  emptied it first, and you were left with no backup. When a backup
  fails, the message now says to check such a file before you delete
  it.
- After "Could not open your tasks.", Today, Lists, an open list and the
  task form try again every two seconds, and show what they hold as soon
  as Tasks can read its database. What you typed in the form stays. If
  the message stays, close Tasks and open it again. Before, it stayed
  until Android stopped Tasks, also when only one read had failed.
- **Back** closes a list that says "Could not open your tasks.", and
  another list opens. Before, the list stayed on the screen.
- If you swipe the task form away, or close it with Back, while it
  saves, and the save fails, the form now opens again with what you
  typed and says why. This is so when the phone's storage is full, when
  5,000 tasks are kept, and when another phone changed the task's due
  date meanwhile. Before, with a full storage or 5,000 tasks, what you
  typed was lost without a word.
- While Tasks cannot read whether the app lock is on, and the phone has
  a screen lock, the row **App lock** in Settings now says "Needs
  repair", as the app lock screen does, and the security screen says
  that Tasks cannot tell. Before, both said that the app lock is off,
  and Tasks opened as if it were.
- When the phone's storage is full, a reminder no longer closes Tasks
  in the background. The notice that a reminder could not be shown
  still comes, and the next reminder is still set. A reminder may then
  show a second time when Tasks starts again. Before, the notice could
  be missing.
- With the phone's clock set before 1970 or past the year 9999, today
  is now the nearest day that Tasks can keep: 1 January 1970 or 31
  December 9999. Before, saving a new task on **Today** closed Tasks. A
  new list or task also gets the nearest time that Tasks can keep.
  Before, one that Tasks did save got the clock's time. Each backup
  after it said "Backup written", but could not be restored: Tasks said
  that it cannot read it.
- At each start, Tasks now repairs the lists and tasks that version
  1.0.0 saved with the phone's clock set before 1970 or past the year
  9999. A time before 1970 becomes 1 January 1970, and a time past the
  year 9999 becomes the time of the repair, so you can still change or
  delete it later. Nothing else in it changes. Then new backups can be
  restored, and sync sends it to your other phones. A backup with such a
  time, made before the repair, still cannot be restored: make a new
  one.
- With the phone's clock past 31 December 2100, the date picker of a
  task now offers today. Before, no date could be chosen.
- **Save** with a wrong title now scrolls to the title and the words
  under it. Before, on a phone held sideways, both could be out of
  sight, and nothing seemed to happen.
- If Android cannot read one of Tasks' key files for a moment, Tasks now
  waits until it can. The security screen says that the keys could not
  be read now. It no longer offers **I do not have those words**, which
  starts the setup over with a new recovery key, and turning on the app
  lock stops before it changes anything. Before, starting over could
  replace keys that were still there, so earlier backups no longer
  opened, and turning on the app lock could delete the key of the file
  it could not read. A read of a key file that fails part way is now
  treated the same way. Before, it closed Tasks.
- While Tasks cannot read for a moment whether this phone keeps the
  recovery key, it no longer says that the phone does not keep it. The
  security screen says that it cannot tell, with **Try again**, and
  **Show the words** asks to try again too. Before, both sent you to
  enter the 24 words. Turning on the app lock says that the phone could
  not read the key it keeps. The list of keys then no longer says "No
  keys yet." either.
- If your recovery key is set up, but this phone cannot keep it just
  then, Tasks now says exactly that and lets you try again. If the phone
  may keep it already, Tasks says that it cannot tell. Before, it said
  that the keys could not be stored, though the words you had written
  down were valid.
- If a damaged key file must be given up before a recovery key can be
  set up or a stopped setup started over, Tasks now says so at once. So
  it does while Android cannot read a key file that the setup needs.
  Before, it said so only after you had written down or typed 24 words.
- If Android cannot read one of Tasks' key files just as a backup starts
  to be written, Tasks now says "No backup was made". Before, it closed.
- If the phone is locked before Tasks has checked the backup it just
  wrote, Tasks now says "Backup written, not checked". Before, it said
  "This backup cannot be used", also when the backup was good.
- A backup or a synced change with a list or a task whose ID is not of
  the form Tasks makes is now refused, as any record Tasks cannot read.
  Before, such a list was taken, and saving a task into it closed the
  app.
- When Tasks starts, a list or a task that version 1.0.0 took from a
  backup with an ID that is not of the form Tasks makes gets a copy with
  a new ID, and the old one is deleted. The copy keeps its name, or its
  title, dates and reminder, and its place on the screens. A reminder that
  was still to show, or a snooze that was running, goes on with the
  copy. If the reminders cannot be written at that moment, nothing is
  copied, and the next start tries again. Before, saving a task into
  such a list closed the app. Until the copy is made, Tasks now says
  "Could not save the task. Try again." A backup made after the copy
  can be restored. One that version 1.0.0 made, and that holds such a
  list or task, is refused, as the item above says: make a new backup.
- After **Delete list**, Inbox, Lists and Today no longer show the
  list's tasks for a moment as if they were in Inbox. Each screen now
  reads the tasks and the lists at the same moment.
- The check of a backup, right after it is written and before a
  restore, now also reads what each record holds. A backup with
  something this version of Tasks cannot read is found then: "This
  backup cannot be used" after a backup, and "Tasks cannot read this
  backup" before the question of a restore. Before, it was found only
  after you tapped **Restore**.
- A button of a reminder that you swiped away no longer works, if
  another app kept it, such as an app that passes notifications on to a
  watch. Before, it could still mark the task done, move it to its next
  date or snooze its reminder.
- A restore now writes the reminders of the tasks it took in the same
  step as the tasks. Before, a change made between the two, such as a
  new reminder time, its notification or a snooze of it, could be
  written over: the snooze ended and the notification went.
- If Tasks cannot save an **Undo**, the next reminder of a repeating
  task now still comes. Before, it could show nothing.
- When the app lock starts hiding the text of notifications and Android
  refuses to post one of them again, Tasks now goes on with the others,
  and removes the one it could not hide. Before, the others could keep
  their text and buttons in the notification shade.
- If Tasks cannot read its database, it no longer closes a moment
  after it starts. The reminders already set stay, and Tasks asks
  again at its next change.
- If a backup fails, Tasks now leaves its unfinished file in the place
  you chose, and says to delete it. It is never taken for a backup. The
  message "Tasks cannot use its keys now" after a backup now says so
  too. Before, Tasks deleted the file, and if that delete failed,
  Android wrote its name to the phone's log.
- If a key file of Tasks is damaged so that it cannot tell whether its
  app lock is on, Tasks now stays locked until you unlock it with your
  fingerprint or your phone's PIN, pattern or password, and shows
  nothing in the recent apps. The lock screen says why, with a button to
  enter your 24 recovery words. They repair the file and turn the app
  lock off, and Tasks says so. Notifications already showing lose their
  text, and the app lock screen shows no setting until then. Before, it
  opened as if the app lock were off. On a phone without a screen lock,
  the app lock cannot be on, and Tasks opens.
- If Android cannot read a key file of Tasks for a moment, your 24
  recovery words now store nothing, and Tasks says "The keys could
  not be stored now. Unlock the phone and try again in a moment."
  Before, Tasks could write new keys over that file.
- An empty or an error state that is taller than its space, as with long
  words at font scale 2.0 in a short window, now scrolls, so all of its
  words and its button can be reached. Before, it was cut off. On a
  screen with a floating button, the state now ends above the button,
  so its last words are never under it.
- On the security screen, **Open** for the app that keeps the recovery
  key checks that app again when you tap it. If an app signed otherwise
  has taken its place since the screen showed it, nothing opens: such an
  app could ask for your words.
- After **Remove** and a new due date, choosing **Every week** now
  selects the day of the new date. Before, it kept the days of the old
  repeat, so the task could be due on another day than the one you
  picked.
- On the day the clock jumps forward for summer time, a reminder at
  02:30 comes at 03:30. Between 03:00 and 03:30 the form now takes that
  time, and a task brought back by **Undo**, a restore or sync then
  still reminds at 03:30. Before, the form said "That time has passed.",
  and the reminder did not come.
- **Undo** in a snackbar now always undoes the action of that snackbar.
  Before, a tick in the same moment could put its own snackbar in place,
  and **Undo** then undid that tick instead. A snackbar that goes away no
  longer takes a newer one with it before it shows.
- When the phone cannot save a press of **Snooze 10 min**, as on a full
  disk, the notification now stays with its buttons, so you can press it
  again. Before, it went away, and the snooze was lost when Tasks
  stopped.
- A backup is written to, and read from, only a document of another app,
  as the file picker gives it. An app that poses as the picker cannot
  make Tasks write a backup over its own files, or read one of them.
- A restore that the phone has no room to write no longer closes
  Tasks. It says "Not enough room on the phone", and nothing in
  Tasks changes.
- **Licences** on a tablet: a notice opened beside the list starts at
  its top, also after another notice was read to its end.
- When another app asks Tasks for its keys and Android's key store
  cannot answer for a moment, Tasks now says "Try again in a moment".
  Before, it said that it does not keep the recovery key, and sent you
  to enter the 24 words.
- Ready for the Sync app: when Sync asks, Tasks can sign that this phone
  may join your sync server. Tasks shows the server and asks you to
  allow it. If Tasks keeps your recovery key, you confirm with your
  fingerprint or screen lock; if not, you enter the 24 words of its own
  key. Sync gets no keys of Tasks and never the words.
- **Sync**, with the Sync app of shkriuss.app. In Settings, **Sync with
  your server** sends your lists and tasks, sealed with your recovery
  key, through the Sync app to your own server, and takes in what your
  other phones sent. It is off at first. Turning it on asks for the
  recovery key first if Tasks has none. A line under the switch says
  where sync stands, such as "Synced today at 14:05." or what to do, and
  **Open Sync** opens the Sync app. A tick syncs, so a task done on one
  phone is done on the others; **Snooze 10 min** counts only on the
  phone where you tap it. A task from another phone counts from the
  moment this phone gets it. **Save** writes only what you changed, so a
  due date or a repeat that another phone removed while the form was
  open does not come back. Tasks still has no network permission: the
  Sync app carries what syncs.
- If the storage app that holds a backup file fails in a way it should
  not while Tasks opens the file, Tasks now says "The backup could not be
  written" or "The file could not be read". Before, Tasks stopped, and
  the phone's log could hold the file's name.
- If Tasks cannot read its own data while it makes a backup, it now
  says "The backup could not be written". Before, Tasks stopped.

## 1.0.0 (2026-11-24)

Released as `tasks-v1.0.0`.

The first release of Tasks. How to use it:
[Tasks](../../../docs/user/tasks.md).

- Settings has the sections Backup, Security and About, as in Water and
  Reminders. About shows the version and **Licences**, which lists
  everything made by others that is inside Tasks, with its notice and
  its licence.
- **Make a backup** and **Restore a backup**, as in Reminders: the file
  picker, a name such as `tasks-2026-11-16.shkbackup`, a check of every
  backup right after it is written, "It holds 42 tasks", the question
  before a restore, and every answer for a file Tasks does not take. A
  backup holds the lists and tasks, deleted ones too, with data
  version 1. A restore refuses a list or a task with any value outside
  its limits, and then changes nothing.
- After a restore, each task the restore took counts from that moment:
  a reminder time that passed does not show late, its snooze ends and
  its notification goes. A task that came back done or deleted loses
  what this phone remembered of its reminder. Then the notifications
  follow.
- **Recovery key** opens the security screen, and **App lock** the app
  lock screen. A backup, a restore and the app lock ask for the
  recovery key when they first need it, and offer the keys of another
  app of the suite that keeps them.
- With the app lock on, Tasks asks for your fingerprint, or your
  phone's PIN, pattern or password, before it shows anything. Its
  reminders go on, in their hidden form.
- The user guide, [tasks.md](../../../docs/user/tasks.md).
- The reminders. A task with a due date and a time reminds you on its
  due day at that time, with its title, "Due today" and its repeat, and
  the buttons **Done** and **Snooze 10 min**. **Done** does what a tick
  does: the task is done, or a task that repeats moves to its next date
  and reminds you there. A reminder missed while the phone was off or
  locked shows late, once: "Missed: 09:00". A new due date, repeat or
  time, a tick or a delete takes the reminder off the screen; a new
  title or list alone does not. A tap opens the task's list with the
  task open, or Today if the task is gone. With the app lock on, a
  reminder shows only "Task reminders", without its title or buttons.
- **Snooze 10 min** shows the reminder again 10 minutes later: "Snoozed.
  It was due at 09:00." Reminders follow a new time zone and summer
  time. After the clock is set back, a reminder that showed can show
  again. When a reminder could not be shown, a notice takes its place:
  "A reminder could not be shown. Open the app to see it." A tap on it
  opens the task. At each start, a notification that no longer fits its
  task goes.
- After a save that sets a reminder, while Android has not asked, a
  dialog explains why Tasks shows notifications, and then Android asks.
  While a reminder is to come and notifications cannot show, Today says
  so at the top, with **Allow** or **Open settings**.
- The screens. **Today**, where Tasks opens: what is overdue, then what
  is due today, each section only while it has a task, or "Nothing due
  today.". **Lists**: Inbox, then your lists by name, each with its
  count of open tasks; **New list**; and one list open, with its open
  tasks by due day, its done tasks under **Done**, and a menu with
  **Rename**, **Delete list** and **Delete done tasks**. On a tablet the
  open list is beside Lists. **Settings**.
- A tick box on each task: a tick marks it done, or moves a repeating
  task to its next date, with **Undo**. Clearing a tick under Done opens
  the task again.
- The task form, a sheet that slides up at every width: the title, the
  list, the due date, the repeat and its days, the dates it gives, and a
  reminder time. Every limit and error of the specification shows under
  its field. A save that fails says so in the form, above its buttons.
- The keyboard is asked not to learn the titles of tasks and the names
  of lists. It still suggests and corrects.
- A row of a list says its due day, "Today" or its date, and not the
  list's name. A date has its year only when it is not this year.
- TalkBack reads each task as one item, with "Mark as done" and "Edit".
- Everything Tasks stores is in place: lists, with their names, and
  tasks, with their title, list, due date, repeat, days of the week,
  reminder time and when they were done, in one database on the phone;
  what this phone remembers of the reminder of each task and of its
  alarm, in two small files; the settings of the app lock; and the keys
  ([data-inventory.md](../../../docs/security/data-inventory.md#tasks-appshkriusstasks)).
  A backup file leaves the phone only when you make one, to the place
  you pick.
- The rules of the specification work as plain code, with tests: the
  dates of each repeat, with the last day of a shorter month and 29
  February; the next due date when a repeating task is done; the limits
  of every value; which tasks are overdue and due today, and the order
  of Today, Lists and each list; a task whose list is gone shows in
  Inbox; ticks, deletes and Undo, which acts only on what did not
  change since; a tick or a press that comes twice; a write that fails,
  which changes nothing; and the form: its defaults, the limits of a
  title and a name, a reminder time that has passed, Every week with no
  day, at most 5,000 tasks and 100 lists.
- Every screen of Tasks is behind the app lock, with every sheet,
  dialog and menu, and a test checks each of them.
- Permissions: the five of Water, which are the three of reminders and
  the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#tasks-appshkriusstasks)).
  Tasks asks the user only for notifications: after a save that sets a
  reminder, or from **Allow** on Today.
- No other app can reach any part of Tasks but its screen and the two
  parts of the handover between apps, which give keys only when you
  allow it, as in Water. The three receivers of reminders are not
  exported.
